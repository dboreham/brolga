//! Anonymous memory mappings, from `VirtualAlloc`.
//!
//! Windows frees a reservation only whole. Unmapping part of one gives its pages back and keeps
//! the addresses, which no later mapping reuses.

use std::{mem, ptr};

use libc::{c_int, c_void, size_t};

use crate::c_long;
use windows_sys::Win32::System::{
    Memory::{
        MEM_COMMIT, MEM_DECOMMIT, MEM_RELEASE, MEM_RESERVE, MEMORY_BASIC_INFORMATION,
        PAGE_EXECUTE_READ, PAGE_EXECUTE_READWRITE, PAGE_GUARD, PAGE_NOACCESS, PAGE_READONLY,
        PAGE_READWRITE, VirtualAlloc, VirtualFree, VirtualProtect, VirtualQuery,
    },
    SystemInformation::{GetSystemInfo, GlobalMemoryStatusEx, MEMORYSTATUSEX, SYSTEM_INFO},
};

use crate::{errno::fail, off_t};

pub const PROT_NONE: c_int = 0;
pub const PROT_READ: c_int = 1;
pub const PROT_WRITE: c_int = 2;
pub const PROT_EXEC: c_int = 4;
pub const MAP_PRIVATE: c_int = 0x02;
pub const MAP_ANONYMOUS: c_int = 0x20;
pub const MAP_NORESERVE: c_int = 0x4000;
pub const MAP_STACK: c_int = 0x2_0000;
pub const MAP_FAILED: *mut c_void = !0 as *mut c_void;

pub const _SC_PAGESIZE: c_int = 30;
pub const _SC_PHYS_PAGES: c_int = 85;
pub const _SC_NPROCESSORS_ONLN: c_int = 84;

fn protection(prot: c_int) -> u32 {
    if prot & PROT_EXEC != 0 {
        if prot & PROT_WRITE != 0 {
            PAGE_EXECUTE_READWRITE
        } else {
            PAGE_EXECUTE_READ
        }
    } else if prot & PROT_WRITE != 0 {
        PAGE_READWRITE
    } else if prot & PROT_READ != 0 {
        PAGE_READONLY
    } else {
        PAGE_NOACCESS
    }
}

fn system_info() -> SYSTEM_INFO {
    // SAFETY: A zeroed `SYSTEM_INFO` is valid, and the call fills it.
    unsafe {
        let mut info: SYSTEM_INFO = mem::zeroed();
        GetSystemInfo(&mut info);
        info
    }
}

/// The bytes at the top of a new stack that have memory from the start.
pub const STACK_COMMITTED: usize = 32 * 1024;

/// Maps a stack of `len` bytes the way Windows lays out a thread's own: addresses for all of
/// it, memory for [`STACK_COMMITTED`] bytes at its top, and a guard page below them. When the
/// thread whose record names this stack touches the guard page, Windows gives that page
/// memory and guards the one below, so the stack costs what it has used. Code that runs on it
/// must touch its pages in order, as a stack probe does.
fn map_stack(len: usize) -> *mut c_void {
    let page = system_info().dwPageSize as usize;
    // SAFETY: Reserves new addresses, then gives memory to pages inside them.
    unsafe {
        let base = VirtualAlloc(ptr::null(), len, MEM_RESERVE, PAGE_NOACCESS);
        if base.is_null() {
            crate::errno::set_errno(crate::ENOMEM);
            return MAP_FAILED;
        }
        if len < STACK_COMMITTED + 2 * page {
            // Too small to grow: all of it has memory.
            if VirtualAlloc(base, len, MEM_COMMIT, PAGE_READWRITE).is_null() {
                VirtualFree(base, 0, MEM_RELEASE);
                crate::errno::set_errno(crate::ENOMEM);
                return MAP_FAILED;
            }
            return base;
        }
        let committed = base.add(len - STACK_COMMITTED);
        let guard = committed.sub(page);
        if VirtualAlloc(committed, STACK_COMMITTED, MEM_COMMIT, PAGE_READWRITE).is_null()
            || VirtualAlloc(guard, page, MEM_COMMIT, PAGE_READWRITE | PAGE_GUARD).is_null()
        {
            VirtualFree(base, 0, MEM_RELEASE);
            crate::errno::set_errno(crate::ENOMEM);
            return MAP_FAILED;
        }
        base
    }
}

/// Maps `len` bytes of zeroed memory. Only private anonymous mappings exist here. A mapping
/// that asks for no access reserves addresses alone, and [`mprotect`] commits them.
pub unsafe fn mmap(
    addr: *mut c_void,
    len: size_t,
    prot: c_int,
    flags: c_int,
    fd: c_int,
    _offset: off_t,
) -> *mut c_void {
    if flags & MAP_ANONYMOUS == 0 || fd != -1 {
        crate::errno::set_errno(crate::ENOSYS);
        return MAP_FAILED;
    }
    if flags & MAP_STACK != 0 {
        return map_stack(len);
    }
    let kind = if prot == PROT_NONE {
        MEM_RESERVE
    } else {
        MEM_RESERVE | MEM_COMMIT
    };
    // SAFETY: Asks for new pages, at `addr` only as a hint the system may refuse.
    let mut mapped = unsafe { VirtualAlloc(addr, len, kind, protection(prot)) };
    if mapped.is_null() && !addr.is_null() {
        // SAFETY: As above, with no hint.
        mapped = unsafe { VirtualAlloc(ptr::null(), len, kind, protection(prot)) };
    }
    if mapped.is_null() {
        crate::errno::set_errno(crate::ENOMEM);
        return MAP_FAILED;
    }
    mapped
}

/// Unmaps `len` bytes at `addr`: the whole reservation when the range is one, and otherwise
/// the range's pages, with its addresses kept.
pub unsafe fn munmap(addr: *mut c_void, len: size_t) -> c_int {
    // SAFETY: `VirtualQuery` only reads the address space's layout.
    unsafe {
        let mut info: MEMORY_BASIC_INFORMATION = mem::zeroed();
        let size = mem::size_of::<MEMORY_BASIC_INFORMATION>();
        if VirtualQuery(addr, &mut info, size) == 0 {
            return fail(crate::EINVAL);
        }
        if info.AllocationBase == addr {
            // The reservation's length is that of its regions together.
            let mut end = addr as usize;
            loop {
                let mut region: MEMORY_BASIC_INFORMATION = mem::zeroed();
                if VirtualQuery(end as *const c_void, &mut region, size) == 0
                    || region.AllocationBase != addr
                {
                    break;
                }
                end += region.RegionSize;
            }
            if end - addr as usize <= len {
                return if VirtualFree(addr, 0, MEM_RELEASE) != 0 {
                    0
                } else {
                    fail(crate::EINVAL)
                };
            }
        }
        // Decommitting reserved pages succeeds, so a range of both kinds does too.
        if VirtualFree(addr, len, MEM_DECOMMIT) != 0 {
            0
        } else {
            fail(crate::EINVAL)
        }
    }
}

/// Changes the access of mapped pages, committing reserved ones that gain access.
pub unsafe fn mprotect(addr: *mut c_void, len: size_t, prot: c_int) -> c_int {
    // SAFETY: The caller's range, which it mapped.
    unsafe {
        if prot == PROT_NONE {
            let mut old = 0;
            // Reserved pages refuse the change, and already allow no access.
            VirtualProtect(addr, len, PAGE_NOACCESS, &mut old);
            return 0;
        }
        if VirtualAlloc(addr, len, MEM_COMMIT, protection(prot)).is_null() {
            return fail(crate::ENOMEM);
        }
        let mut old = 0;
        if VirtualProtect(addr, len, protection(prot), &mut old) == 0 {
            return fail(crate::EINVAL);
        }
        0
    }
}

pub unsafe fn sysconf(name: c_int) -> c_long {
    match name {
        _SC_PAGESIZE => system_info().dwPageSize as c_long,
        _SC_NPROCESSORS_ONLN => system_info().dwNumberOfProcessors as c_long,
        _SC_PHYS_PAGES => {
            // SAFETY: A zeroed status with its length set is what the call asks for.
            let total = unsafe {
                let mut status: MEMORYSTATUSEX = mem::zeroed();
                status.dwLength = mem::size_of::<MEMORYSTATUSEX>() as u32;
                if GlobalMemoryStatusEx(&mut status) == 0 {
                    return fail(crate::EINVAL);
                }
                status.ullTotalPhys
            };
            let pages = total / u64::from(system_info().dwPageSize);
            c_long::try_from(pages).unwrap_or(c_long::MAX)
        }
        _ => fail(crate::EINVAL),
    }
}
