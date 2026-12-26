//! Stack traces. The compiler emits a frame table that maps the return address of every call in
//! a Java method to the chain of Java frames it stands for, innermost first, so an inlined
//! method still has a frame. `fillInStackTrace` stores raw return addresses; the frames are
//! looked up only when a program reads the trace.

use std::{cell::RefCell, ptr, slice};

use crate::runtime_writes::write_field;
use crate::stack_text::integer_text;
use crate::{
    Piece, alloc_string_joined,
    frame_format::{
        FrameTable, METHOD_HIDDEN, METHOD_LIBRARY, METHOD_LOGGER, NULL_ASSIGN_FIELD, NULL_FIXED,
        NULL_INVOKE, NULL_READ_FIELD, Reader, SOURCE_EXPRESSION, SOURCE_NONE, SOURCE_RESULT,
    },
    gc::{
        ARRAY_PAYLOAD_OFFSET, ClassMeta, JrtArrayHeader, JrtObjectHeader,
        THROWABLE_BACKTRACE_OFFSET, THROWABLE_DETAIL_MSG_OFFSET,
        THROWABLE_STACK_TRACE_DISABLED_OFFSET, THROWABLE_STACK_TRACE_OFFSET,
        for_each_return_address, jrt_alloc_array, runtime_class_meta, with_gc_roots,
    },
};

/// The most frames a trace holds, as on the JVM.
pub const MAX_STACK_TRACE_DEPTH: usize = 1024;

/// A method's class (internal form), name and source file.
struct Method {
    class: &'static [u8],
    name: &'static [u8],
    file: Option<&'static [u8]>,
    flags: u32,
}

/// One frame: its method, its line, and the frame it was inlined into.
struct Frame {
    method: u32,
    line: Option<u32>,
    caller: Option<u32>,
}

/// The frame table, decoded, with call sites resolved to absolute return addresses.
struct Frames {
    /// `(return address, innermost frame)`, sorted by return address.
    sites: Vec<(usize, u32)>,
    frames: Vec<Frame>,
    methods: Vec<Method>,
    messages: Vec<Message>,
    /// `(frame, message)` of each frame that reports a null, sorted by frame.
    reports: Vec<(u32, u32)>,
}

/// What a `NullPointerException` raised at a frame says.
#[derive(Clone, Copy)]
struct Message {
    action: u32,
    name: &'static [u8],
    source: u32,
    text: &'static [u8],
}

thread_local! {
    /// The table the program registered, decoded on first use.
    static FRAMES: RefCell<Option<FrameTableState>> = const { RefCell::new(None) };
}

enum FrameTableState {
    Registered(*const FrameTable),
    Decoded(Frames),
}

/// Registers the compiler-emitted frame table. Decoding waits for the first collection, capture
/// or read, so a program that does none of them does not pay for it.
///
/// # Safety
/// `table` must point to a valid `FrameTable` whose stream and function array stay valid while
/// compiled code runs.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_init_frame_table(table: *const FrameTable) {
    FRAMES.with(|f| *f.borrow_mut() = Some(FrameTableState::Registered(table)));
}

/// Decodes the stream described in `frame_format`.
///
/// Every list is reserved from the counts the stream gives before it is filled, and `None` means
/// the allocator refused one: decoding can be the first thing an exception needs from it.
fn decode(stream: &'static [u8], funcs: &[*const u8]) -> Option<Frames> {
    let mut r = Reader::new(stream);
    let mut strings: Vec<&'static [u8]> = Vec::new();
    let count = r.number() as usize;
    strings.try_reserve_exact(count).ok()?;
    for _ in 0..count {
        let len = r.number() as usize;
        strings.push(r.bytes(len));
    }
    let mut methods = Vec::new();
    let count = r.number() as usize;
    methods.try_reserve_exact(count).ok()?;
    for _ in 0..count {
        methods.push(Method {
            class: strings[r.number() as usize],
            name: strings[r.number() as usize],
            file: r.optional().map(|i| strings[i as usize]),
            flags: r.number(),
        });
    }
    let mut frames = Vec::new();
    let count = r.number() as usize;
    frames.try_reserve_exact(count).ok()?;
    for _ in 0..count {
        frames.push(Frame {
            method: r.number(),
            line: r.optional(),
            caller: r.optional(),
        });
    }
    let mut messages = Vec::new();
    let count = r.number() as usize;
    messages.try_reserve_exact(count).ok()?;
    for _ in 0..count {
        let action = r.number();
        let name = strings[r.number() as usize];
        let source = r.number();
        let text: &[u8] = if source == SOURCE_NONE {
            b""
        } else {
            strings[r.number() as usize]
        };
        messages.push(Message {
            action,
            name,
            source,
            text,
        });
    }
    let mut reports = Vec::new();
    let count = r.number() as usize;
    reports.try_reserve_exact(count).ok()?;
    let mut frame = 0;
    for _ in 0..count {
        frame += r.number();
        reports.push((frame, r.number()));
    }
    let func_count = r.number() as usize;
    assert_eq!(
        func_count,
        funcs.len(),
        "one address per function in the frame table"
    );
    let mut stream_sites = Vec::new();
    let mut ranges: Vec<(usize, usize, usize)> = Vec::new();
    ranges.try_reserve_exact(funcs.len()).ok()?;
    for &func in funcs {
        let start = stream_sites.len();
        let count = r.number() as usize;
        stream_sites.try_reserve(count).ok()?;
        let mut offset = 0usize;
        for _ in 0..count {
            offset += r.number() as usize;
            stream_sites.push((func as usize + offset, r.number()));
        }
        ranges.push((func as usize, start, stream_sites.len()));
    }
    assert!(r.is_at_end(), "the frame table stream has trailing bytes");
    // Each function's sites are in address order already, so ordering the functions orders them
    // all. The heapsort keeps the Rust stack constant, because the first decode can run inside
    // the reserve scope of a runtime-created `StackOverflowError`.
    heapsort_by_address(&mut ranges);
    let mut sites = Vec::new();
    sites.try_reserve_exact(stream_sites.len()).ok()?;
    for &(_, start, end) in &ranges {
        sites.extend_from_slice(&stream_sites[start..end]);
    }
    assert!(
        sites.windows(2).all(|w| w[0].0 < w[1].0),
        "the compiler emits each function's sites in address order, and functions do not overlap"
    );
    Some(Frames {
        sites,
        frames,
        methods,
        messages,
        reports,
    })
}

/// Sorts function records `(address, start, end)` by address, without recursion.
fn heapsort_by_address(v: &mut [(usize, usize, usize)]) {
    fn sift_down(v: &mut [(usize, usize, usize)], mut root: usize, end: usize) {
        loop {
            let mut child = 2 * root + 1;
            if child >= end {
                return;
            }
            if child + 1 < end && v[child + 1].0 > v[child].0 {
                child += 1;
            }
            if v[root].0 >= v[child].0 {
                return;
            }
            v.swap(root, child);
            root = child;
        }
    }
    for root in (0..v.len() / 2).rev() {
        sift_down(v, root, v.len());
    }
    for end in (1..v.len()).rev() {
        v.swap(0, end);
        sift_down(v, 0, end);
    }
}

/// # Safety
/// `data` must be valid for `len` elements for the rest of the run, or `len` must be 0.
unsafe fn raw_slice<T>(data: *const T, len: usize) -> &'static [T] {
    if len == 0 {
        return &[];
    }
    // SAFETY: Caller guarantees `data` is valid for `len` elements.
    unsafe { slice::from_raw_parts(data, len) }
}

/// True once a compiled program has registered its frame table, which every one does at
/// startup. The runtime's own unit tests create exceptions without one, with records smaller
/// than a real `Throwable`, so stack trace work is skipped for them.
pub(crate) fn frame_table_registered() -> bool {
    FRAMES.with(|f| f.borrow().is_some())
}

pub(crate) fn reset_frame_table() {
    FRAMES.with(|f| *f.borrow_mut() = None);
}

/// Decodes the registered frame table now unless it is decoded already. The first collection
/// calls this: a program that collects is one that can exhaust the system allocator, and a
/// decode that waited for the first exception could then fall inside the reserve scope of an
/// `OutOfMemoryError`, with no memory for the table.
pub(crate) fn decode_frame_table() {
    if frame_table_registered() {
        try_decode();
    }
}

/// Decodes the registered table unless it is decoded already, and says whether it is decoded.
/// When the allocator refuses the memory the table stays registered, and a later call tries
/// again.
fn try_decode() -> bool {
    FRAMES.with(|state| {
        let mut state = state.borrow_mut();
        let state = state
            .as_mut()
            .expect("a compiled program registers its frame table at startup");
        if let FrameTableState::Registered(table) = *state {
            // SAFETY: `jrt_init_frame_table`'s caller guarantees the table and the data it
            // points to are valid static data.
            let (stream, funcs) = unsafe {
                let t = &*table;
                (
                    raw_slice(t.stream, t.stream_len),
                    raw_slice(t.funcs, t.funcs_len),
                )
            };
            match decode(stream, funcs) {
                Some(frames) => *state = FrameTableState::Decoded(frames),
                None => return false,
            }
        }
        true
    })
}

/// Whether the registered frame table is decoded.
#[cfg(test)]
pub(crate) fn frames_decoded() -> bool {
    FRAMES.with(|state| matches!(state.borrow().as_ref(), Some(FrameTableState::Decoded(_))))
}

/// Calls `f` with the decoded frames. Only a capture decodes, so every reader holds a
/// non-empty backtrace or a frame handle, which a capture with decoded frames made.
fn with_frames<R>(f: impl FnOnce(&Frames) -> R) -> R {
    FRAMES.with(|state| match state.borrow().as_ref() {
        Some(FrameTableState::Decoded(frames)) => f(frames),
        _ => panic!("frames are read only after a capture decoded them"),
    })
}

impl Frames {
    fn chain_at(&self, ret_pc: usize) -> Option<u32> {
        self.sites
            .binary_search_by_key(&ret_pc, |&(pc, _)| pc)
            .ok()
            .map(|i| self.sites[i].1)
    }

    /// The message of the frame that the call returning to `pc` stands for, after `skip` of its
    /// frames.
    fn message_at(&self, pc: usize, skip: usize) -> Option<Message> {
        let frame = self.chain(self.chain_at(pc)?).nth(skip)?;
        let found = self
            .reports
            .binary_search_by_key(&frame, |&(f, _)| f)
            .ok()?;
        Some(self.messages[self.reports[found].1 as usize])
    }

    /// The frames of chain `id`, innermost first.
    fn chain(&self, id: u32) -> impl Iterator<Item = u32> + '_ {
        std::iter::successors(Some(id), |&n| self.frames[n as usize].caller)
    }

    fn method(&self, frame: u32) -> &Method {
        &self.methods[self.frames[frame as usize].method as usize]
    }

    fn hidden(&self, frame: u32) -> bool {
        self.method(frame).flags & METHOD_HIDDEN != 0
    }

    fn parts(&self, frame: u32) -> FrameParts {
        let method = self.method(frame);
        FrameParts {
            class: method.class,
            name: method.name,
            file: method.file,
            line: self.frames[frame as usize].line,
            library: method.flags & METHOD_LIBRARY != 0,
        }
    }

    /// Calls `visit` with each visible frame of a backtrace, at most `MAX_STACK_TRACE_DEPTH` of
    /// them, and returns how many there were. It allocates nothing.
    fn for_each_visible(&self, backtrace: &[u64], mut visit: impl FnMut(u32)) -> usize {
        let Some((&first_skip, pcs)) = backtrace.split_first() else {
            return 0;
        };
        let mut count = 0;
        for (i, &pc) in pcs.iter().enumerate() {
            let chain = self
                .chain_at(pc as usize)
                .expect("a backtrace holds only return addresses in the frame table");
            let skip = if i == 0 { first_skip as usize } else { 0 };
            for frame in self.chain(chain).skip(skip) {
                if !self.hidden(frame) {
                    visit(frame);
                    count += 1;
                    if count == MAX_STACK_TRACE_DEPTH {
                        return count;
                    }
                }
            }
        }
        count
    }
}

/// The frames the JVM leaves off the top of a trace: first every `fillInStackTrace` frame,
/// then every constructor frame, of the exception's class or a superclass of it. Hidden frames
/// are passed over. The first other frame ends the run.
struct LeadingFrames {
    /// The exception's class; its superclasses are reached through `super_meta`.
    exc_class: *const ClassMeta,
    in_constructors: bool,
}

impl LeadingFrames {
    fn new(exc_class: *const ClassMeta) -> Self {
        Self {
            exc_class,
            in_constructors: false,
        }
    }

    /// Whether `frame` is still part of the run. Once this returns false, the run is over.
    fn hides(&mut self, frames: &Frames, frame: u32) -> bool {
        let method = frames.method(frame);
        if method.flags & METHOD_HIDDEN != 0 {
            return true;
        }
        let own = self.is_own_class(method.class);
        if !self.in_constructors {
            if own && method.name == b"fillInStackTrace" {
                return true;
            }
            self.in_constructors = true;
        }
        own && method.name == b"<init>"
    }

    /// True if `class` (internal form) is the exception's class or one of its superclasses.
    fn is_own_class(&self, class: &[u8]) -> bool {
        let mut meta = self.exc_class;
        while !meta.is_null() {
            // SAFETY: `meta` is the static record of the exception's class or a superclass.
            unsafe {
                if slice::from_raw_parts((*meta).name_ptr, (*meta).name_len) == class {
                    return true;
                }
                meta = (*meta).super_meta;
            }
        }
        false
    }
}

/// The backtrace of the current stack for an exception of class `exc_class`: the number of
/// frames the leading run hides in the first recorded call, then the return addresses of the
/// calls from that one outwards, enough for `MAX_STACK_TRACE_DEPTH` visible frames. Calls whose
/// frames the leading run hides entirely, runtime frames and frames of functions with no Java
/// method are not recorded. Empty when no frame is visible.
///
/// The leading run is resolved here, so a backtrace means the same thing whichever throwable
/// holds it.
///
/// The backtrace goes straight into a `long[]` from the GC heap, with no Rust heap allocation,
/// because the Rust heap may be exhausted when an exception is thrown. The walk counts the
/// entries and keeps the first [`INLINE_ENTRIES`] on the stack; a longer backtrace takes a second
/// walk to fill the array. Null with `OutOfMemoryError` pending when the array cannot be
/// allocated.
fn capture(exc_class: *const ClassMeta) -> *mut JrtObjectHeader {
    // A table the allocator has no memory to decode yet gives an empty backtrace.
    let decoded = try_decode();
    let mut inline = [0u64; INLINE_ENTRIES];
    let mut len = 0usize;
    walk_backtrace(decoded, exc_class, |entry| {
        if let Some(slot) = inline.get_mut(len) {
            *slot = entry;
        }
        len += 1;
    });
    // Outside `with_frames`: the allocation can collect, and a collection reads the frames.
    let arr = alloc_long_array_zeroed(len);
    if arr.is_null() {
        return arr;
    }
    // SAFETY: `arr` is a fresh `long[]` of `len` elements, and the walk does not allocate.
    let data = unsafe {
        slice::from_raw_parts_mut((arr as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut u64, len)
    };
    if len <= INLINE_ENTRIES {
        data.copy_from_slice(&inline[..len]);
        return arr;
    }
    let mut written = 0usize;
    walk_backtrace(decoded, exc_class, |entry| {
        data[written] = entry;
        written += 1;
    });
    assert_eq!(
        written, len,
        "the second stack walk records as many entries as the first"
    );
    arr
}

/// Backtrace entries [`capture`] keeps on the stack, so most throws walk the stack once. Two
/// entries describe the first recorded call and one each call after it.
const INLINE_ENTRIES: usize = 64;

/// Calls `record` with each entry of the backtrace [`capture`] describes, in order. Records
/// nothing when the frames are not `decoded`.
fn walk_backtrace(decoded: bool, exc_class: *const ClassMeta, mut record: impl FnMut(u64)) {
    if !decoded {
        return;
    }
    with_frames(|frames| {
        let mut leading = LeadingFrames::new(exc_class);
        let mut recorded = false;
        let mut visible = 0;
        for_each_return_address(|pc| {
            let Some(chain) = frames.chain_at(pc) else {
                return true;
            };
            if !recorded {
                let Some(first) = frames.chain(chain).position(|f| !leading.hides(frames, f))
                else {
                    return true;
                };
                record(first as u64);
                record(pc as u64);
                recorded = true;
                visible = frames
                    .chain(chain)
                    .skip(first)
                    .filter(|&f| !frames.hidden(f))
                    .count();
            } else {
                record(pc as u64);
                visible += frames.chain(chain).filter(|&f| !frames.hidden(f)).count();
            }
            visible < MAX_STACK_TRACE_DEPTH
        });
    });
}

/// `Throwable.fillInStackTrace()`: records the current stack in `exc` unless its constructor
/// made the trace unwritable, and drops any trace `setStackTrace` stored.
///
/// Does nothing when no frame table is registered (see [`frame_table_registered`]). Outside a
/// reserve scope the backtrace may fail to allocate; then `exc` keeps its old trace and
/// `OutOfMemoryError` is pending.
///
/// # Safety
/// `exc` must point to a valid `Throwable`.
pub(crate) unsafe fn fill_in_stack_trace(exc: *mut JrtObjectHeader) {
    if !frame_table_registered() {
        return;
    }
    // SAFETY: Caller guarantees `exc` is a `Throwable` with every field at its offset.
    unsafe {
        if *((exc as *const u8).add(THROWABLE_STACK_TRACE_DISABLED_OFFSET) as *const i32) != 0 {
            return;
        }
        let exc_class = (*exc).class_meta;
        let backtrace = with_gc_roots([exc], |_| capture(exc_class));
        if backtrace.is_null() {
            return;
        }
        write_field::<*mut JrtObjectHeader>(exc, THROWABLE_BACKTRACE_OFFSET, backtrace);
        write_field::<*mut JrtObjectHeader>(exc, THROWABLE_STACK_TRACE_OFFSET, ptr::null_mut());
    }
}

/// Gives `exc`, a `NullPointerException` the running code has just raised for a null reference,
/// the message of the call that found it. A call in the library has none.
///
/// # Safety
/// `exc` must point to a valid `Throwable`.
pub(crate) unsafe fn describe_null_pointer(exc: *mut JrtObjectHeader) {
    // SAFETY: Caller guarantees `exc` is a `Throwable`, whose backtrace is null or a `long[]`.
    let backtrace = unsafe {
        let field = (exc as *const u8).add(THROWABLE_BACKTRACE_OFFSET);
        long_array_slice(*field.cast::<*const JrtObjectHeader>())
    };
    let &[skip, pc, ..] = backtrace else {
        return;
    };
    let message = with_frames(|frames| frames.message_at(pc as usize, skip as usize));
    let Some(message) = message else {
        return;
    };
    let (before, after) = match message.action {
        NULL_INVOKE => ("Cannot invoke \"", "\""),
        NULL_READ_FIELD => ("Cannot read field \"", "\""),
        NULL_ASSIGN_FIELD => ("Cannot assign field \"", "\""),
        NULL_FIXED => ("", ""),
        other => panic!("the compiler writes no null action {other}"),
    };
    let (cause, end) = match message.source {
        SOURCE_NONE => ("", ""),
        SOURCE_EXPRESSION => (" because \"", "\" is null"),
        SOURCE_RESULT => (" because the return value of \"", "\" is null"),
        other => panic!("the compiler writes no null source {other}"),
    };
    let pieces = [
        Piece::Text(before),
        Piece::Text(table_text(message.name)),
        Piece::Text(after),
        Piece::Text(cause),
        Piece::Text(table_text(message.text)),
        Piece::Text(end),
    ];
    with_gc_roots([exc], |_| {
        let text = alloc_string_joined(&pieces);
        // SAFETY: `Throwable` stores `detailMessage` at `THROWABLE_DETAIL_MSG_OFFSET`.
        unsafe {
            write_field::<*mut JrtObjectHeader>(exc, THROWABLE_DETAIL_MSG_OFFSET, text);
        }
    });
}

/// A zeroed `long[]` of `len` elements, or null with `OutOfMemoryError` pending.
fn alloc_long_array_zeroed(len: usize) -> *mut JrtObjectHeader {
    let meta = runtime_class_meta(|m| m.long_array);
    let len = i32::try_from(len).expect("a backtrace has fewer than 2^31 entries");
    // SAFETY: `meta` is the program's `long[]` record, which the compiler always emits.
    unsafe { jrt_alloc_array(meta, len) }
}

/// The elements of `arr`, read in place. The collector does not move the array, and it stays
/// alive while the exception holding it is rooted.
///
/// # Safety
/// `arr` must be null or a valid `long[]`, which outlives the slice.
unsafe fn long_array_slice<'a>(arr: *const JrtObjectHeader) -> &'a [u64] {
    if arr.is_null() {
        return &[];
    }
    // SAFETY: Caller guarantees `arr` is a valid `long[]`.
    unsafe {
        let len = (*(arr as *const JrtArrayHeader)).length as usize;
        let data = (arr as *const u8).add(ARRAY_PAYLOAD_OFFSET) as *const u64;
        slice::from_raw_parts(data, len)
    }
}

/// `Throwables.frames(Throwable)`: the visible frames of `exc`'s backtrace, as frame handles
/// for `frameClass` and its siblings.
///
/// # Safety
/// `exc` must point to a valid `Throwable`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_trace_frames(exc: *mut JrtObjectHeader) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_trace_frames);
    // SAFETY: Caller guarantees `exc` is a `Throwable` with `backtrace` at its offset, and the
    // array stays reachable from it.
    let backtrace = || unsafe {
        long_array_slice(
            *((exc as *const u8).add(THROWABLE_BACKTRACE_OFFSET) as *const *const JrtObjectHeader),
        )
    };
    if backtrace().is_empty() {
        return alloc_long_array_zeroed(0);
    }
    // Two passes over the backtrace, so the result is sized without a buffer on the Rust heap.
    let count = with_frames(|f| f.for_each_visible(backtrace(), |_| {}));
    let handles = with_gc_roots([exc], |_| alloc_long_array_zeroed(count));
    if handles.is_null() {
        return handles;
    }
    with_frames(|f| {
        // SAFETY: `handles` is a fresh `long[]` of `count` elements.
        let out = unsafe {
            slice::from_raw_parts_mut(
                (handles as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut u64,
                count,
            )
        };
        let mut at = 0;
        f.for_each_visible(backtrace(), |frame| {
            out[at] = u64::from(frame);
            at += 1;
        });
    });
    handles
}

/// `Throwables.shareTrace(Throwable, Throwable)`: gives `to` the trace of `from`, captured or
/// assigned.
///
/// # Safety
/// `from` and `to` must point to valid `Throwable`s.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_trace_share(
    from: *mut JrtObjectHeader,
    to: *mut JrtObjectHeader,
) {
    // SAFETY: Caller guarantees both are `Throwable`s with every field at its offset. Both
    // arrays are shared, which is safe because no code writes to either after it is stored.
    unsafe {
        for offset in [THROWABLE_BACKTRACE_OFFSET, THROWABLE_STACK_TRACE_OFFSET] {
            let trace = *((from as *const u8).add(offset) as *const *mut JrtObjectHeader);
            write_field(to, offset, trace);
        }
    }
}

fn frame_index(handle: i64) -> u32 {
    u32::try_from(handle).expect("frame handles are frame indices")
}

/// A name from the frame table, which is UTF-8.
fn table_text(bytes: &'static [u8]) -> &'static str {
    std::str::from_utf8(bytes).expect("frame table names are UTF-8")
}

/// `Throwables.frameClass(long)`: the binary name of the frame's class.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_class(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_trace_frame_class);
    let class = with_frames(|f| f.method(frame_index(frame)).class);
    alloc_string_joined(&[Piece::ClassName(table_text(class))])
}

/// `Throwables.frameMethod(long)`: the frame's method name.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_method(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_trace_frame_method);
    let name = with_frames(|f| f.method(frame_index(frame)).name);
    alloc_string_joined(&[Piece::Text(table_text(name))])
}

/// `Throwables.frameFile(long)`: the frame's source file, or null.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_file(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_trace_frame_file);
    match with_frames(|f| f.method(frame_index(frame)).file) {
        Some(file) => alloc_string_joined(&[Piece::Text(table_text(file))]),
        None => ptr::null_mut(),
    }
}

/// `Throwables.frameLine(long)`: the frame's source line, or -1.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_line(frame: i64) -> i32 {
    with_frames(|f| {
        f.frames[frame_index(frame) as usize]
            .line
            .map_or(-1, |line| {
                i32::try_from(line).expect("class file lines are 16-bit")
            })
    })
}

/// `Throwables.frameIsLibrary(long)`: whether the frame's class belongs to the standard library.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_is_library(frame: i64) -> i32 {
    with_frames(|f| i32::from(f.method(frame_index(frame)).flags & METHOD_LIBRARY != 0))
}

/// The first visible frame after the innermost run of `Logger` and `System.Logger` frames.
/// Returns -1 when no logging call is active or no caller remains.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_log_source_frame() -> i64 {
    if !try_decode() {
        return -1;
    }
    with_frames(|frames| {
        let mut found_logger = false;
        let mut source = -1;
        for_each_return_address(|pc| {
            let Some(chain) = frames.chain_at(pc) else {
                return true;
            };
            for frame in frames.chain(chain) {
                if frames.hidden(frame) {
                    continue;
                }
                let method = frames.method(frame);
                let logger = method.class == b"java/util/logging/Logger";
                if !found_logger {
                    found_logger = logger;
                } else if !logger && method.flags & METHOD_LOGGER == 0 {
                    source = i64::from(frame);
                    return false;
                }
            }
            true
        });
        source
    })
}

/// `Throwables.frameText(long)`: the frame as `StackTraceElement.toString` prints it.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_frame_text(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_trace_frame_text);
    let parts = with_frames(|f| f.parts(frame_index(frame)));
    let line = integer_text(i64::from(parts.line.unwrap_or(0)));
    let (pieces, count) = parts.pieces(line.as_str());
    alloc_string_joined(&pieces[..count])
}

/// What a frame's text is made of.
struct FrameParts {
    class: &'static [u8],
    name: &'static [u8],
    file: Option<&'static [u8]>,
    line: Option<u32>,
    library: bool,
}

impl FrameParts {
    /// The pieces of the frame as `StackTraceElement.toString` prints it, and how many there
    /// are. `line` is the line number's text. A library class is in `java.base`; a program
    /// class's loader is the built-in application loader, which is not shown.
    fn pieces<'a>(&self, line: &'a str) -> ([Piece<'a>; 9], usize) {
        let mut pieces = [Piece::Text(""); 9];
        let mut count = 0;
        let mut push = |piece| {
            pieces[count] = piece;
            count += 1;
        };
        if self.library {
            push(Piece::Text("java.base/"));
        }
        push(Piece::ClassName(table_text(self.class)));
        push(Piece::Text("."));
        push(Piece::Text(table_text(self.name)));
        push(Piece::Text("("));
        match self.file {
            None => push(Piece::Text("Unknown Source")),
            Some(file) => {
                push(Piece::Text(table_text(file)));
                if self.line.is_some() {
                    push(Piece::Text(":"));
                    push(Piece::Text(line));
                }
            }
        }
        push(Piece::Text(")"));
        (pieces, count)
    }
}

/// The frame a waiting stack is reported at, as a stack trace prints it: the program's
/// innermost frame, or the innermost library frame on a stack with none of the program's.
/// `walk` passes the stack's return addresses, innermost first, until its visitor returns
/// false. `None` when the program has no decoded frame table or no frame is visible.
pub(crate) fn waiting_frame(walk: impl FnOnce(&mut dyn FnMut(usize) -> bool)) -> Option<String> {
    if !frame_table_registered() || !try_decode() {
        return None;
    }
    with_frames(|frames| {
        let (mut program, mut library) = (None, None);
        walk(&mut |pc| {
            let Some(chain) = frames.chain_at(pc) else {
                return true;
            };
            for frame in frames.chain(chain).filter(|&f| !frames.hidden(f)) {
                if frames.method(frame).flags & METHOD_LIBRARY == 0 {
                    program = Some(frame);
                    return false;
                }
                library.get_or_insert(frame);
            }
            true
        });
        let parts = frames.parts(program.or(library)?);
        let line = integer_text(i64::from(parts.line.unwrap_or(0)));
        let (pieces, count) = parts.pieces(line.as_str());
        let mut text = String::new();
        for piece in &pieces[..count] {
            match *piece {
                Piece::Text(part) => text.push_str(part),
                Piece::ClassName(class) => text.push_str(&class.replace('/', ".")),
                Piece::Units(_) => unreachable!("a frame's text holds no string units"),
            }
        }
        Some(text)
    })
}

/// Aborts when the innermost Java frame of the compiled code that called the runtime is a
/// library method's. A signal stops a task only at a poll in program code, so the hooks never
/// see a library object halfway through a change. Unit tests run without a frame table.
pub(crate) fn assert_polled_in_program_code() {
    if !frame_table_registered() || !try_decode() {
        return;
    }
    with_frames(|frames| {
        let mut innermost = None;
        for_each_return_address(|pc| {
            innermost = frames.chain_at(pc);
            innermost.is_none()
        });
        let frame = innermost.expect("a compiled poll calls with a frame");
        let method = frames.method(frame);
        assert!(
            method.flags & METHOD_LIBRARY == 0,
            "a signal stops a task in library code, in {}.{}",
            String::from_utf8_lossy(method.class),
            String::from_utf8_lossy(method.name)
        );
    });
}

/// `Throwables.sameFrame(long, long)`: whether two frames would make equal
/// `StackTraceElement`s: the same class, method, file, line and library flag.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_trace_same_frame(a: i64, b: i64) -> i32 {
    with_frames(|f| {
        let (a, b) = (frame_index(a), frame_index(b));
        let (ma, mb) = (f.method(a), f.method(b));
        i32::from(
            f.frames[a as usize].line == f.frames[b as usize].line
                && ma.class == mb.class
                && ma.name == mb.name
                && ma.file == mb.file
                && ma.flags & METHOD_LIBRARY == mb.flags & METHOD_LIBRARY,
        )
    })
}

/// `Throwable.fillInStackTrace()`.
///
/// # Safety
/// `this` must point to a valid `Throwable`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_throwable_fill_in_stack_trace(
    this: *mut JrtObjectHeader,
) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_throwable_fill_in_stack_trace);
    // SAFETY: Caller guarantees `this` is a valid `Throwable`.
    unsafe { fill_in_stack_trace(this) };
    this
}

/// `Throwables.assignedTrace(Throwable)`: the `StackTraceElement[]` `setStackTrace` stored, or
/// null.
///
/// # Safety
/// `exc` must point to a valid `Throwable`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_trace_assigned(
    exc: *mut JrtObjectHeader,
) -> *mut JrtObjectHeader {
    // SAFETY: Caller guarantees `exc` is a `Throwable` with `stackTrace` at its offset.
    unsafe {
        *((exc as *const u8).add(THROWABLE_STACK_TRACE_OFFSET) as *const *mut JrtObjectHeader)
    }
}

/// `Throwables.assignTrace(Throwable, StackTraceElement[])`.
///
/// # Safety
/// `exc` must point to a valid `Throwable`, and `trace` must be null or a `StackTraceElement[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_trace_assign(
    exc: *mut JrtObjectHeader,
    trace: *mut JrtObjectHeader,
) {
    // SAFETY: Caller guarantees `exc` is a `Throwable` with `stackTrace` at its offset.
    unsafe {
        write_field::<*mut JrtObjectHeader>(exc, THROWABLE_STACK_TRACE_OFFSET, trace);
    }
}

/// `Throwables.writable(Throwable)`: false when the constructor made the trace unwritable.
///
/// # Safety
/// `exc` must point to a valid `Throwable`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_trace_writable(exc: *mut JrtObjectHeader) -> i32 {
    // SAFETY: Caller guarantees `exc` is a `Throwable` with the flag at its offset.
    unsafe {
        i32::from(
            *((exc as *const u8).add(THROWABLE_STACK_TRACE_DISABLED_OFFSET) as *const i32) == 0,
        )
    }
}

// `StackWalker`'s natives: a cursor into the live stack, read a few frames at a time, and the
// tables that only a program asking for them registers. They stand after the code every program
// links, so that its line numbers, and with them its bytes, stay what they were.
use crate::gc::{current_frame_pointer, trace_end, walk_frames, walk_frames_above, with_gc};
use std::cell::Cell;

/// Visits the return address of each call on the running stack with the frame pointer of the
/// function it returns into, innermost first, until `visit` returns false. With `from`, one of
/// those pointers, it starts at that function's caller.
#[inline(never)]
fn for_each_frame(from: Option<usize>, visit: impl FnMut(usize, usize) -> bool) {
    // Read in this function: without optimization a closure or shim would return its own frame's.
    let entry_fp = current_frame_pointer();
    let top = with_gc(|state| trace_end(state.stack_top_fp, state.trace_top_fp));
    match from {
        Some(fp) => walk_frames_above(top, fp, visit),
        None => walk_frames(top, entry_fp, visit),
    };
}

/// The elements of a walk's cursor, ahead of the frame handles in the same `long[]`: the frame
/// pointer and return address of the compiled function the walk stands in, and how many frames
/// of that address's chain are behind it.
const CURSOR_LEN: usize = 3;

/// The elements ahead of the frame handles: the cursor, then the top of the stack it points
/// into.
const HEADER_LEN: usize = CURSOR_LEN + 1;

/// The top of the running native stack, which no other live stack shares.
fn this_stack() -> u64 {
    with_gc(|state| state.stack_top_fp) as u64
}

/// A cursor's frame pointer means nothing on another stack. Java checks the walking thread, and
/// only library code could give one `Thread` to two stacks.
fn assert_walks_stack(recorded: u64) {
    assert!(
        recorded == this_stack(),
        "a walk is read on the stack that opened it"
    );
}

/// The Java frames between a native that starts at the top of the stack and the first frame it
/// reports: for `open`, `StackWalker.run` and the public method that called it; for
/// `callerFrame`, `getCallerClass` and the method that called it. Inlining keeps both.
const FRAMES_BEFORE_START: usize = 2;

/// Calls `visit` with each visible frame outwards from `cursor`, or from the first frame past
/// `FRAMES_BEFORE_START` when `cursor` is `None`, until it returns false. The second argument is
/// the cursor that starts at that frame.
fn visit_frames(cursor: Option<[u64; CURSOR_LEN]>, mut visit: impl FnMut(u32, [u64; 3]) -> bool) {
    with_frames(|frames| {
        let mut before = if cursor.is_some() {
            0
        } else {
            FRAMES_BEFORE_START
        };
        let mut at = |fp: usize, pc: usize, chain: u32, skip: usize| {
            for (i, frame) in frames.chain(chain).enumerate().skip(skip) {
                if frames.hidden(frame) {
                    continue;
                }
                if before > 0 {
                    before -= 1;
                    continue;
                }
                if !visit(frame, [fp as u64, pc as u64, i as u64]) {
                    return false;
                }
            }
            true
        };
        if let Some([fp, pc, skip]) = cursor {
            let chain = frames
                .chain_at(pc as usize)
                .expect("a cursor holds a return address in the frame table");
            if !at(fp as usize, pc as usize, chain, skip as usize) {
                return;
            }
        }
        for_each_frame(cursor.map(|c| c[0] as usize), |fp, pc| {
            frames.chain_at(pc).is_none_or(|chain| at(fp, pc, chain, 0))
        });
    });
}

/// The elements of the `long[]` `buffer`.
///
/// # Safety
/// `buffer` must be a valid `long[]` that outlives the slice and has no other reference to it.
unsafe fn long_array_mut<'a>(buffer: *mut JrtObjectHeader) -> &'a mut [u64] {
    // SAFETY: Caller guarantees `buffer` is a valid `long[]` with no other reference.
    unsafe {
        let len = (*(buffer as *const JrtArrayHeader)).length as usize;
        let data = (buffer as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut u64;
        slice::from_raw_parts_mut(data, len)
    }
}

/// `StackWalker.open(long[])`: sets the cursor at the head of `buffer` to the frame that called
/// the walk. Returns false when the allocator refuses the memory to decode the frame table.
///
/// # Safety
/// `buffer` must be a `long[]` of at least `HEADER_LEN` elements.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_walk_open(buffer: *mut JrtObjectHeader) -> i32 {
    if !try_decode() {
        return 0;
    }
    // SAFETY: Caller guarantees `buffer` is a `long[]`, which only this walk holds.
    let buffer = unsafe { long_array_mut(buffer) };
    buffer[CURSOR_LEN] = this_stack();
    visit_frames(None, |_, cursor| {
        buffer[..CURSOR_LEN].copy_from_slice(&cursor);
        false
    });
    1
}

/// `StackWalker.next(long[])`: writes the next frame handles after the cursor, as many as fit,
/// moves the cursor past them and returns their number. 0 at the end of the stack.
///
/// # Safety
/// `buffer` must be a `long[]` that `jrt_stack_walk_open` filled, with the frame that opened it
/// still active.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_stack_walk_next(buffer: *mut JrtObjectHeader) -> i32 {
    // SAFETY: Caller guarantees `buffer` is a `long[]`, which only this walk holds.
    let buffer = unsafe { long_array_mut(buffer) };
    let (header, handles) = buffer.split_at_mut(HEADER_LEN);
    let (cursor, stack) = header.split_at_mut(CURSOR_LEN);
    if cursor[0] == 0 {
        return 0;
    }
    assert_walks_stack(stack[0]);
    let start = [cursor[0], cursor[1], cursor[2]];
    let mut count = 0;
    let mut rest = None;
    visit_frames(Some(start), |frame, here| {
        if count == handles.len() {
            rest = Some(here);
            return false;
        }
        handles[count] = u64::from(frame);
        count += 1;
        true
    });
    cursor.copy_from_slice(&rest.unwrap_or([0; CURSOR_LEN]));
    i32::try_from(count).expect("a batch is a few frames")
}

/// `StackWalker.callerFrame()`: the frame that called the method that called `getCallerClass`,
/// -1 when the stack has none, or -2 when the allocator refuses the memory to decode the frame
/// table.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_walk_caller() -> i64 {
    if !try_decode() {
        return -2;
    }
    let mut caller = -1;
    visit_frames(None, |frame, _| {
        caller = i64::from(frame);
        false
    });
    caller
}

thread_local! {
    /// The class record of each method of the frame table, in a program that reports them.
    static METHOD_CLASSES: Cell<*const *const ClassMeta> = const { Cell::new(ptr::null()) };
    /// The descriptor of each method of the frame table, in a program that reports them: an
    /// offset for each method and one past the last, then the bytes the offsets are into.
    static METHOD_DESCRIPTORS: Cell<*const u32> = const { Cell::new(ptr::null()) };
}

/// Registers the class records `frameClassObject` reads.
///
/// # Safety
/// `classes` must hold one class record pointer for each method of the frame table, for the rest
/// of the run.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_init_frame_classes(classes: *const *const ClassMeta) {
    METHOD_CLASSES.set(classes);
}

/// Registers the descriptors `frameDescriptor` reads.
///
/// # Safety
/// `descriptors` must be laid out as `METHOD_DESCRIPTORS` describes, for the rest of the run.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_init_frame_descriptors(descriptors: *const u32) {
    METHOD_DESCRIPTORS.set(descriptors);
}

/// The index of the method of frame `handle`.
fn method_of(handle: i64) -> usize {
    with_frames(|f| f.frames[frame_index(handle) as usize].method as usize)
}

/// `StackWalker.frameClassObject(long)`: the `Class` of the frame's class.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_walk_class(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_walk_class);
    let classes = METHOD_CLASSES.get();
    assert!(
        !classes.is_null(),
        "a program that asks registers the classes"
    );
    // SAFETY: `jrt_init_frame_classes`'s caller guarantees one record per method.
    let meta = unsafe { *classes.add(method_of(frame)) };
    // SAFETY: `meta` is one of the program's static class records.
    unsafe { crate::jrt_class_for_meta(meta) }
}

/// `StackWalker.frameDescriptor(long)`: the method descriptor of the frame's method.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_stack_walk_descriptor(frame: i64) -> *mut JrtObjectHeader {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_stack_walk_descriptor);
    let offsets = METHOD_DESCRIPTORS.get();
    assert!(
        !offsets.is_null(),
        "a program that asks registers the descriptors"
    );
    let method = method_of(frame);
    let count = with_frames(|f| f.methods.len());
    // SAFETY: `jrt_init_frame_descriptors`'s caller guarantees `count + 1` offsets, then bytes.
    let bytes = unsafe {
        let start = *offsets.add(method) as usize;
        let end = *offsets.add(method + 1) as usize;
        let data = offsets.add(count + 1) as *const u8;
        slice::from_raw_parts(data.add(start), end - start)
    };
    alloc_string_joined(&[Piece::Text(table_text(bytes))])
}

/// Installs a decoded table of two frames for tests: `pkg.Cls.run(Cls.java:7)`, called from
/// the library method `java.util.Lib.call`, which has no file. Its one call site is the
/// return address 0x1000.
#[cfg(test)]
pub(crate) fn install_test_frames() {
    let frames = Frames {
        sites: vec![(0x1000, 0)],
        frames: vec![
            Frame {
                method: 0,
                line: Some(7),
                caller: Some(1),
            },
            Frame {
                method: 1,
                line: None,
                caller: None,
            },
        ],
        methods: vec![
            Method {
                class: b"pkg/Cls",
                name: b"run",
                file: Some(b"Cls.java"),
                flags: 0,
            },
            Method {
                class: b"java/util/Lib",
                name: b"call",
                file: None,
                flags: METHOD_LIBRARY,
            },
        ],
        messages: Vec::new(),
        reports: Vec::new(),
    };
    FRAMES.with(|state| *state.borrow_mut() = Some(FrameTableState::Decoded(frames)));
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::frame_format::{write, write_optional};

    #[test]
    #[should_panic(expected = "a walk is read on the stack that opened it")]
    fn a_walk_is_not_read_on_another_stack() {
        assert_walks_stack(this_stack().wrapping_add(1));
    }

    #[test]
    fn heapsort_orders_function_records() {
        let mut v: Vec<(usize, usize, usize)> = [9, 3, 7, 1, 8, 2, 2, 0, 5]
            .iter()
            .map(|&a| (a, a, a))
            .collect();
        heapsort_by_address(&mut v);
        assert!(v.windows(2).all(|w| w[0].0 <= w[1].0));
        assert_eq!(v.len(), 9);
    }

    #[test]
    fn decode_resolves_sites_and_chains() {
        let mut s = Vec::new();
        write(&mut s, 3);
        for text in ["A", "run", "A.java"] {
            write(&mut s, text.len() as u32);
            s.extend_from_slice(text.as_bytes());
        }
        write(&mut s, 1);
        write(&mut s, 0);
        write(&mut s, 1);
        write_optional(&mut s, Some(2));
        write(&mut s, METHOD_LIBRARY);
        write(&mut s, 2);
        write(&mut s, 0);
        write_optional(&mut s, Some(7));
        write_optional(&mut s, None);
        write(&mut s, 0);
        write_optional(&mut s, None);
        write_optional(&mut s, Some(0));
        // One message, which frame 1 reports.
        for n in [1, NULL_FIXED, 0, SOURCE_NONE, 1, 1, 0] {
            write(&mut s, n);
        }
        write(&mut s, 2);
        write(&mut s, 2);
        write(&mut s, 4);
        write(&mut s, 0);
        write(&mut s, 200);
        write(&mut s, 1);
        write(&mut s, 0);
        static STREAM: std::sync::OnceLock<Vec<u8>> = std::sync::OnceLock::new();
        let stream: &'static [u8] = STREAM.get_or_init(|| s);
        let funcs = [
            ptr::without_provenance(0x2000),
            ptr::without_provenance(0x1000),
        ];

        let frames = decode(stream, &funcs).expect("a test allocation succeeds");

        assert_eq!(frames.sites, vec![(0x2004, 0), (0x20cc, 1)]);
        assert_eq!(frames.chain(1).collect::<Vec<_>>(), vec![1, 0]);
        let m = frames.method(1);
        assert_eq!(
            (m.class, m.name, m.file),
            (&b"A"[..], &b"run"[..], Some(&b"A.java"[..]))
        );
        assert_eq!(frames.frames[0].line, Some(7));
        assert_eq!(frames.frames[1].line, None);
        let reported = frames.message_at(0x20cc, 0).map(|m| m.name);
        assert_eq!(reported, Some(&b"A"[..]));
        assert!(frames.message_at(0x2004, 0).is_none());
    }
}
