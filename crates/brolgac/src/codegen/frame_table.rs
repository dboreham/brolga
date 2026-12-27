//! The frame table stack traces read: the frame chain of every call's return address.

use rustc_hash::FxHashMap;
use std::{
    collections::BTreeMap,
    fmt::Write as _,
    mem::{offset_of, size_of},
};

use brolga_frontend::{
    ChainId, MessageId, MethodIdx, NullAction, NullSource, RUNTIME_GLUE_PACKAGE, is_library_class,
    mangle_class_meta_symbol, mangle_method_symbol, shown, shown_names,
};
use brolga_rt::{
    c_calls::{CCallSite, CCallSites},
    frame_format::{
        FrameTable, METHOD_HIDDEN, METHOD_LIBRARY, METHOD_LOGGER, NULL_ASSIGN_FIELD, NULL_FIXED,
        NULL_INVOKE, NULL_READ_FIELD, SOURCE_EXPRESSION, SOURCE_NONE, SOURCE_RESULT, write,
        write_optional,
    },
};
use cranelift_codegen::{CompiledCode, ir::SourceLoc};
use cranelift_module::{DataDescription, DataId, FuncId, Linkage, Module};

use super::define_readonly_bytes;
use crate::{CompilerError, layout::offset_u32, lowering::JrtFrames};

/// The source location codegen gives the instructions of a `jrt` op with frame chain `chain`.
pub(super) fn chain_srcloc(chain: Option<ChainId>) -> SourceLoc {
    chain.map_or_else(SourceLoc::default, |c| SourceLoc::new(c.0))
}

/// Marks the source location of an instruction that calls C, so that its return address can be
/// told from those of calls to the runtime and to Java. No chain is numbered this high.
const TO_C: u32 = 1 << 30;

/// The source location of the call to C numbered `number` among those of its function, which
/// tells each call instruction from every other, two on one line too.
pub(super) fn c_call_srcloc(number: usize) -> SourceLoc {
    let number = u32::try_from(number).expect("a function has few calls to C");
    assert!(number < TO_C, "a call's number leaves the mark free");
    SourceLoc::new(number | TO_C)
}

/// Makes source locations in `func` relative to 0. Cranelift stores each one relative to the
/// function's base and reserves the relative value `0x7fff_ffff` for "none", so with the first
/// chain as the base, the chain one below it would read as none.
pub(super) fn pin_srcloc_base(func: &mut cranelift_codegen::ir::Function) {
    let base = func.params.ensure_base_srcloc(SourceLoc::new(0));
    assert_eq!(
        base,
        SourceLoc::new(0),
        "a function's source locations are relative to 0"
    );
}

/// The calls of one compiled function, as return-address offsets.
pub(super) struct CallSites {
    /// Every call, with its frame chain.
    pub sites: Vec<(u32, ChainId)>,
    /// Those of `sites` that call C.
    pub to_c: Vec<(u32, ChainId)>,
    /// Where each numbered call to C returns to, or `None` for one that the compiled code does
    /// not have, having removed it as unreachable.
    pub numbered: Vec<Option<u32>>,
}

/// The calls of one compiled function, as return-address offsets and frame chains.
pub(super) struct FunctionSites {
    pub func_id: FuncId,
    pub sites: Vec<(u32, ChainId)>,
    /// Those of `sites` that call C.
    pub to_c: Vec<(u32, ChainId)>,
}

/// Reads the frame chain of every call in `compiled`, function `symbol`, whose calls to C are
/// numbered in `c_chains`. A call takes the source
/// location of the byte before its return address, which lies inside the call instruction, so
/// it reports the line of the call and never that of the next statement. In a function lowered
/// from a Java method, every call has a chain; one that lacks it would drop a frame from every
/// trace through it.
pub(super) fn call_sites(
    compiled: &CompiledCode,
    symbol: &str,
    frames: &JrtFrames,
    c_chains: &[ChainId],
) -> CallSites {
    let srclocs = compiled.buffer.get_srclocs_sorted();
    let java = frames.java_funcs.contains(symbol);
    let mut sites = Vec::new();
    let mut to_c = Vec::new();
    let mut numbered = vec![None; c_chains.len()];
    for call in compiled.buffer.call_sites() {
        let at = call.ret_addr - 1;
        let idx = srclocs.partition_point(|s| s.end <= at);
        let loc = srclocs
            .get(idx)
            .filter(|s| s.start <= at)
            .map(|s| s.loc.as_abs())
            .filter(|loc| !loc.is_default());
        match loc {
            Some(loc) if loc.bits() & TO_C != 0 => {
                let number = (loc.bits() & !TO_C) as usize;
                assert!(
                    numbered[number].replace(call.ret_addr).is_none(),
                    "two calls of `{symbol}` have the number of one call to C"
                );
                let site = (call.ret_addr, c_chains[number]);
                sites.push(site);
                to_c.push(site);
            }
            Some(loc) => sites.push((call.ret_addr, ChainId(loc.bits()))),
            None => assert!(
                !java,
                "call at offset {at:#x} of `{symbol}` has no frame chain, so a stack trace \
                 through it would miss a frame"
            ),
        }
    }
    CallSites {
        sites,
        to_c,
        numbered,
    }
}

/// Encodes the calls of every function as the frame table stream (`brolga_rt::frame_format`)
/// and defines it, with the function addresses and the `FrameTable` that points at both. Only
/// chains a call uses, and their callers, are kept.
pub(super) fn emit_frame_table<M: Module>(
    module: &mut M,
    functions: &[FunctionSites],
    frames: &JrtFrames,
) -> Result<(DataId, Vec<TableMethod>), CompilerError> {
    let mut builder = TableBuilder::new(frames);
    let functions: Vec<(FuncId, Vec<(u32, u32)>)> = functions
        .iter()
        .filter(|f| !f.sites.is_empty())
        .map(|f| {
            let mut sites: Vec<(u32, u32)> = f
                .sites
                .iter()
                .map(|&(ret_offset, chain)| (ret_offset, builder.chain(chain)))
                .collect();
            sites.sort_unstable();
            (f.func_id, sites)
        })
        .collect();

    let mut stream = Vec::new();
    write(&mut stream, len_u32(builder.strings.len()));
    for s in &builder.strings {
        write(&mut stream, len_u32(s.len()));
        stream.extend_from_slice(s.as_bytes());
    }
    write(&mut stream, len_u32(builder.methods.len()));
    for m in &builder.methods {
        write(&mut stream, m.class);
        write(&mut stream, m.name);
        write_optional(&mut stream, m.file);
        write(&mut stream, m.flags);
    }
    write(&mut stream, len_u32(builder.frames.len()));
    for f in &builder.frames {
        write(&mut stream, f.method);
        write_optional(&mut stream, f.line);
        write_optional(&mut stream, f.caller);
    }
    write(&mut stream, len_u32(builder.messages.len()));
    for m in &builder.messages {
        write(&mut stream, m.action);
        write(&mut stream, m.name);
        write(&mut stream, m.source);
        if let Some(text) = m.text {
            write(&mut stream, text);
        }
    }
    write(&mut stream, len_u32(builder.reports.len()));
    let mut previous = 0;
    for &(frame, message) in &builder.reports {
        write(&mut stream, frame - previous);
        write(&mut stream, message);
        previous = frame;
    }
    write(&mut stream, len_u32(functions.len()));
    for (_, sites) in &functions {
        write(&mut stream, len_u32(sites.len()));
        let mut previous = 0;
        for &(ret_offset, frame) in sites {
            write(&mut stream, ret_offset - previous);
            write(&mut stream, frame);
            previous = ret_offset;
        }
    }

    let stream_id = define_readonly_bytes(module, "jrt_frame_stream", &stream, 1)?;
    let funcs_id = define_funcs(module, &functions)?;
    let mut raw = vec![0u8; size_of::<FrameTable>()];
    for (len_offset, len) in [
        (offset_of!(FrameTable, stream_len), stream.len()),
        (offset_of!(FrameTable, funcs_len), functions.len()),
    ] {
        raw[len_offset..len_offset + 8].copy_from_slice(&(len as u64).to_le_bytes());
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    for (data, ptr_offset) in [
        (Some(stream_id), offset_of!(FrameTable, stream)),
        (funcs_id, offset_of!(FrameTable, funcs)),
    ] {
        if let Some(data) = data {
            let gv = module.declare_data_in_data(data, &mut desc);
            desc.write_data_addr(offset_u32(ptr_offset), gv, 0);
        }
    }
    let id = module
        .declare_data("jrt_frame_table", Linkage::Local, false, false)
        .map_err(codegen_error)?;
    module.define_data(id, &desc).map_err(codegen_error)?;
    Ok((id, builder.named))
}

/// What the side tables hold of one method of the frame table, in the table's method order.
pub(super) struct TableMethod {
    /// The class the frame names.
    pub class: String,
    pub descriptor: String,
}

/// Defines one class record pointer for each method of the table.
pub(super) fn emit_method_classes<M: Module>(
    module: &mut M,
    methods: &[TableMethod],
    meta_datas: &FxHashMap<String, DataId>,
) -> Result<DataId, CompilerError> {
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(vec![0u8; methods.len() * 8].into_boxed_slice());
    for (i, method) in methods.iter().enumerate() {
        let meta = *meta_datas
            .get(&mangle_class_meta_symbol(&method.class))
            .expect("the class of a compiled method is laid out");
        let gv = module.declare_data_in_data(meta, &mut desc);
        desc.write_data_addr(offset_u32(i * 8), gv, 0);
    }
    let id = module
        .declare_data("jrt_frame_classes", Linkage::Local, false, false)
        .map_err(codegen_error)?;
    module.define_data(id, &desc).map_err(codegen_error)?;
    Ok(id)
}

/// The start of every line that says a program waits for C.
const WAITING: &str = "brolgac: call to C has not returned";

/// Defines the `CCallSites` that `brolga_rt::c_calls` reads: where each call to C returns to,
/// with the line that names its innermost Java frame as a stack trace would, and the line for a
/// library that is being loaded.
pub(super) fn emit_c_call_sites<M: Module>(
    module: &mut M,
    functions: &[FunctionSites],
    frames: &JrtFrames,
) -> Result<DataId, CompilerError> {
    let mut lines = format!("{WAITING}: loading a library\n");
    let loading_len = lines.len();
    let mut sites: Vec<(FuncId, u32, usize, usize)> = Vec::new();
    for function in functions {
        for &(return_offset, chain) in &function.to_c {
            // The innermost frame that a trace shows.
            let mut frame = frames.chains.get(chain);
            let mut method = shown_method(frames, frame.method);
            while method.step
                && let Some(caller) = frame.caller
            {
                frame = frames.chains.get(caller);
                method = shown_method(frames, frame.method);
            }
            let TraceMethod {
                class,
                printed,
                file,
                ..
            } = method;
            let place = match (file, frame.line) {
                (Some(file), Some(line)) => format!("{file}:{line}"),
                (Some(file), None) => file,
                (None, _) => "Unknown Source".to_owned(),
            };
            let start = lines.len();
            // A step that no visible frame called gives its class alone.
            let name = shown_names::member(&class.replace('/', "."), &printed, "");
            writeln!(lines, "{WAITING}: {name}({place})").expect("writing to a string succeeds");
            sites.push((function.func_id, return_offset, start, lines.len() - start));
        }
    }
    let lines_id = define_readonly_bytes(module, "jrt_c_call_lines", lines.as_bytes(), 1)?;

    let size = size_of::<CCallSite>();
    let mut raw = vec![0u8; sites.len().max(1) * size];
    for (i, &(_, return_offset, _, len)) in sites.iter().enumerate() {
        let at = i * size + offset_of!(CCallSite, return_offset);
        raw[at..at + 4].copy_from_slice(&return_offset.to_le_bytes());
        let at = i * size + offset_of!(CCallSite, line_len);
        raw[at..at + 8].copy_from_slice(&(len as u64).to_le_bytes());
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    let text = module.declare_data_in_data(lines_id, &mut desc);
    for (i, &(func_id, _, start, _)) in sites.iter().enumerate() {
        let function = module.declare_func_in_data(func_id, &mut desc);
        desc.write_function_addr(
            offset_u32(i * size + offset_of!(CCallSite, function)),
            function,
        );
        desc.write_data_addr(
            offset_u32(i * size + offset_of!(CCallSite, line)),
            text,
            i64::try_from(start).expect("the lines fit in i64"),
        );
    }
    let sites_id = module
        .declare_data("jrt_c_call_site_list", Linkage::Local, false, false)
        .map_err(codegen_error)?;
    module.define_data(sites_id, &desc).map_err(codegen_error)?;

    let mut raw = vec![0u8; size_of::<CCallSites>()];
    for (at, value) in [
        (offset_of!(CCallSites, count), sites.len()),
        (offset_of!(CCallSites, loading_len), loading_len),
    ] {
        raw[at..at + 8].copy_from_slice(&(value as u64).to_le_bytes());
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    for (data, at) in [
        (sites_id, offset_of!(CCallSites, sites)),
        (lines_id, offset_of!(CCallSites, loading)),
    ] {
        let value = module.declare_data_in_data(data, &mut desc);
        desc.write_data_addr(offset_u32(at), value, 0);
    }
    let id = module
        .declare_data("jrt_c_call_sites", Linkage::Local, false, false)
        .map_err(codegen_error)?;
    module.define_data(id, &desc).map_err(codegen_error)?;
    Ok(id)
}

/// How a trace shows a method.
struct TraceMethod {
    class: String,
    /// The name the table holds. A step keeps its own, which no trace prints.
    name: String,
    /// The name a line of text prints, empty for a step with none.
    printed: String,
    descriptor: String,
    file: Option<String>,
    /// Whether it is a step of the library that a trace leaves out.
    step: bool,
}

/// How a trace shows method `idx`. The Java body of a built-in class's method is named as that
/// method, so it is not hidden with the rest of the runtime glue.
fn shown_method(frames: &JrtFrames, idx: MethodIdx) -> TraceMethod {
    let id = frames.chains.method(idx);
    let symbol = mangle_method_symbol(&id.class, &id.name, &id.descriptor);
    let (class, name, file) = match frames.helper_methods.get(&symbol) {
        Some((class, name)) => (class, name, None),
        None => (&id.class, &id.name, frames.source_files.get(&id.class)),
    };
    let shown = shown(class, name, &id.descriptor);
    TraceMethod {
        class: shown.owner.to_owned(),
        name: if shown.step { name } else { shown.name }.to_owned(),
        printed: shown.name.to_owned(),
        descriptor: shown.descriptor.into_owned(),
        file: file.cloned(),
        step: shown.step,
    }
}

/// Defines the descriptors of the table's methods: an offset for each method and one past the
/// last, then the bytes the offsets are into.
pub(super) fn emit_method_descriptors<M: Module>(
    module: &mut M,
    methods: &[TableMethod],
) -> Result<DataId, CompilerError> {
    let mut offsets = Vec::new();
    let mut text = Vec::new();
    for method in methods {
        offsets.extend_from_slice(&len_u32(text.len()).to_le_bytes());
        text.extend_from_slice(method.descriptor.as_bytes());
    }
    offsets.extend_from_slice(&len_u32(text.len()).to_le_bytes());
    offsets.extend_from_slice(&text);
    define_readonly_bytes(module, "jrt_frame_descriptors", &offsets, 4)
}

fn len_u32(len: usize) -> u32 {
    u32::try_from(len).expect("frame table counts fit in u32")
}

/// The address of every function with calls, in stream order.
fn define_funcs<M: Module>(
    module: &mut M,
    functions: &[(FuncId, Vec<(u32, u32)>)],
) -> Result<Option<DataId>, CompilerError> {
    if functions.is_empty() {
        return Ok(None);
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(vec![0u8; functions.len() * 8].into_boxed_slice());
    for (i, (func_id, _)) in functions.iter().enumerate() {
        let fref = module.declare_func_in_data(*func_id, &mut desc);
        desc.write_function_addr(offset_u32(i * 8), fref);
    }
    let id = module
        .declare_data("jrt_frame_funcs", Linkage::Local, false, false)
        .map_err(codegen_error)?;
    module.define_data(id, &desc).map_err(codegen_error)?;
    Ok(Some(id))
}

fn codegen_error(e: cranelift_module::ModuleError) -> CompilerError {
    CompilerError::Codegen(e.to_string())
}

struct Frame {
    method: u32,
    line: Option<u32>,
    caller: Option<u32>,
}

/// A message as indices of its strings.
struct Message {
    action: u32,
    name: u32,
    source: u32,
    text: Option<u32>,
}

/// A method as indices of its strings.
struct Method {
    class: u32,
    name: u32,
    file: Option<u32>,
    flags: u32,
}

/// Renumbers the chains calls use, densely, with their methods and deduplicated strings.
struct TableBuilder<'a> {
    frames_in: &'a JrtFrames,
    chain_index: BTreeMap<ChainId, u32>,
    frames: Vec<Frame>,
    method_index: FxHashMap<MethodIdx, u32>,
    methods: Vec<Method>,
    named: Vec<TableMethod>,
    string_index: FxHashMap<String, u32>,
    strings: Vec<String>,
    /// Each distinct message once, since places share them.
    messages: Vec<Message>,
    message_index: FxHashMap<MessageId, u32>,
    /// `(frame, message)` of each frame that reports a null, in frame order.
    reports: Vec<(u32, u32)>,
}

impl<'a> TableBuilder<'a> {
    fn new(frames_in: &'a JrtFrames) -> Self {
        Self {
            frames_in,
            chain_index: BTreeMap::new(),
            frames: Vec::new(),
            method_index: FxHashMap::default(),
            methods: Vec::new(),
            named: Vec::new(),
            string_index: FxHashMap::default(),
            strings: Vec::new(),
            messages: Vec::new(),
            message_index: FxHashMap::default(),
            reports: Vec::new(),
        }
    }

    fn chain(&mut self, id: ChainId) -> u32 {
        if let Some(&index) = self.chain_index.get(&id) {
            return index;
        }
        let frame = *self.frames_in.chains.get(id);
        let caller = frame.caller.map(|c| self.chain(c));
        let method = self.method(frame.method);
        let index = len_u32(self.frames.len());
        self.frames.push(Frame {
            method,
            line: frame.line,
            caller,
        });
        self.chain_index.insert(id, index);
        if let Some(message) = frame.message {
            let message = self.message(message);
            self.reports.push((index, message));
        }
        index
    }

    fn message(&mut self, id: MessageId) -> u32 {
        if let Some(&index) = self.message_index.get(&id) {
            return index;
        }
        let message = self.frames_in.chains.message(id);
        let (action, name) = match &message.action {
            NullAction::Invoke(method) => (NULL_INVOKE, method.as_str()),
            NullAction::ReadField(field) => (NULL_READ_FIELD, field.as_str()),
            NullAction::AssignField(field) => (NULL_ASSIGN_FIELD, field.as_str()),
            NullAction::Fixed(text) => (NULL_FIXED, *text),
        };
        let name = self.string(name);
        let (source, text) = match &message.source {
            None => (SOURCE_NONE, None),
            Some(NullSource::Expression(text)) => (SOURCE_EXPRESSION, Some(self.string(text))),
            Some(NullSource::Result(method)) => (SOURCE_RESULT, Some(self.string(method))),
        };
        let index = len_u32(self.messages.len());
        self.messages.push(Message {
            action,
            name,
            source,
            text,
        });
        self.message_index.insert(id, index);
        index
    }

    /// A method's record, under the names [`shown_method`] gives it.
    fn method(&mut self, idx: MethodIdx) -> u32 {
        if let Some(&index) = self.method_index.get(&idx) {
            return index;
        }
        let TraceMethod {
            class,
            name,
            descriptor,
            file,
            step,
            ..
        } = shown_method(self.frames_in, idx);
        let mut flags = 0;
        if is_library_class(&class) {
            flags |= METHOD_LIBRARY;
        }
        if class.starts_with(RUNTIME_GLUE_PACKAGE) || step {
            flags |= METHOD_HIDDEN;
        }
        if self.frames_in.logger_classes.contains(&class) {
            flags |= METHOD_LOGGER;
        }
        let record = Method {
            class: self.string(&class),
            name: self.string(&name),
            file: file.map(|f| self.string(&f)),
            flags,
        };
        let index = len_u32(self.methods.len());
        self.methods.push(record);
        self.named.push(TableMethod { descriptor, class });
        self.method_index.insert(idx, index);
        index
    }

    fn string(&mut self, s: &str) -> u32 {
        if let Some(&index) = self.string_index.get(s) {
            return index;
        }
        let index = len_u32(self.strings.len());
        self.strings.push(s.to_owned());
        self.string_index.insert(s.to_owned(), index);
        index
    }
}

#[cfg(test)]
mod tests {
    use brolga_frontend::is_library_class;
    use ristretto_classfile::ClassFile;

    /// Every class the library build produces is in `LIBRARY_PACKAGES`, so its frames print as
    /// `java.base` frames. A library class in a new package fails here until the package is added.
    #[test]
    fn library_classes_are_in_library_packages() {
        let out = tempfile::TempDir::new().expect("temp dir");
        let classes = crate::stdlib::compile(&crate::stdlib::workspace_root(), out.path())
            .unwrap_or_else(|e| panic!("{e}"));
        assert!(!classes.is_empty());
        let outside: Vec<String> = classes
            .iter()
            .map(|path| {
                let bytes = std::fs::read(path).expect("read class file");
                let cf = ClassFile::from_bytes(&bytes).expect("parse class file");
                cf.class_name().expect("class name").to_rust_string()
            })
            .filter(|class| !is_library_class(class))
            .collect();
        assert!(
            outside.is_empty(),
            "library classes outside LIBRARY_PACKAGES: {outside:?}"
        );
    }
}
