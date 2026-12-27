//! Blocks of memory outside the heap, for `java.lang.foreign`, and the calls that move many bytes
//! of one at once. The collector neither counts nor scans the blocks. Java code checks every
//! access before it gets here.
//!
//! None of these calls allocates from the collected heap or runs Java code. So no collection, no
//! other task and no signal hook runs until one returns, and what Java checked still holds at the
//! last byte.

use std::ptr;

use crate::gc::{ARRAY_PAYLOAD_OFFSET, CLASS_FLAG_ARRAY, JrtArrayHeader, JrtObjectHeader};

/// The most one request may ask for under AddressSanitizer, which aborts on a larger one instead
/// of refusing it.
#[cfg(jrt_asan)]
const ASAN_LIMIT: usize = 1 << 40;

/// The size of the widest primitive. C aligns a block only for the objects that fit in it, so
/// every block holds a multiple of this.
const ALIGNMENT: usize = 8;

/// Returns the address of `size` zeroed bytes, aligned for any primitive, or 0 when the system
/// refuses. A `permanent` block is never freed.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_native_allocate(size: i64, permanent: i32) -> i64 {
    let Ok(size) = usize::try_from(size) else {
        return 0;
    };
    #[cfg(jrt_asan)]
    if size > ASAN_LIMIT {
        return 0;
    }
    let block = zeroed_block(size, permanent != 0);
    if permanent != 0 && !block.is_null() {
        ignore_leak(block);
    }
    block.expose_provenance() as i64
}

/// A block of at least `size` zeroed bytes, or null when the system refuses. `size` is at most
/// `i64::MAX`.
#[cfg_attr(
    not(target_os = "macos"),
    expect(
        unused_variables,
        reason = "only macOS notes the blocks it has to free"
    )
)]
fn zeroed_block(size: usize, permanent: bool) -> *mut libc::c_void {
    let size = size.max(1).next_multiple_of(ALIGNMENT);
    #[cfg(target_os = "macos")]
    if crate::platform::has_own_mapping(size) {
        return crate::platform::mapped_blocks::map(size, permanent);
    }
    // SAFETY: `calloc` has no preconditions.
    unsafe { libc::calloc(1, size) }
}

/// Frees a block from [`zeroed_block`].
///
/// # Safety
///
/// `block` must be such a block, not permanent and not freed before, and nothing may use it
/// afterwards.
unsafe fn free_block(block: *mut libc::c_void) {
    #[cfg(target_os = "macos")]
    // SAFETY: the caller is done with the block.
    if unsafe { crate::platform::mapped_blocks::unmap(block) } {
        return;
    }
    // SAFETY: a block without a mapping of its own came from `calloc`.
    unsafe { libc::free(block) }
}

/// Frees a block that [`jrt_native_allocate`] returned as not permanent.
///
/// # Safety
///
/// `address` must be such a block, not freed before, and nothing may use it afterwards.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_free(address: i64) {
    // SAFETY: the caller passes a live block from `zeroed_block`.
    unsafe { free_block(std::ptr::with_exposed_provenance_mut(address as usize)) }
}

/// Copies `bytes` bytes from `from` to `to`, as if through a temporary. A `unit` of 2, 4 or 8
/// reverses the bytes of each element of that size on the way, and `bytes` is a multiple of it;
/// a `unit` of 1 leaves them alone.
///
/// # Safety
///
/// Unless `bytes` is 0, `from` must be valid for reads and `to` for writes of `bytes` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_copy(from: i64, to: i64, bytes: i64, unit: i32) {
    // SAFETY: the caller passes ranges that are valid for `bytes` bytes.
    unsafe {
        copy(
            at(from),
            at(to),
            length(bytes),
            usize::try_from(unit).expect("an element's size"),
        )
    }
}

/// Copies `count` elements of the primitive array `array`, from element `index` on, to the
/// address `to`, reversing the bytes of each when `reversed` is set.
///
/// # Safety
///
/// `array` must be a live array of a primitive type that holds `count` elements from `index` on,
/// and `to` valid for writes of their bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_copy_from_array(
    array: *const JrtObjectHeader,
    index: i32,
    to: i64,
    count: i32,
    reversed: i32,
) {
    // SAFETY: the caller passes a live primitive array that holds the range.
    let (from, bytes, size) = unsafe { elements(array, index, count) };
    let unit = if reversed != 0 { size } else { 1 };
    // SAFETY: the elements are inside the array and the caller vouches for `to`.
    unsafe { copy(from, at(to), bytes, unit) }
}

/// Copies to `count` elements of the primitive array `array`, from element `index` on, from the
/// address `from`, reversing the bytes of each when `reversed` is set.
///
/// # Safety
///
/// `array` must be a live array of a primitive type that holds `count` elements from `index` on,
/// and `from` valid for reads of their bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_copy_to_array(
    from: i64,
    array: *mut JrtObjectHeader,
    index: i32,
    count: i32,
    reversed: i32,
) {
    // SAFETY: the caller passes a live primitive array that holds the range.
    let (to, bytes, size) = unsafe { elements(array, index, count) };
    let unit = if reversed != 0 { size } else { 1 };
    // SAFETY: the elements are inside the array and the caller vouches for `from`.
    unsafe { copy(at(from), to.cast_mut(), bytes, unit) }
}

/// The type descriptor of the elements of `object`, such as `b'I'`, when it is an array of a
/// primitive type, and 0 when it is anything else.
///
/// # Safety
///
/// `object` must be a live object.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_primitive_element(object: *const JrtObjectHeader) -> i32 {
    // SAFETY: the caller passes a live object, whose class record is valid.
    let meta = unsafe { &*(*object).class_meta };
    // An array of a primitive type has no component record.
    if meta.flags & CLASS_FLAG_ARRAY == 0 || !meta.component_meta.is_null() {
        return 0;
    }
    // SAFETY: a class record's name is static, and an array's is `[` and its element.
    i32::from(unsafe { *meta.name_ptr.add(1) })
}

/// The length of an array.
///
/// # Safety
///
/// `array` must be a live array.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_array_length(array: *const JrtObjectHeader) -> i32 {
    // SAFETY: the caller passes a live array, which starts with this header.
    unsafe { (*array.cast::<JrtArrayHeader>()).length }
}

/// Sets `bytes` bytes at `address` to `value`.
///
/// # Safety
///
/// Unless `bytes` is 0, `address` must be valid for writes of `bytes` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_fill(address: i64, bytes: i64, value: i32) {
    let bytes = length(bytes);
    if bytes != 0 {
        // Java passes a `byte`, sign-extended.
        // SAFETY: the caller passes a range that is valid for `bytes` bytes.
        unsafe { ptr::write_bytes(at(address), value as u8, bytes) }
    }
}

/// The offset of the first byte that differs between the `bytes` bytes at `first` and at
/// `second`, or -1 when none does.
///
/// # Safety
///
/// Both addresses must be valid for reads of `bytes` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_native_mismatch(first: i64, second: i64, bytes: i64) -> i64 {
    // SAFETY: the caller passes ranges that are valid for `bytes` bytes.
    let offset = unsafe { mismatch(at(first), at(second), length(bytes)) };
    offset.map_or(-1, |offset| {
        i64::try_from(offset).expect("an offset below a `long` length")
    })
}

/// The pointer for an address that Java holds as a `long`.
fn at(address: i64) -> *mut u8 {
    ptr::with_exposed_provenance_mut(address as usize)
}

/// A length that Java checked before the call.
fn length(bytes: i64) -> usize {
    usize::try_from(bytes).expect("Java passes no negative length")
}

/// Where the `count` elements of `array` from `index` on are, how many bytes they take and the
/// size of one.
///
/// # Safety
///
/// `array` must be a live array of a primitive type.
unsafe fn elements(
    array: *const JrtObjectHeader,
    index: i32,
    count: i32,
) -> (*const u8, usize, usize) {
    // SAFETY: the caller passes a live array, which starts with this header.
    let header = unsafe { &*array.cast::<JrtArrayHeader>() };
    assert!(
        index >= 0 && count >= 0 && index <= header.length - count,
        "Java checks the range of an array before it copies"
    );
    // SAFETY: a live array has a valid class record.
    let size = unsafe { (*(*array).class_meta).elem_size } as usize;
    // SAFETY: the range was just checked to lie inside the array's elements.
    let start = unsafe {
        array
            .cast::<u8>()
            .add(ARRAY_PAYLOAD_OFFSET + index as usize * size)
    };
    (start, count as usize * size, size)
}

/// [`jrt_native_copy`] on pointers.
///
/// # Safety
///
/// As there.
unsafe fn copy(from: *const u8, to: *mut u8, bytes: usize, unit: usize) {
    if bytes == 0 {
        return;
    }
    // SAFETY: the caller passes ranges that are valid for `bytes` bytes.
    unsafe {
        match unit {
            1 => ptr::copy(from, to, bytes),
            2 => copy_reversed(from.cast(), to.cast(), bytes / 2, u16::swap_bytes),
            4 => copy_reversed(from.cast(), to.cast(), bytes / 4, u32::swap_bytes),
            8 => copy_reversed(from.cast(), to.cast(), bytes / 8, u64::swap_bytes),
            _ => panic!("an element of {unit} bytes"),
        }
    }
}

/// Copies `count` elements and passes each through `reverse`. Neither side need be aligned. An
/// element is read before anything is written over it, whichever way the ranges overlap.
///
/// # Safety
///
/// `from` must be valid for reads and `to` for writes of `count` elements.
unsafe fn copy_reversed<T>(from: *const T, to: *mut T, count: usize, reverse: fn(T) -> T) {
    // SAFETY: `i` is below `count` in both ranges.
    let step = |i: usize| unsafe {
        to.add(i)
            .write_unaligned(reverse(from.add(i).read_unaligned()));
    };
    if to.addr() <= from.addr() {
        (0..count).for_each(step);
    } else {
        (0..count).rev().for_each(step);
    }
}

/// [`jrt_native_mismatch`] on pointers.
///
/// # Safety
///
/// As there.
unsafe fn mismatch(first: *const u8, second: *const u8, bytes: usize) -> Option<usize> {
    /// How many bytes are compared at once before the one that differs is looked for.
    const CHUNK: usize = 4096;
    if bytes == 0 {
        return None;
    }
    // SAFETY: the caller passes ranges that are valid for `bytes` bytes, and nothing writes them
    // during the call. Java's lengths are at most `isize::MAX`.
    let (first, second) = unsafe {
        (
            std::slice::from_raw_parts(first, bytes),
            std::slice::from_raw_parts(second, bytes),
        )
    };
    // Unequal slices are found by `memcmp`, which is faster than a loop over bytes.
    let chunk = first
        .chunks(CHUNK)
        .zip(second.chunks(CHUNK))
        .position(|(a, b)| a != b)?;
    let start = chunk * CHUNK;
    first[start..]
        .iter()
        .zip(&second[start..])
        .position(|(a, b)| a != b)
        .map(|offset| start + offset)
}

/// Tells the leak checker that nothing is meant to free `block`. The collected heap holds its
/// address, and the checker does not look there.
fn ignore_leak(block: *mut libc::c_void) {
    #[cfg(jrt_asan)]
    {
        unsafe extern "C" {
            fn __lsan_ignore_object(object: *const libc::c_void);
        }
        // SAFETY: the sanitizer runtime, which this build links, takes any live allocation.
        unsafe { __lsan_ignore_object(block) }
    }
    #[cfg(not(jrt_asan))]
    let _ = block;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_block_is_zeroed_and_aligned_for_any_primitive() {
        for size in [0, 1, 7, 8, 9, 4096, 3 << 20] {
            let block = zeroed_block(size, false);
            assert!(!block.is_null());
            assert_eq!(block.addr() % ALIGNMENT, 0);
            for at in 0..size {
                // SAFETY: the block holds `size` bytes.
                assert_eq!(unsafe { block.cast::<u8>().add(at).read() }, 0);
            }
            // SAFETY: the block came from `zeroed_block` and this is its only use.
            unsafe { free_block(block) };
        }
    }

    /// Large blocks may have mappings of their own. Each goes back alone, in any order.
    #[test]
    fn large_blocks_are_apart_and_go_back_in_any_order() {
        let size = 3 << 20;
        let mut blocks: Vec<_> = (0..5)
            .map(|_| zeroed_block(size, false).cast::<u8>())
            .collect();
        for (mark, &block) in (1..).zip(&blocks) {
            assert!(!block.is_null());
            // SAFETY: the block holds `size` bytes.
            unsafe { ptr::write_bytes(block, mark, size) };
        }
        let marks = [1_u8, 2, 3, 4, 5];
        let mut left: Vec<_> = marks.into_iter().zip(blocks.drain(..)).collect();
        for next in [2, 0, 2, 1, 0] {
            let (_, block) = left.remove(next);
            // SAFETY: the block is live and nothing uses it after this.
            unsafe { free_block(block.cast()) };
            for &(mark, block) in &left {
                // SAFETY: the other blocks are live and hold `size` bytes.
                let ends = unsafe { (block.read(), block.add(size - 1).read()) };
                assert_eq!(ends, (mark, mark));
            }
        }
    }

    /// What [`copy`] leaves, by way of a temporary and a loop over bytes.
    fn model(memory: &[u8], from: usize, to: usize, bytes: usize, unit: usize) -> Vec<u8> {
        let mut after = memory.to_vec();
        let held = memory[from..from + bytes].to_vec();
        for (i, element) in held.chunks(unit).enumerate() {
            let mut element = element.to_vec();
            element.reverse();
            after[to + i * unit..to + (i + 1) * unit].copy_from_slice(&element);
        }
        after
    }

    #[test]
    fn a_copy_is_as_if_through_a_temporary_however_the_ranges_overlap() {
        let memory: Vec<u8> = (0..40).collect();
        for unit in [1, 2, 4, 8] {
            // One source and every target: apart, overlapping from either side, and the same.
            let (from, bytes) = (13, 2 * unit);
            for to in 0..=memory.len() - bytes {
                let mut got = memory.clone();
                let base = got.as_mut_ptr();
                // SAFETY: both ranges lie inside `got`.
                unsafe { copy(base.add(from), base.add(to), bytes, unit) };
                let mut want = model(&memory, from, to, bytes, unit);
                if unit == 1 {
                    want.copy_from_slice(&memory);
                    want.copy_within(from..from + bytes, to);
                }
                assert_eq!(got, want, "unit {unit} to {to}");
            }
        }
    }

    #[test]
    fn a_mismatch_is_found_at_its_first_byte() {
        let first = vec![7u8; 4200];
        let last = first.len() - 1;
        for at in [0, 4095, 4096, last] {
            let mut second = first.clone();
            second[at] = 8;
            second[last] = 8;
            // SAFETY: both vectors hold `first.len()` bytes.
            let found = unsafe { mismatch(first.as_ptr(), second.as_ptr(), first.len()) };
            assert_eq!(found, Some(at));
            // SAFETY: as above.
            let before = unsafe { mismatch(first.as_ptr(), second.as_ptr(), at) };
            assert_eq!(before, None);
        }
    }

    #[test]
    #[cfg_attr(miri, ignore = "strict provenance makes no pointer from an address")]
    fn a_block_goes_out_and_comes_back_as_an_address() {
        let address = jrt_native_allocate(8, 0);
        assert_ne!(address, 0);
        let block: *mut u64 = std::ptr::with_exposed_provenance_mut(address as usize);
        // SAFETY: the block holds 8 bytes, aligned for any primitive.
        unsafe { block.write(u64::MAX) };
        // SAFETY: the block is live and nothing uses it after this.
        unsafe { jrt_native_free(address) };
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri stops at a request it cannot grant")]
    fn a_refused_request_returns_zero() {
        assert_eq!(jrt_native_allocate(-1, 0), 0);
        assert_eq!(jrt_native_allocate(i64::MAX - 7, 0), 0);
    }
}
