//! Threads, for the helper threads the runtime starts.

use std::ptr;

use libc::{c_int, c_void};
use windows_sys::Win32::{
    Foundation::CloseHandle,
    System::Threading::{CreateThread, GetCurrentThreadId},
};

use crate::pthread_t;

#[repr(C)]
pub struct pthread_attr_t {
    pub(crate) stack_low: usize,
    pub(crate) stack_size: usize,
}

pub unsafe fn pthread_self() -> pthread_t {
    // SAFETY: Reads the calling thread's id.
    unsafe { GetCurrentThreadId() as pthread_t }
}

struct Start {
    run: extern "C" fn(*mut c_void) -> *mut c_void,
    argument: *mut c_void,
}

unsafe extern "system" fn start_thread(start: *mut c_void) -> u32 {
    // SAFETY: `pthread_create` leaked this box for the thread to take.
    let start = unsafe { Box::from_raw(start.cast::<Start>()) };
    (start.run)(start.argument);
    0
}

/// Starts a thread, which is detached: nothing joins the threads the runtime starts.
pub unsafe fn pthread_create(
    thread: *mut pthread_t,
    _attributes: *const pthread_attr_t,
    run: extern "C" fn(*mut c_void) -> *mut c_void,
    argument: *mut c_void,
) -> c_int {
    let start = Box::into_raw(Box::new(Start { run, argument }));
    let mut id = 0u32;
    // SAFETY: `start_thread` takes the box, and `id` is this call's own.
    let handle =
        unsafe { CreateThread(ptr::null(), 0, Some(start_thread), start.cast(), 0, &mut id) };
    if handle.is_null() {
        // SAFETY: No thread took the box.
        drop(unsafe { Box::from_raw(start) });
        return crate::EAGAIN;
    }
    // SAFETY: The handle is this call's own, and the thread runs without it.
    unsafe { CloseHandle(handle) };
    if !thread.is_null() {
        // SAFETY: The caller's out-pointer.
        unsafe { *thread = id as pthread_t };
    }
    0
}

pub unsafe fn pthread_detach(_thread: pthread_t) -> c_int {
    0
}
