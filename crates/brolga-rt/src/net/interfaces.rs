//! The interface a scoped IPv6 literal names, which every Unix answers alike.

use std::{ffi::CString, ptr};

use crate::gc::{ARRAY_PAYLOAD_OFFSET, JrtArrayHeader, JrtObjectHeader};

/// No interface has the name.
const NO_INTERFACE: i32 = -1;
/// The interface has no address of the kind asked for.
const NO_SCOPE: i32 = -2;

/// The scope id an address gets from the interface `name`. A link-local (`kind` 1) or site-local
/// (`kind` 2) address takes the one of the interface's own address of that kind; any other
/// (`kind` 0) takes the interface's number.
///
/// # Safety
///
/// `name` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_interface_scope(name: *mut JrtObjectHeader, kind: i32) -> i32 {
    // SAFETY: The caller's; every array begins with this header, and its payload follows.
    let bytes = unsafe {
        let length = (*name.cast::<JrtArrayHeader>()).length;
        std::slice::from_raw_parts(
            name.cast::<u8>().add(ARRAY_PAYLOAD_OFFSET),
            usize::try_from(length).expect("an array's length is not negative"),
        )
    };
    let Ok(name) = CString::new(bytes) else {
        return NO_INTERFACE;
    };
    // SAFETY: The name ends in a zero.
    let index = unsafe { libc::if_nametoindex(name.as_ptr()) };
    if index == 0 {
        return NO_INTERFACE;
    }
    if kind == 0 {
        return i32::try_from(index).expect("a small number");
    }
    let mut list = ptr::null_mut();
    // SAFETY: The pointer is to a live local.
    if unsafe { libc::getifaddrs(&mut list) } != 0 {
        return NO_SCOPE;
    }
    let mut found = NO_SCOPE;
    let mut next = list;
    // SAFETY: The list is `getifaddrs`' until it is freed. Each entry's name ends in a zero, and
    // an address of the family `AF_INET6` is a `sockaddr_in6`.
    unsafe {
        while let Some(entry) = next.as_ref() {
            next = entry.ifa_next;
            if entry.ifa_addr.is_null()
                || i32::from((*entry.ifa_addr).sa_family) != libc::AF_INET6
                || std::ffi::CStr::from_ptr(entry.ifa_name) != name.as_c_str()
            {
                continue;
            }
            let address = &*entry.ifa_addr.cast::<libc::sockaddr_in6>();
            let [first, second, ..] = address.sin6_addr.s6_addr;
            let local = if kind == 1 { 0x80 } else { 0xc0 };
            if first == 0xfe && second & 0xc0 == local {
                found = i32::try_from(address.sin6_scope_id).expect("a small number");
                break;
            }
        }
        libc::freeifaddrs(list);
    }
    found
}
