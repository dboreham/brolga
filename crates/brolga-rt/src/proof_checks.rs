//! Checks of what the compiler proved about a program, which a binary built with proof checks
//! runs instead of trusting the proof. Each failed check names what failed and aborts.

use std::{
    ffi::CStr,
    io::Write,
    ptr, slice,
    sync::atomic::{AtomicPtr, Ordering},
};

use crate::gc::{CLASS_FLAG_UNCOUNTED, ClassMeta, JrtObjectHeader};

/// The innermost running method that the compiler proved cannot switch tasks, as a
/// NUL-terminated name, or null. Compiled code stores it as such a method is entered and restores
/// the caller's value on every way out, so it is null wherever the scheduler may run another task.
#[unsafe(no_mangle)]
pub static JRT_NO_SWITCH: AtomicPtr<u8> = AtomicPtr::new(ptr::null_mut());

// The message's fixed text sits in statics of its own, so the linker drops it along with the
// check from a program without threads. Merged string literals would stay.
static SWITCH_INSIDE: [u8; 30] = *b"brolgac: a task switch inside ";
static PROVED_CANNOT: [u8; 41] = *b", which the compiler proved cannot switch";

/// Aborts, naming the method, when the running task reaches a switch inside a method proved not
/// to reach one. The scheduler calls it before it picks what runs next.
pub(crate) fn check_may_switch() {
    let method = JRT_NO_SWITCH.load(Ordering::Relaxed);
    if method.is_null() {
        return;
    }
    // SAFETY: Compiled code stores only pointers to its own NUL-terminated names.
    let name = unsafe { CStr::from_ptr(method.cast()) };
    let mut err = std::io::stderr().lock();
    for part in [&SWITCH_INSIDE[..], name.to_bytes(), &PROVED_CANNOT, b"\n"] {
        // The process aborts whether or not the message can be written.
        let _ = err.write_all(part);
    }
    std::process::abort();
}

/// Forgets the running method. A task that stops for good never returns from its frames, so the
/// scheduler calls this before it switches away from one.
pub(crate) fn forget_no_switch() {
    JRT_NO_SWITCH.store(ptr::null_mut(), Ordering::Relaxed);
}

/// The `interface_id` with which [`jrt_dispatch_check`] reads the vtable. No interface has it.
pub const DISPATCH_VTABLE: u32 = u32::MAX;

/// Checks a call the optimizer devirtualized. Dispatching on `receiver` through `slot` of its
/// vtable, or of its itable for `interface_id`, must select `expected`, the function the direct
/// call runs; otherwise this names the call and the receiver's class and aborts. `expected` is
/// null when no function was emitted for the target, so any non-null receiver fails. A null
/// receiver passes, so the program behaves as without the check.
///
/// # Safety
/// `receiver` is null or a valid object, and `site` points to `site_len` bytes of UTF-8.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_dispatch_check(
    receiver: *const JrtObjectHeader,
    interface_id: u32,
    slot: u32,
    expected: *const (),
    site: *const u8,
    site_len: usize,
) {
    if receiver.is_null() {
        return;
    }
    // SAFETY: Caller guarantees `receiver` is a valid object, whose `class_meta` is a static
    // record with `vtable_len` vtable slots and `itable_len` itable entries.
    let found = unsafe {
        let meta = (*receiver).class_meta;
        selected(meta, interface_id, slot as usize)
    };
    if !found.is_null() && found == expected {
        return;
    }
    // SAFETY: Caller guarantees `site` holds `site_len` bytes, and the receiver's record names
    // its class.
    let (site, class) = unsafe {
        let meta = (*receiver).class_meta;
        (
            slice::from_raw_parts(site, site_len),
            slice::from_raw_parts((*meta).name_ptr, (*meta).name_len),
        )
    };
    crate::report(format_args!(
        "brolgac: a call the optimizer devirtualized in {} dispatches to another method on a \
         receiver of class {}",
        String::from_utf8_lossy(site),
        String::from_utf8_lossy(class)
    ));
    std::process::abort();
}

/// The function in `slot` of `meta`'s vtable, or of its itable for `interface_id`, or null when
/// the class has no such slot.
///
/// # Safety
/// `meta` must be a valid static class record.
unsafe fn selected(meta: *const ClassMeta, interface_id: u32, slot: usize) -> *const () {
    // SAFETY: Caller guarantees `meta` is valid; its tables hold the lengths it records.
    unsafe {
        if interface_id == DISPATCH_VTABLE {
            if slot >= (*meta).vtable_len as usize {
                return std::ptr::null();
            }
            return *(*meta).vtable.add(slot);
        }
        for i in 0..(*meta).itable_len as usize {
            let entry = &*(*meta).itable.add(i);
            if entry.interface_id == interface_id {
                return *entry.methods.add(slot);
            }
        }
        std::ptr::null()
    }
}

/// Reports an allocation of a class that reachability analysis counted as never instantiated,
/// and aborts.
///
/// # Safety
/// `meta` must be a valid static class record.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_uncounted_allocation(meta: *const ClassMeta) {
    // SAFETY: Caller guarantees `meta` is valid, and its record names its class.
    let name = unsafe { slice::from_raw_parts((*meta).name_ptr, (*meta).name_len) };
    crate::report(format_args!(
        "brolgac: allocated an object of class {}, which reachability analysis counted as never \
         instantiated",
        String::from_utf8_lossy(name)
    ));
    std::process::abort();
}

/// Aborts when `meta` is a class reachability counted as never instantiated. Only a binary built
/// with proof checks sets `CLASS_FLAG_UNCOUNTED`, so in any other this never fires.
///
/// # Safety
/// `meta` must be a valid static class record.
pub(crate) unsafe fn check_counted(meta: *const ClassMeta) {
    // SAFETY: Caller guarantees `meta` is valid.
    if unsafe { (*meta).flags } & CLASS_FLAG_UNCOUNTED != 0 {
        // SAFETY: As above.
        unsafe { jrt_uncounted_allocation(meta) };
    }
}

#[cfg(test)]
mod tests {
    use std::ptr;

    use super::*;
    use crate::gc::ITableEntry;

    extern "C" fn first() {}
    extern "C" fn second() {}

    #[test]
    fn dispatch_check_reads_the_slot_dispatch_reads() {
        // Each function is cast once: two casts of one function need not give equal addresses,
        // and under Miri they do not.
        let (first, second) = (first as *const (), second as *const ());
        let vtable: [*const (); 2] = [first, second];
        let methods: [*const (); 1] = [second];
        let itable = [ITableEntry {
            interface_id: 7,
            _pad: 0,
            methods: methods.as_ptr(),
            first_method: methods[0],
        }];
        let meta = ClassMeta {
            name_ptr: b"Impl".as_ptr(),
            name_len: 4,
            instance_size: 8,
            flags: 0,
            elem_size: 0,
            ref_field_count: 0,
            ref_offsets: ptr::null(),
            super_meta: ptr::null(),
            vtable_len: 2,
            itable_len: 1,
            vtable: vtable.as_ptr(),
            itable: itable.as_ptr(),
            euler_in: 0,
            euler_out: 0,
            component_meta: ptr::null(),
            elem_euler_in: 0,
            elem_euler_out: 0,
        };
        let receiver = JrtObjectHeader { class_meta: &meta };
        let site = b"site";
        // SAFETY: `meta` is a valid record whose tables hold the lengths it records, and
        // `receiver` is an object header pointing to it.
        unsafe {
            assert_eq!(selected(&meta, DISPATCH_VTABLE, 1), second);
            assert_eq!(selected(&meta, DISPATCH_VTABLE, 2), ptr::null());
            assert_eq!(selected(&meta, 7, 0), second);
            assert_eq!(selected(&meta, 8, 0), ptr::null());
            check_counted(&meta);
            jrt_dispatch_check(&receiver, DISPATCH_VTABLE, 0, first, site.as_ptr(), 4);
            jrt_dispatch_check(&receiver, 7, 0, second, site.as_ptr(), 4);
            jrt_dispatch_check(ptr::null(), 8, 0, ptr::null(), site.as_ptr(), 4);
        }
    }
}
