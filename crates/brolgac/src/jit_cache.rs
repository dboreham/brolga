//! A cache of `--run` compiles that the differential suites share for one verify run.
//!
//! Only the test build has it: `scripts/guards/verify.py` turns on the `test-jit-cache` feature, so
//! release and dist builds contain none of this. `BROLGAC_TEST_JIT_CACHE` names the folder.
//! `scripts/guards/verify.py` creates it empty and removes it at the end of the run.
//!
//! A miss compiles as every `--run` does, with the JIT module wrapped in a [`Recorder`] that
//! passes each call on unchanged and keeps a copy of each declaration and definition. The entry
//! is stored before the program runs, because a program may end the process. A hit replays the
//! copy into a fresh JIT module, which relocates it against this process's runtime, and runs it.
//!
//! The key covers everything the compile reads:
//!
//! - The running compiler binary's bytes, which hold the compiler, Cranelift and the runtime.
//! - The host ISA as `--run` configures it.
//! - The entry class, every class file's bytes in order, and the `OptConfig` and
//!   `ProgramSettings` through their derived `Hash`.
//!
//! The program's arguments are not in the key, since only the run reads them.
//!
//! The compile reads no environment variable. The runtime reads `JRT_GC_STRESS` when the program
//! runs, so plain and stress runs share entries.
//!
//! An entry is one file: [`MAGIC`], the SHA-256 of the payload, then the payload. A file that is
//! short, carries other magic, or fails its checksum or decoding is a miss, and the compile
//! replaces it. A lock file per key makes processes that want the same entry wait for one
//! compile.

use std::hash::{Hash, Hasher};
use std::path::Path;
use std::{
    ffi::OsString,
    fs::{self, File},
};

use brolga_frontend::lift_program_with_library;
use cranelift_codegen::{binemit, control::ControlPlane, ir, isa::TargetIsa};
use cranelift_module::{
    DataDescription, DataId, FuncId, Linkage, Module, ModuleDeclarations, ModuleReloc,
    ModuleRelocTarget, ModuleResult,
};
use pliron::context::Context;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::{
    CompileArtifacts, CompilerError, Contents, OptConfig, ProgramSettings, VerifyCodegen,
    WrongAnalysis,
    codegen::{self, JitModule},
    run_lifted_jit_with,
};

/// The first bytes of every entry.
const MAGIC: &[u8; 8] = b"brjitc01";

/// Compiles and runs `class_binaries` from `entry_class` as `--run` does, taking the compiled
/// module from `root` when a run with the same key has stored it. `program_args` is what `main`
/// receives.
pub fn run(
    root: &Path,
    class_binaries: &[Vec<u8>],
    entry_class: &str,
    opt_config: &OptConfig,
    settings: ProgramSettings,
    program_args: &[OsString],
) -> Result<(i32, CompileArtifacts), CompilerError> {
    let program = Program {
        compiler: &compiler_hash()?,
        isa: &codegen::jit_isa_description(opt_config.verify_codegen)?,
        class_binaries,
        entry_class,
        opt_config,
        settings,
    };
    let path = root.join(program.key());
    let lock = File::create(path.with_extension("lock"))?;
    lock.lock()?;
    if let Some((recording, artifacts)) = read(&path) {
        drop(lock);
        let exit_code = replay(&recording, opt_config.verify_codegen, program_args)?;
        return Ok((exit_code, artifacts));
    }

    let ctx = &mut Context::new();
    let lifted = lift_program_with_library(
        ctx,
        None,
        class_binaries,
        brolga_frontend::KnownFacts::default(),
        entry_class,
    )?;
    let contents = Contents {
        wrong_analysis: WrongAnalysis::default(),
        resources: None,
        settings_record: &[],
    };
    run_lifted_jit_with(
        ctx,
        lifted,
        opt_config,
        settings,
        contents,
        program_args,
        |emission, module, artifacts| {
            let mut recorder = Recorder {
                inner: module,
                steps: Vec::new(),
            };
            let main = emission.emit_into(&mut recorder)?;
            let recording = Recording {
                steps: recorder.steps,
                main,
            };
            store(root, &path, recording, artifacts)?;
            drop(lock);
            Ok(main)
        },
    )
}

/// The declarations, code, data and relocations that the entry at `path` replays, encoded, for
/// a test that compares two entries.
#[doc(hidden)]
pub fn recorded_module(path: &Path) -> Vec<u8> {
    let (recording, _) = read(path).expect("a whole entry");
    postcard::to_allocvec(&recording).expect("encode the recording")
}

/// A SHA-256 of the running compiler binary.
fn compiler_hash() -> Result<Vec<u8>, CompilerError> {
    let exe = std::env::current_exe()?;
    Ok(Sha256::digest(fs::read(exe)?).to_vec())
}

/// What the compile of one `--run` reads.
struct Program<'a> {
    compiler: &'a [u8],
    isa: &'a str,
    class_binaries: &'a [Vec<u8>],
    entry_class: &'a str,
    opt_config: &'a OptConfig,
    settings: ProgramSettings,
}

impl Program<'_> {
    /// The entry's file name, a hex SHA-256 of every input.
    fn key(&self) -> String {
        let mut h = KeyHasher(Sha256::new());
        self.compiler.hash(&mut h);
        self.isa.hash(&mut h);
        self.entry_class.hash(&mut h);
        self.class_binaries.hash(&mut h);
        // The number of jobs changes no byte of what is compiled.
        let opt_config = OptConfig {
            jobs: None,
            ..self.opt_config.clone()
        };
        opt_config.hash(&mut h);
        self.settings.hash(&mut h);
        let digest = h.0.finalize();
        let hex: String = digest.iter().map(|b| format!("{b:02x}")).collect();
        format!("{hex}.jit")
    }
}

/// Feeds a derived `Hash` into SHA-256. Slices and strings write their length or a terminator
/// first, so adjacent fields cannot run together.
struct KeyHasher(Sha256);

impl Hasher for KeyHasher {
    fn write(&mut self, bytes: &[u8]) {
        self.0.update(bytes);
    }

    fn finish(&self) -> u64 {
        unreachable!("the key is read with finalize")
    }
}

/// Every call that changed the JIT module during one compile, in order, and the id of `main`.
#[derive(Serialize, Deserialize)]
struct Recording {
    steps: Vec<Step>,
    main: FuncId,
}

/// One declaration or definition, with the id the module gave it.
#[derive(Serialize, Deserialize)]
enum Step {
    DeclareFunction {
        name: String,
        linkage: Linkage,
        signature: ir::Signature,
        id: FuncId,
    },
    DeclareAnonymousFunction {
        signature: ir::Signature,
        id: FuncId,
    },
    DeclareData {
        name: String,
        linkage: Linkage,
        writable: bool,
        tls: bool,
        id: DataId,
    },
    DeclareAnonymousData {
        writable: bool,
        tls: bool,
        id: DataId,
    },
    DefineFunction {
        id: FuncId,
        alignment: u64,
        bytes: Vec<u8>,
        relocs: Vec<Reloc>,
    },
    DefineData {
        id: DataId,
        data: DataDescription,
    },
}

/// A [`ModuleReloc`], which has no serde form of its own.
#[derive(Serialize, Deserialize)]
struct Reloc {
    offset: u32,
    kind: binemit::Reloc,
    target: ModuleRelocTarget,
    addend: i64,
}

impl From<&ModuleReloc> for Reloc {
    fn from(r: &ModuleReloc) -> Self {
        Reloc {
            offset: r.offset,
            kind: r.kind,
            target: r.name.clone(),
            addend: r.addend,
        }
    }
}

impl Reloc {
    fn to_module(&self) -> ModuleReloc {
        ModuleReloc {
            offset: self.offset,
            kind: self.kind,
            name: self.target.clone(),
            addend: self.addend,
        }
    }
}

/// A JIT module that passes every call on unchanged and records what each one changed.
struct Recorder<'m> {
    inner: &'m mut JitModule,
    steps: Vec<Step>,
}

impl Module for Recorder<'_> {
    fn isa(&self) -> &dyn TargetIsa {
        self.inner.isa()
    }

    fn declarations(&self) -> &ModuleDeclarations {
        self.inner.declarations()
    }

    fn declare_function(
        &mut self,
        name: &str,
        linkage: Linkage,
        signature: &ir::Signature,
    ) -> ModuleResult<FuncId> {
        let id = self.inner.declare_function(name, linkage, signature)?;
        self.steps.push(Step::DeclareFunction {
            name: name.to_owned(),
            linkage,
            signature: signature.clone(),
            id,
        });
        Ok(id)
    }

    fn declare_anonymous_function(&mut self, signature: &ir::Signature) -> ModuleResult<FuncId> {
        let id = self.inner.declare_anonymous_function(signature)?;
        self.steps.push(Step::DeclareAnonymousFunction {
            signature: signature.clone(),
            id,
        });
        Ok(id)
    }

    fn declare_data(
        &mut self,
        name: &str,
        linkage: Linkage,
        writable: bool,
        tls: bool,
    ) -> ModuleResult<DataId> {
        let id = self.inner.declare_data(name, linkage, writable, tls)?;
        self.steps.push(Step::DeclareData {
            name: name.to_owned(),
            linkage,
            writable,
            tls,
            id,
        });
        Ok(id)
    }

    fn declare_anonymous_data(&mut self, writable: bool, tls: bool) -> ModuleResult<DataId> {
        let id = self.inner.declare_anonymous_data(writable, tls)?;
        self.steps
            .push(Step::DeclareAnonymousData { writable, tls, id });
        Ok(id)
    }

    /// Compiles through the JIT module, then copies the code and relocations it was given, as
    /// `JITModule::define_function_with_control_plane` derives them from the context.
    fn define_function_with_control_plane(
        &mut self,
        id: FuncId,
        ctx: &mut cranelift_codegen::Context,
        ctrl_plane: &mut ControlPlane,
    ) -> ModuleResult<()> {
        self.inner
            .define_function_with_control_plane(id, ctx, ctrl_plane)?;
        let code = ctx
            .compiled_code()
            .expect("a defined function leaves its compiled code in the context");
        let relocs = code
            .buffer
            .relocs()
            .iter()
            .map(|r| Reloc::from(&ModuleReloc::from_mach_reloc(r, &ctx.func, id)))
            .collect();
        self.steps.push(Step::DefineFunction {
            id,
            alignment: u64::from(code.buffer.min_alignment),
            bytes: code.code_buffer().to_vec(),
            relocs,
        });
        Ok(())
    }

    fn define_function_bytes(
        &mut self,
        id: FuncId,
        alignment: u64,
        bytes: &[u8],
        relocs: &[ModuleReloc],
    ) -> ModuleResult<()> {
        self.inner
            .define_function_bytes(id, alignment, bytes, relocs)?;
        self.steps.push(Step::DefineFunction {
            id,
            alignment,
            bytes: bytes.to_vec(),
            relocs: relocs.iter().map(Reloc::from).collect(),
        });
        Ok(())
    }

    fn define_data(&mut self, id: DataId, data: &DataDescription) -> ModuleResult<()> {
        self.inner.define_data(id, data)?;
        self.steps.push(Step::DefineData {
            id,
            data: data.clone(),
        });
        Ok(())
    }
}

/// Defines `recording`'s steps in a fresh JIT module and runs its `main`.
fn replay(
    recording: &Recording,
    verify_codegen: VerifyCodegen,
    program_args: &[OsString],
) -> Result<i32, CompilerError> {
    let codegen_error = |e: cranelift_module::ModuleError| CompilerError::Codegen(e.to_string());
    let mut module = codegen::new_jit_module(verify_codegen)?;
    for step in &recording.steps {
        match step {
            Step::DeclareFunction {
                name,
                linkage,
                signature,
                id,
            } => {
                let got = module
                    .declare_function(name, *linkage, signature)
                    .map_err(codegen_error)?;
                assert_eq!(got, *id, "replayed declaration of `{name}` got another id");
            }
            Step::DeclareAnonymousFunction { signature, id } => {
                let got = module
                    .declare_anonymous_function(signature)
                    .map_err(codegen_error)?;
                assert_eq!(got, *id, "replayed anonymous function got another id");
            }
            Step::DeclareData {
                name,
                linkage,
                writable,
                tls,
                id,
            } => {
                let got = module
                    .declare_data(name, *linkage, *writable, *tls)
                    .map_err(codegen_error)?;
                assert_eq!(got, *id, "replayed declaration of `{name}` got another id");
            }
            Step::DeclareAnonymousData { writable, tls, id } => {
                let got = module
                    .declare_anonymous_data(*writable, *tls)
                    .map_err(codegen_error)?;
                assert_eq!(got, *id, "replayed anonymous data got another id");
            }
            Step::DefineFunction {
                id,
                alignment,
                bytes,
                relocs,
            } => {
                let relocs: Vec<ModuleReloc> = relocs.iter().map(Reloc::to_module).collect();
                module
                    .define_function_bytes(*id, *alignment, bytes, &relocs)
                    .map_err(codegen_error)?;
            }
            Step::DefineData { id, data } => {
                module.define_data(*id, data).map_err(codegen_error)?;
            }
        }
    }
    codegen::run_jit_main(module, recording.main, program_args)
}

/// What an entry's checksum covers.
#[derive(Serialize, Deserialize)]
struct Payload {
    recording: Recording,
    /// JSON, because the artifacts use internally tagged enums, which postcard cannot read.
    artifacts_json: Vec<u8>,
}

/// Writes the entry at `path` through a temporary file in `root`, so a reader sees a whole
/// entry or the one it replaces.
fn store(
    root: &Path,
    path: &Path,
    recording: Recording,
    artifacts: &CompileArtifacts,
) -> Result<(), CompilerError> {
    let artifacts_json = serde_json::to_vec(artifacts).expect("serialize compile artifacts");
    let payload = postcard::to_allocvec(&Payload {
        recording,
        artifacts_json,
    })
    .expect("encode the recording");
    let mut bytes = MAGIC.to_vec();
    bytes.extend_from_slice(&Sha256::digest(&payload));
    bytes.extend_from_slice(&payload);
    let file = tempfile::NamedTempFile::new_in(root)?;
    fs::write(file.path(), &bytes)?;
    file.persist(path).map_err(|e| e.error)?;
    Ok(())
}

/// The recording and artifacts at `path`, or `None` when there is no whole, valid entry.
fn read(path: &Path) -> Option<(Recording, CompileArtifacts)> {
    let bytes = fs::read(path).ok()?;
    let rest = bytes.strip_prefix(MAGIC.as_slice())?;
    let (digest, payload) = rest.split_at_checked(32)?;
    if Sha256::digest(payload).as_slice() != digest {
        return None;
    }
    let payload: Payload = postcard::from_bytes(payload).ok()?;
    let artifacts = serde_json::from_slice(&payload.artifacts_json).ok()?;
    Some((payload.recording, artifacts))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Assertions, OptStats, PhaseTimes, ResourcePlan};

    fn artifacts() -> CompileArtifacts {
        CompileArtifacts {
            warnings: Vec::new(),
            java_ir_before_opt: None,
            java_ir: None,
            jrt_ir: Some("jrt".to_owned()),
            opt_stats: OptStats::default(),
            phase_times: PhaseTimes::default(),
            resources: ResourcePlan::default(),
            why: crate::why::WhyReport::default(),
        }
    }

    /// A recording with a declaration, a function with a relocation and a data object.
    fn recording() -> Recording {
        let mut signature = ir::Signature::new(cranelift_codegen::isa::CallConv::SystemV);
        signature.params.push(ir::AbiParam::new(ir::types::I64));
        let mut data = DataDescription::new();
        data.define(vec![1, 2, 3].into_boxed_slice());
        let main = FuncId::from_u32(0);
        Recording {
            steps: vec![
                Step::DeclareFunction {
                    name: "main".to_owned(),
                    linkage: Linkage::Export,
                    signature,
                    id: main,
                },
                Step::DefineFunction {
                    id: main,
                    alignment: 16,
                    bytes: vec![0xc3],
                    relocs: vec![Reloc {
                        offset: 0,
                        kind: binemit::Reloc::Abs8,
                        target: ModuleRelocTarget::user(0, 1),
                        addend: -4,
                    }],
                },
                Step::DefineData {
                    id: DataId::from_u32(0),
                    data,
                },
            ],
            main,
        }
    }

    #[test]
    fn every_input_is_in_the_key() {
        let classes = vec![vec![1u8, 2], vec![3]];
        let opt = OptConfig::all_enabled();
        let base = Program {
            compiler: b"compiler",
            isa: "x86_64 flags",
            class_binaries: &classes,
            entry_class: "Main",
            opt_config: &opt,
            settings: ProgramSettings::default(),
        };
        let key = base.key();
        let reordered = vec![vec![3u8], vec![1, 2]];
        let joined = vec![vec![1u8, 2, 3]];
        let unopt = OptConfig::disabled();
        let other_verification = OptConfig {
            verify_codegen: match opt.verify_codegen {
                VerifyCodegen::Off => VerifyCodegen::On,
                VerifyCodegen::On => VerifyCodegen::Off,
            },
            ..opt.clone()
        };
        let threaded = OptConfig {
            jobs: std::num::NonZeroUsize::new(3),
            ..opt.clone()
        };
        let same = Program {
            opt_config: &threaded,
            ..base
        };
        assert_eq!(same.key(), key, "the number of jobs is part of the key");
        let asserting = ProgramSettings {
            assertions: Assertions::Enabled,
            ..ProgramSettings::default()
        };
        let changed = [
            Program {
                compiler: b"compiler2",
                ..base
            },
            Program {
                isa: "x86_64 other flags",
                ..base
            },
            Program {
                class_binaries: &reordered,
                ..base
            },
            Program {
                class_binaries: &joined,
                ..base
            },
            Program {
                entry_class: "Other",
                ..base
            },
            Program {
                opt_config: &unopt,
                ..base
            },
            Program {
                opt_config: &other_verification,
                ..base
            },
            Program {
                settings: asserting,
                ..base
            },
        ];
        for program in changed {
            assert_ne!(program.key(), key);
        }
        assert_eq!(base.key(), key);
    }

    #[test]
    fn a_stored_entry_reads_back_whole() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("entry.jit");
        store(dir.path(), &path, recording(), &artifacts()).unwrap();
        let (read_back, artifacts) = read(&path).expect("a whole entry");
        assert_eq!(artifacts.jrt_ir(), "jrt");
        assert_eq!(read_back.main, FuncId::from_u32(0));
        assert_eq!(read_back.steps.len(), 3);
        let Step::DefineFunction { relocs, bytes, .. } = &read_back.steps[1] else {
            panic!("the second step defines main");
        };
        assert_eq!(bytes, &[0xc3]);
        let reloc = relocs[0].to_module();
        assert_eq!(
            (reloc.offset, reloc.kind, reloc.addend),
            (0, binemit::Reloc::Abs8, -4)
        );
        assert_eq!(
            fs::read_dir(dir.path()).unwrap().count(),
            1,
            "no staging file left"
        );
    }

    #[test]
    fn a_damaged_entry_is_a_miss() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("entry.jit");
        store(dir.path(), &path, recording(), &artifacts()).unwrap();
        let whole = fs::read(&path).unwrap();
        let last = whole.len() - 1;
        let mut flipped = whole.clone();
        flipped[last] ^= 1;
        let mut other_magic = whole.clone();
        other_magic[0] ^= 1;
        let damaged: [&[u8]; 5] = [
            &whole[..whole.len() / 2],
            &whole[..MAGIC.len() + 10],
            &[],
            &flipped,
            &other_magic,
        ];
        for bytes in damaged {
            fs::write(&path, bytes).unwrap();
            assert!(read(&path).is_none());
        }
        assert!(read(&dir.path().join("absent.jit")).is_none());
    }
}
