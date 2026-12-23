//! Stepping out of a stack frame of compiled Rust or C, which POSIX has no call for.
//!
//! On Windows x64 a Rust frame's `rbp` does not point at the caller's saved `rbp`, so no chain
//! of frame pointers leads through one. Every such function has an unwind entry instead, and
//! `RtlVirtualUnwind` reads it. Code the compiler generates has no entry and keeps the chain.

use std::{mem, ptr};

use windows_sys::Win32::System::Diagnostics::Debug::{
    CONTEXT, RtlLookupFunctionEntry, RtlVirtualUnwind, UNW_FLAG_NHANDLER,
};

/// A point in a frame: where it runs or returns to, and its stack and frame registers there.
#[derive(Clone, Copy, Debug)]
pub struct Frame {
    pub pc: usize,
    pub sp: usize,
    pub fp: usize,
}

/// The caller's frame, at the point `frame` returns to. `None` when the function at `frame.pc`
/// has no unwind entry, which is what generated code looks like.
///
/// Only the three registers of `frame` are read: an unwind entry of Rust or C restores every
/// other saved register from the stack.
pub fn caller(frame: Frame) -> Option<Frame> {
    let mut image = 0u64;
    // SAFETY: Looks an address up in the function tables of the loaded images.
    let entry = unsafe { RtlLookupFunctionEntry(frame.pc as u64, &mut image, ptr::null_mut()) };
    if entry.is_null() {
        return None;
    }
    // SAFETY: A zeroed `CONTEXT` is plain data. `entry` describes the function that holds
    // `frame.pc`, and the unwind reads the stack of a live frame.
    unsafe {
        let mut context: CONTEXT = mem::zeroed();
        context.Rip = frame.pc as u64;
        context.Rsp = frame.sp as u64;
        context.Rbp = frame.fp as u64;
        let mut handler_data = ptr::null_mut();
        let mut establisher = 0u64;
        RtlVirtualUnwind(
            UNW_FLAG_NHANDLER,
            image,
            frame.pc as u64,
            entry,
            &mut context,
            &mut handler_data,
            &mut establisher,
            ptr::null_mut(),
        );
        Some(Frame {
            pc: context.Rip as usize,
            sp: context.Rsp as usize,
            fp: context.Rbp as usize,
        })
    }
}

/// Whether `address` lies in the stack the calling thread runs on now, as the thread's own
/// record of its stack gives it. A switch to another stack must keep that record right.
pub fn on_running_stack(address: usize) -> bool {
    let (mut low, mut high) = (0usize, 0usize);
    // SAFETY: Reads the calling thread's bounds into this call's own values.
    unsafe {
        windows_sys::Win32::System::Threading::GetCurrentThreadStackLimits(&mut low, &mut high);
    }
    low <= address && address < high
}
