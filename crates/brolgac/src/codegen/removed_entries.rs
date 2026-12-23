//! Entries for methods that reachability analysis removed but a dispatch table still names.
//!
//! Each entry is a few instructions under a short local symbol, `jremoved_<n>`. It loads the
//! offset of its method's name into the first argument register and jumps to one shared tail. The
//! tail loads the address of the name table into the second argument register and jumps to
//! `jrt_removed_method_index`, which prints the name and aborts. An entry is reached by a call and
//! makes no call itself, so it never appears as a frame. A backtrace from the runtime function
//! goes straight to the caller of the dispatch. The symbol keeps debuggers and
//! profilers from counting an address inside an entry as part of the function before it; they
//! ignore `.L` names, so anonymous functions would not do.

use cranelift_codegen::binemit::Reloc;
use cranelift_codegen::ir::types;
use cranelift_module::{FuncId, Linkage, Module, ModuleReloc, ModuleRelocTarget};
use rustc_hash::FxHashMap;
use target_lexicon::{Aarch64Architecture, Architecture};

use super::{declare_runtime_import, define_readonly_bytes};
use crate::CompilerError;

/// A piece of the removed-method code.
#[derive(Debug, Clone, Copy)]
pub(crate) enum Piece {
    /// One removed method. It puts `name_offset` in the first argument register and jumps to the
    /// tail.
    Entry { name_offset: u32 },
    /// Shared by every entry. It puts the name table's address in the second argument register
    /// and jumps to `jrt_removed_method_index`.
    Tail,
}

/// The instruction sets entries are encoded for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum EntryIsa {
    X86_64,
    /// x86-64 with the Windows calling convention, whose first two arguments are in `rcx` and
    /// `rdx`.
    X86_64Windows,
    Aarch64,
}

/// What a relocation in a piece points at.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Target {
    Tail,
    NameTable,
    Handler,
}

/// A relocation: the offset of its field in the piece, its kind, its target and its addend.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Fixup {
    pub offset: u32,
    pub kind: Reloc,
    pub target: Target,
    pub addend: i64,
}

impl EntryIsa {
    /// The encoding for `triple`, or an error for a target with none.
    fn of(triple: &target_lexicon::Triple) -> Result<Self, CompilerError> {
        let windows = triple.operating_system == target_lexicon::OperatingSystem::Windows;
        match triple.architecture {
            Architecture::X86_64 if windows => Ok(Self::X86_64Windows),
            Architecture::X86_64 => Ok(Self::X86_64),
            Architecture::Aarch64(Aarch64Architecture::Aarch64) => Ok(Self::Aarch64),
            other => Err(CompilerError::Codegen(format!(
                "removed-method entries are encoded for x86-64 and little-endian aarch64, not \
                 {other}"
            ))),
        }
    }

    /// The alignment of each piece in bytes.
    fn alignment(self) -> u64 {
        match self {
            Self::X86_64 | Self::X86_64Windows => 1,
            Self::Aarch64 => 4,
        }
    }

    /// Encodes one piece. The relocated fields are zero.
    pub(crate) fn encode(self, piece: Piece) -> (Vec<u8>, Vec<Fixup>) {
        match self {
            Self::X86_64 => encode_x86_64(piece, 0xbf, 0x35),
            Self::X86_64Windows => encode_x86_64(piece, 0xb9, 0x15),
            Self::Aarch64 => encode_aarch64(piece),
        }
    }
}

/// x86-64 pieces. Every relocated field ends its instruction, so each addend is -4. `first` is
/// the opcode that loads a 32-bit constant into the first argument register, and `second` the
/// ModRM byte that names the second one in a load from a RIP-relative address.
fn encode_x86_64(piece: Piece, first: u8, second: u8) -> (Vec<u8>, Vec<Fixup>) {
    match piece {
        Piece::Entry { name_offset } => {
            let mut bytes = vec![first]; // mov edi, imm32, or mov ecx, imm32
            bytes.extend(name_offset.to_le_bytes());
            bytes.extend([0xe9, 0, 0, 0, 0]); // jmp rel32
            let fixups = vec![Fixup {
                offset: 6,
                kind: Reloc::X86CallPLTRel4,
                target: Target::Tail,
                addend: -4,
            }];
            (bytes, fixups)
        }
        Piece::Tail => {
            // mov rsi, [rip + disp32], or mov rdx, [rip + disp32]
            let mut bytes = vec![0x48, 0x8b, second, 0, 0, 0, 0];
            bytes.extend([0xe9, 0, 0, 0, 0]); // jmp rel32
            let fixups = vec![
                Fixup {
                    offset: 3,
                    kind: Reloc::X86GOTPCRel4,
                    target: Target::NameTable,
                    addend: -4,
                },
                Fixup {
                    offset: 8,
                    kind: Reloc::X86CallPLTRel4,
                    target: Target::Handler,
                    addend: -4,
                },
            ];
            (bytes, fixups)
        }
    }
}

const A64_MOVZ_W0: u32 = 0x5280_0000;
const A64_MOVK_W0_LSL16: u32 = 0x72a0_0000;
const A64_ADRP_X1: u32 = 0x9000_0001;
const A64_ADD_X1_X1: u32 = 0x9100_0021;
const A64_B: u32 = 0x1400_0000;

/// Little-endian aarch64 pieces. Each relocation patches a whole instruction word and measures
/// from that word, so each addend is 0. The tail reaches the name table page-relatively, which
/// needs the table near the code, so the in-process JIT keeps a run's code and data in one region.
fn encode_aarch64(piece: Piece) -> (Vec<u8>, Vec<Fixup>) {
    let fixup = |offset, kind, target| Fixup {
        offset,
        kind,
        target,
        addend: 0,
    };
    let (words, fixups) = match piece {
        Piece::Entry { name_offset } => {
            let low = name_offset & 0xffff;
            let high = name_offset >> 16;
            (
                vec![
                    A64_MOVZ_W0 | (low << 5),
                    A64_MOVK_W0_LSL16 | (high << 5),
                    A64_B,
                ],
                vec![fixup(8, Reloc::Arm64Call, Target::Tail)],
            )
        }
        Piece::Tail => (
            vec![A64_ADRP_X1, A64_ADD_X1_X1, A64_B],
            vec![
                fixup(0, Reloc::Aarch64AdrPrelPgHi21, Target::NameTable),
                fixup(4, Reloc::Aarch64AddAbsLo12Nc, Target::NameTable),
                fixup(8, Reloc::Arm64Call, Target::Handler),
            ],
        ),
    };
    (words.iter().flat_map(|w| w.to_le_bytes()).collect(), fixups)
}

fn codegen_error(e: cranelift_module::ModuleError) -> CompilerError {
    CompilerError::Codegen(e.to_string())
}

/// Builds the name table: for each name, a little-endian `u32` length and the name's bytes.
/// Returns the table and each name's offset in it.
fn name_table(names: &[String]) -> (Vec<u8>, Vec<u32>) {
    let mut table = Vec::with_capacity(names.iter().map(|n| n.len() + 4).sum());
    let mut offsets = Vec::with_capacity(names.len());
    for name in names {
        offsets.push(u32::try_from(table.len()).expect("name table fits in 4 GiB"));
        let len = u32::try_from(name.len()).expect("method name fits in 4 GiB");
        table.extend(len.to_le_bytes());
        table.extend(name.as_bytes());
    }
    (table, offsets)
}

/// Declares one entry per removed method, and returns their ids in order.
pub(super) fn declare<M: Module>(
    module: &mut M,
    count: usize,
) -> Result<Vec<FuncId>, CompilerError> {
    let sig = module.make_signature();
    (0..count)
        .map(|n| {
            module
                .declare_function(&format!("jremoved_{n}"), Linkage::Local, &sig)
                .map_err(codegen_error)
        })
        .collect()
}

/// Defines the entries `declare` returned, one per name, with the shared tail and the name
/// table. A target with no encoding gets an error rather than code.
pub(super) fn define<M: Module>(
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    entries: &[(FuncId, String)],
) -> Result<(), CompilerError> {
    if entries.is_empty() {
        return Ok(());
    }
    let isa = EntryIsa::of(module.isa().triple())?;
    let names: Vec<String> = entries.iter().map(|(_, name)| name.clone()).collect();
    let (table, offsets) = name_table(&names);
    let table_id = define_readonly_bytes(module, "jremoved_names", &table, 1)?;
    let ptr_ty = module.isa().pointer_type();
    let handler = declare_runtime_import(
        module,
        runtime_funcs,
        "jrt_removed_method_index",
        &[types::I32, ptr_ty],
        None,
    )?;
    let tail = module
        .declare_function("jremoved_tail", Linkage::Local, &module.make_signature())
        .map_err(codegen_error)?;

    let target = |t: Target| -> ModuleRelocTarget {
        match t {
            Target::Tail => tail.into(),
            Target::NameTable => table_id.into(),
            Target::Handler => handler.into(),
        }
    };
    let define_piece = |module: &mut M, id: FuncId, piece: Piece| -> Result<(), CompilerError> {
        let (bytes, fixups) = isa.encode(piece);
        let relocs: Vec<ModuleReloc> = fixups
            .iter()
            .map(|f| ModuleReloc {
                offset: f.offset,
                kind: f.kind,
                name: target(f.target),
                addend: f.addend,
            })
            .collect();
        module
            .define_function_bytes(id, isa.alignment(), &bytes, &relocs)
            .map_err(codegen_error)?;
        Ok(())
    };
    define_piece(module, tail, Piece::Tail)?;
    for ((id, _), &name_offset) in entries.iter().zip(&offsets) {
        define_piece(module, *id, Piece::Entry { name_offset })?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use iced_x86::{Decoder, DecoderOptions, Formatter, Instruction, IntelFormatter, Register};

    /// Decodes `bytes` at address 0 and returns each instruction in Intel syntax with its
    /// length. A RIP-relative operand prints as the address it reaches.
    fn decode(bytes: &[u8]) -> (Vec<(String, usize)>, Vec<Instruction>) {
        let mut decoder = Decoder::with_ip(64, bytes, 0, DecoderOptions::NONE);
        let mut formatter = IntelFormatter::new();
        let mut text = Vec::new();
        let mut instrs = Vec::new();
        for instr in &mut decoder {
            assert!(!instr.is_invalid(), "invalid instruction in {bytes:02x?}");
            let mut line = String::new();
            formatter.format(&instr, &mut line);
            text.push((line, instr.len()));
            instrs.push(instr);
        }
        (text, instrs)
    }

    #[test]
    fn an_entry_loads_its_offset_and_jumps_through_its_relocation() {
        let (bytes, fixups) = EntryIsa::X86_64.encode(Piece::Entry {
            name_offset: 0x1234_5678,
        });
        assert_eq!(
            decode(&bytes).0,
            [
                ("mov edi,12345678h".to_owned(), 5),
                ("jmp 000000000000000Ah".to_owned(), 5),
            ]
        );
        // The jump's displacement is the last four bytes, which the relocation fills.
        assert_eq!(
            fixups,
            [Fixup {
                offset: 6,
                kind: Reloc::X86CallPLTRel4,
                target: Target::Tail,
                addend: -4,
            }]
        );
        assert_eq!(fixups[0].offset as usize + 4, bytes.len());
    }

    #[test]
    fn the_tail_loads_the_table_address_and_jumps_to_the_handler() {
        let (bytes, fixups) = EntryIsa::X86_64.encode(Piece::Tail);
        let (text, instrs) = decode(&bytes);
        // With a zero displacement, the RIP-relative load reaches the end of its own instruction.
        assert_eq!(
            text,
            [
                ("mov rsi,[7]".to_owned(), 7),
                ("jmp 000000000000000Ch".to_owned(), 5),
            ]
        );
        assert_eq!(instrs[0].memory_base(), Register::RIP);
        assert_eq!(instrs[0].op0_register(), Register::RSI);
        assert_eq!(
            fixups,
            [
                Fixup {
                    offset: 3,
                    kind: Reloc::X86GOTPCRel4,
                    target: Target::NameTable,
                    addend: -4,
                },
                Fixup {
                    offset: 8,
                    kind: Reloc::X86CallPLTRel4,
                    target: Target::Handler,
                    addend: -4,
                },
            ]
        );
        // Each relocated field is the last four bytes of its instruction.
        assert_eq!(fixups[0].offset + 4, 7);
        assert_eq!(fixups[1].offset as usize + 4, bytes.len());
    }

    /// Decodes little-endian aarch64 `bytes` at address 0 and returns each instruction's text.
    fn decode_aarch64(bytes: &[u8]) -> Vec<String> {
        use yaxpeax_arch::{Arch, Decoder, U8Reader};
        use yaxpeax_arm::armv8::a64::ARMv8;

        assert_eq!(bytes.len() % 4, 0, "{bytes:02x?}");
        bytes
            .chunks(4)
            .map(|word| {
                let mut reader = U8Reader::new(word);
                let instr = <ARMv8 as Arch>::Decoder::default()
                    .decode(&mut reader)
                    .unwrap_or_else(|e| panic!("invalid instruction {word:02x?}: {e}"));
                instr.to_string()
            })
            .collect()
    }

    #[test]
    fn an_aarch64_entry_loads_its_offset_and_branches_through_its_relocation() {
        let (bytes, fixups) = EntryIsa::Aarch64.encode(Piece::Entry {
            name_offset: 0x1234_5678,
        });
        // `mov` is the disassembler's name for `movz`. The branch's offset is the word the
        // relocation fills.
        assert_eq!(
            decode_aarch64(&bytes),
            ["mov w0, #0x5678", "movk w0, #0x1234, lsl #16", "b $+0x0"]
        );
        assert_eq!(
            fixups,
            [Fixup {
                offset: 8,
                kind: Reloc::Arm64Call,
                target: Target::Tail,
                addend: 0,
            }]
        );
    }

    #[test]
    fn an_aarch64_entry_with_a_small_offset_still_clears_the_high_half() {
        let (bytes, _) = EntryIsa::Aarch64.encode(Piece::Entry { name_offset: 7 });
        assert_eq!(
            decode_aarch64(&bytes)[..2],
            ["mov w0, #0x7", "movk w0, #0x0, lsl #16"]
        );
    }

    #[test]
    fn the_aarch64_tail_computes_the_table_address_and_branches_to_the_handler() {
        let (bytes, fixups) = EntryIsa::Aarch64.encode(Piece::Tail);
        assert_eq!(
            decode_aarch64(&bytes),
            ["adrp x1, $+0x0", "add x1, x1, #0x0", "b $+0x0"]
        );
        assert_eq!(
            fixups,
            [
                Fixup {
                    offset: 0,
                    kind: Reloc::Aarch64AdrPrelPgHi21,
                    target: Target::NameTable,
                    addend: 0,
                },
                Fixup {
                    offset: 4,
                    kind: Reloc::Aarch64AddAbsLo12Nc,
                    target: Target::NameTable,
                    addend: 0,
                },
                Fixup {
                    offset: 8,
                    kind: Reloc::Arm64Call,
                    target: Target::Handler,
                    addend: 0,
                },
            ]
        );
    }

    /// A triple of `arch` on `system`.
    fn triple(
        arch: Architecture,
        system: target_lexicon::OperatingSystem,
    ) -> target_lexicon::Triple {
        target_lexicon::Triple {
            architecture: arch,
            operating_system: system,
            ..target_lexicon::Triple::unknown()
        }
    }

    #[test]
    fn only_x86_64_and_little_endian_aarch64_get_entries() {
        use target_lexicon::{OperatingSystem::Linux, Riscv64Architecture};

        assert_eq!(
            EntryIsa::of(&triple(Architecture::X86_64, Linux)).ok(),
            Some(EntryIsa::X86_64)
        );
        assert_eq!(
            EntryIsa::of(&triple(
                Architecture::Aarch64(Aarch64Architecture::Aarch64),
                Linux
            ))
            .ok(),
            Some(EntryIsa::Aarch64)
        );
        for arch in [
            Architecture::Aarch64(Aarch64Architecture::Aarch64be),
            Architecture::Riscv64(Riscv64Architecture::Riscv64),
            Architecture::S390x,
        ] {
            let Err(CompilerError::Codegen(message)) = EntryIsa::of(&triple(arch, Linux)) else {
                panic!("{arch} must be refused");
            };
            assert!(message.ends_with(&format!("not {arch}")), "{message}");
        }
    }

    #[test]
    fn windows_entries_use_its_argument_registers() {
        let isa = EntryIsa::of(&triple(
            Architecture::X86_64,
            target_lexicon::OperatingSystem::Windows,
        ))
        .unwrap();
        assert_eq!(isa, EntryIsa::X86_64Windows);
        let (entry, entry_fixups) = isa.encode(Piece::Entry {
            name_offset: 0x1234_5678,
        });
        assert_eq!(
            decode(&entry).0,
            [
                ("mov ecx,12345678h".to_owned(), 5),
                ("jmp 000000000000000Ah".to_owned(), 5),
            ]
        );
        let (tail, tail_fixups) = isa.encode(Piece::Tail);
        assert_eq!(
            decode(&tail).0,
            [
                ("mov rdx,[7]".to_owned(), 7),
                ("jmp 000000000000000Ch".to_owned(), 5),
            ]
        );
        // The relocated fields are where the other x86-64 encoding has them.
        assert_eq!(
            entry_fixups,
            EntryIsa::X86_64.encode(Piece::Entry { name_offset: 0 }).1
        );
        assert_eq!(tail_fixups, EntryIsa::X86_64.encode(Piece::Tail).1);
    }

    #[test]
    fn the_name_table_holds_each_name_after_its_length() {
        let names = ["A.f()V".to_owned(), String::new(), "p/B.g(I)J".to_owned()];
        let (table, offsets) = name_table(&names);
        assert_eq!(offsets, [0, 10, 14]);
        for (name, &offset) in names.iter().zip(&offsets) {
            let at = offset as usize;
            let len = u32::from_le_bytes(table[at..at + 4].try_into().unwrap()) as usize;
            assert_eq!(&table[at + 4..at + 4 + len], name.as_bytes());
        }
        assert_eq!(
            table.len(),
            names.iter().map(|n| n.len() + 4).sum::<usize>()
        );
    }
}
