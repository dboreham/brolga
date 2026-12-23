//! Can a collector find every root on Windows x64 when generated frames and Rust frames mix?
//!
//! Generated frames keep `push rbp; mov rbp, rsp`, so `[rbp]` and `[rbp + 8]` are the caller's
//! frame pointer and the return address. Rust frames do not: their `rbp` points into the frame.
//! The walk here follows the chain through generated frames and asks Windows to unwind each
//! Rust frame from its own unwind tables, which every Rust function carries on this target.
//! Generated code needs no unwind tables for it.

use std::{
    arch::asm,
    hint::black_box,
    mem,
    process::ExitCode,
    ptr, slice,
    sync::{
        Mutex,
        atomic::{AtomicU64, Ordering},
    },
};

use windows_sys::Win32::System::Diagnostics::Debug::{
    CONTEXT, RtlCaptureContext, RtlLookupFunctionEntry, RtlVirtualUnwind, UNW_FLAG_NHANDLER,
};

#[repr(C)]
struct Safepoint {
    func_addr: u64,
    code_offset: u32,
    frame_span: u32,
    offsets_start: u32,
    offsets_len: u32,
}

#[repr(C)]
struct JavaFunc {
    addr: u64,
    size: u64,
}

unsafe extern "C" {
    static SAFEPOINTS: [Safepoint; 0];
    static SAFEPOINTS_LEN: u64;
    static SAFEPOINT_OFFSETS: [u32; 0];
    static JAVA_FUNCS: [JavaFunc; 0];
    static JAVA_FUNCS_LEN: u64;

    fn java_outer(a: u64, b: u64) -> u64;
    fn java_inner(a: u64, b: u64) -> u64;
    fn java_deep(n: u64, a: u64) -> u64;
}

fn safepoints() -> &'static [Safepoint] {
    // SAFETY: The generator writes `SAFEPOINTS_LEN` entries at `SAFEPOINTS`.
    unsafe { slice::from_raw_parts(SAFEPOINTS.as_ptr(), SAFEPOINTS_LEN as usize) }
}

fn java_funcs() -> &'static [JavaFunc] {
    // SAFETY: The generator writes `JAVA_FUNCS_LEN` entries at `JAVA_FUNCS`.
    unsafe { slice::from_raw_parts(JAVA_FUNCS.as_ptr(), JAVA_FUNCS_LEN as usize) }
}

fn is_java(pc: u64) -> bool {
    java_funcs()
        .iter()
        .any(|f| pc >= f.addr && pc < f.addr + f.size)
}

/// The stack pointer inside `main`, where every walk ends.
static TOP_SP: AtomicU64 = AtomicU64::new(0);

/// What each collection found.
static FOUND: Mutex<Vec<Collection>> = Mutex::new(Vec::new());

#[derive(Debug, Default, Clone, PartialEq)]
struct Walk {
    /// The references in each generated frame, innermost frame first, sorted within a frame.
    roots: Vec<Vec<u64>>,
    rust_frames: usize,
    /// Rust frames with no unwind entry, which Windows defines as leaf functions.
    leaf_frames: usize,
    reached_top: bool,
}

#[derive(Debug)]
struct Collection {
    /// From three registers read in the collecting function.
    cheap: Walk,
    /// From a full `RtlCaptureContext`.
    full: Walk,
    /// The Linux walk: follow `[fp]` and `[fp + 8]` from the collecting function's `rbp`.
    chain_only: Walk,
    /// How long the walk from three registers took.
    cheap_time: std::time::Duration,
}

/// The three registers the walk starts from, read where this is inlined.
#[derive(Clone, Copy)]
struct Anchor {
    pc: u64,
    sp: u64,
    bp: u64,
}

#[inline(always)]
fn anchor() -> Anchor {
    let (pc, sp, bp): (u64, u64, u64);
    // SAFETY: Reads three registers and touches no memory.
    unsafe {
        asm!(
            "lea {pc}, [rip]",
            "mov {sp}, rsp",
            "mov {bp}, rbp",
            pc = out(reg) pc,
            sp = out(reg) sp,
            bp = out(reg) bp,
            options(nomem, nostack, preserves_flags),
        );
    }
    Anchor { pc, sp, bp }
}

/// The references a generated frame holds at the return address `pc`, with `fp` its `rbp`.
fn frame_roots(pc: u64, fp: u64) -> Vec<u64> {
    let Some(entry) = safepoints()
        .iter()
        .find(|s| s.func_addr + u64::from(s.code_offset) == pc)
    else {
        return Vec::new();
    };
    let sp = fp - u64::from(entry.frame_span);
    let start = entry.offsets_start as usize;
    // SAFETY: The generator writes the pool that the entries index.
    let offsets = unsafe {
        slice::from_raw_parts(
            SAFEPOINT_OFFSETS.as_ptr().add(start),
            entry.offsets_len as usize,
        )
    };
    let mut roots: Vec<u64> = offsets
        .iter()
        // SAFETY: A stack map names live slots of the frame it belongs to.
        .map(|&off| unsafe { *((sp + u64::from(off)) as *const u64) })
        .collect();
    roots.sort_unstable();
    roots
}

/// Walks from `context` to `main`. Only `Rip`, `Rsp` and `Rbp` need to be right on entry: a
/// Rust frame's unwind codes read every other saved register from the stack.
fn walk(mut context: CONTEXT) -> Walk {
    let top_sp = TOP_SP.load(Ordering::Relaxed);
    let mut found = Walk::default();
    for _ in 0..100_000 {
        if context.Rsp >= top_sp {
            found.reached_top = true;
            break;
        }
        let pc = context.Rip;
        if pc == 0 {
            break;
        }
        if is_java(pc) {
            let fp = context.Rbp;
            found.roots.push(frame_roots(pc, fp));
            // SAFETY: A generated frame keeps the caller's frame pointer at `[rbp]` and its
            // return address at `[rbp + 8]`.
            unsafe {
                context.Rip = *((fp + 8) as *const u64);
                context.Rbp = *(fp as *const u64);
            }
            context.Rsp = fp + 16;
            continue;
        }
        found.rust_frames += 1;
        let mut image_base = 0u64;
        // SAFETY: Looks `pc` up in the loaded images' function tables.
        let entry = unsafe { RtlLookupFunctionEntry(pc, &mut image_base, ptr::null_mut()) };
        if entry.is_null() {
            found.leaf_frames += 1;
            // SAFETY: A function with no entry never moves `rsp`, so `[rsp]` is its return address.
            context.Rip = unsafe { *(context.Rsp as *const u64) };
            context.Rsp += 8;
            continue;
        }
        let mut handler_data = ptr::null_mut();
        let mut establisher = 0u64;
        // SAFETY: `entry` describes the function that holds `pc`, and `context` is this walk's own.
        unsafe {
            RtlVirtualUnwind(
                UNW_FLAG_NHANDLER,
                image_base,
                pc,
                entry,
                &mut context,
                &mut handler_data,
                &mut establisher,
                ptr::null_mut(),
            );
        }
    }
    found
}

fn context_of(anchor: Anchor) -> CONTEXT {
    // SAFETY: `CONTEXT` is plain data, and zero is a valid value for each field.
    let mut context: CONTEXT = unsafe { mem::zeroed() };
    context.Rip = anchor.pc;
    context.Rsp = anchor.sp;
    context.Rbp = anchor.bp;
    context
}

/// The Linux walk, with its guards, for comparison.
fn walk_chain_only(entry_fp: u64) -> Walk {
    let top_sp = TOP_SP.load(Ordering::Relaxed);
    let mut found = Walk::default();
    let mut fp = entry_fp;
    while fp != 0 && fp < top_sp {
        // SAFETY: `fp` lies inside this thread's stack, below `main`'s frame.
        let (caller_fp, pc) = unsafe { (*(fp as *const u64), *((fp + 8) as *const u64)) };
        if caller_fp <= fp || caller_fp > top_sp + 4096 {
            break;
        }
        if is_java(pc) {
            found.roots.push(frame_roots(pc, caller_fp));
        } else {
            found.rust_frames += 1;
        }
        fp = caller_fp;
    }
    found.reached_top = fp >= top_sp;
    found
}

/// Stands in for a collection: walks the stack three ways and records what each found.
#[inline(never)]
fn collect() {
    let cheap = anchor();
    // SAFETY: `CONTEXT` is plain data, and `RtlCaptureContext` fills it.
    let mut full: CONTEXT = unsafe { mem::zeroed() };
    // SAFETY: `full` is a writable `CONTEXT`.
    unsafe { RtlCaptureContext(&mut full) };
    let start = std::time::Instant::now();
    let cheap_walk = walk(context_of(cheap));
    let cheap_time = start.elapsed();
    let collection = Collection {
        cheap: cheap_walk,
        cheap_time,
        full: walk(full),
        chain_only: walk_chain_only(cheap.bp),
    };
    FOUND.lock().expect("no panic holds the lock").push(collection);
}

/// A Rust frame large enough to need a stack probe.
#[inline(never)]
fn probed_frame(seed: u64) -> u64 {
    let mut buffer = [seed; 2048];
    black_box(&mut buffer);
    collect();
    buffer[7]
}

/// A Rust frame that saves several registers and holds more than 128 bytes of locals.
#[inline(never)]
fn wide_frame(a: u64, b: u64, c: u64) -> u64 {
    let mut buffer = [a; 24];
    black_box(&mut buffer);
    let r = probed_frame(b);
    black_box(&mut buffer);
    buffer[3].wrapping_add(b).wrapping_mul(c).wrapping_add(r)
}

#[unsafe(no_mangle)]
extern "C" fn rt_leaf() -> u64 {
    wide_frame(black_box(1), black_box(2), black_box(3))
}

const M3: u64 = 0x3333_0000_0000_0003;
const M4: u64 = 0x4444_0000_0000_0004;

#[unsafe(no_mangle)]
extern "C" fn rt_middle(a: u64) -> u64 {
    let mut buffer = [a; 40];
    black_box(&mut buffer);
    // SAFETY: `java_inner` is a generated function of this signature.
    let r = unsafe { java_inner(M3, M4) };
    black_box(&mut buffer);
    r ^ buffer[5]
}

#[unsafe(no_mangle)]
extern "C" fn rt_bounce(n: u64, a: u64) -> u64 {
    // Alternate between a small and a large Rust frame.
    if n % 2 == 0 {
        // SAFETY: `java_deep` is a generated function of this signature.
        return unsafe { java_deep(n, a + 1) };
    }
    let mut buffer = [a; 64];
    black_box(&mut buffer);
    // SAFETY: `java_deep` is a generated function of this signature.
    let r = unsafe { java_deep(n, a + 1) };
    black_box(&mut buffer);
    r ^ buffer[9] ^ a
}

fn check(name: &str, expected: &[Vec<u64>]) -> bool {
    let collection = FOUND
        .lock()
        .expect("no panic holds the lock")
        .pop()
        .expect("the scenario collected once");
    let mut pass = true;
    for (how, found) in [("three registers", &collection.cheap), ("full context", &collection.full)]
    {
        let ok = found.reached_top && found.roots == expected;
        pass &= ok;
        println!(
            "{name}: {how}: {} ({} generated frames, {} Rust frames of which {} leaf, reached main: {})",
            if ok { "PASS" } else { "FAIL" },
            found.roots.len(),
            found.rust_frames,
            found.leaf_frames,
            found.reached_top,
        );
        if !ok && expected.len() <= 4 {
            println!("  expected {expected:x?}\n  found    {:x?}", found.roots);
        }
    }
    println!(
        "{name}: walk took {:?} for {} frames",
        collection.cheap_time,
        collection.cheap.roots.len() + collection.cheap.rust_frames
    );
    let chain = &collection.chain_only;
    println!(
        "{name}: frame-pointer chain alone: found {} of {} generated frames, reached main: {}",
        chain.roots.iter().zip(expected).filter(|(a, b)| a == b).count(),
        expected.len(),
        chain.reached_top,
    );
    pass
}

fn main() -> ExitCode {
    let top = anchor();
    TOP_SP.store(top.sp, Ordering::Relaxed);
    println!(
        "{} generated functions, {} safepoints",
        java_funcs().len(),
        safepoints().len()
    );
    for f in java_funcs() {
        let mut image_base = 0u64;
        // SAFETY: Looks an address up in the loaded images' function tables.
        let entry = unsafe { RtlLookupFunctionEntry(f.addr + 1, &mut image_base, ptr::null_mut()) };
        println!(
            "  generated function at {:#x}, {} bytes, has an unwind entry: {}",
            f.addr,
            f.size,
            !entry.is_null()
        );
    }

    let (m1, m2) = (0x1111_0000_0000_0001u64, 0x2222_0000_0000_0002u64);
    let mut pass = true;

    // Generated, Rust, generated, three Rust frames.
    // SAFETY: `java_outer` is a generated function of this signature.
    let r = unsafe { java_outer(black_box(m1), black_box(m2)) };
    black_box(r);
    pass &= check("sandwich", &[vec![M3, M4], vec![m1, m2]]);

    // 401 generated frames alternating with Rust frames of two sizes.
    let depth = 400u64;
    let base = 0x5555_0000_0000_0000u64;
    // SAFETY: `java_deep` is a generated function of this signature.
    let r = unsafe { java_deep(black_box(depth), black_box(base)) };
    black_box(r);
    let expected: Vec<Vec<u64>> = (0..=depth).rev().map(|i| vec![base + i]).collect();
    pass &= check("deep", &expected);

    println!("{}", if pass { "RESULT: PASS" } else { "RESULT: FAIL" });
    if pass { ExitCode::SUCCESS } else { ExitCode::FAILURE }
}
