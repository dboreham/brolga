//! Storage that only reserve scopes may consume, including after its objects die.

use super::*;

pub(super) struct Storage {
    pub(super) heads: [*mut FreeSlot; NUM_SIZE_CLASSES],
    pub(super) free_large: *mut LargePrefix,
    /// Standalone slabs obtained after the original cushion is exhausted.
    pub(super) slab_bytes: usize,
    /// Live and reusable large backing, already included in GcState::large_bytes.
    pub(super) large_bytes: usize,
}

impl Storage {
    pub(super) const fn new() -> Self {
        Self {
            heads: [ptr::null_mut(); NUM_SIZE_CLASSES],
            free_large: ptr::null_mut(),
            slab_bytes: 0,
            large_bytes: 0,
        }
    }
}

/// Called only after ordinary placement collected and released its spare backing.
#[inline(never)]
pub(super) fn place(
    state: &mut GcState,
    total: usize,
    clear: usize,
) -> Option<(*mut GcHeader, Placement)> {
    let placed = if let Some(class) = size_class_for(total) {
        let head = state.reserve.heads[class];
        let header = if !head.is_null() {
            // SAFETY: Only unallocated slots of this class enter its private chain.
            state.reserve.heads[class] = unsafe { (*head).next };
            head.cast()
        } else if let Some(block) = state.cushion.blocks.pop() {
            carve(state, block, class)
        } else {
            // Kept errors may exhaust the reserve. Further backing remains private too.
            let needed = state.slabs.len() + 1 + state.empty_count;
            if !reserve_slab_list(&mut state.slabs, needed) {
                return None;
            }
            let block = system_map(SLAB_SIZE);
            if block.is_null() {
                return None;
            }
            state.reserve.slab_bytes += SLAB_SIZE;
            state.sample_tables();
            carve(state, block, class)
        };
        (header, Placement::Slab)
    } else {
        large(state, counted_size(total))?
    };
    // SAFETY: Both placements own at least the requested payload. Only that payload is cleared.
    unsafe { ptr::write_bytes(header_to_payload(placed.0).cast::<u8>(), 0, clear) };
    Some(placed)
}

/// Whether a private slot or block that is free already holds `total` bytes.
pub(super) fn has_room(state: &GcState, total: usize) -> bool {
    if let Some(class) = size_class_for(total) {
        return !state.reserve.heads[class].is_null();
    }
    let size = counted_size(total);
    let mut block = state.reserve.free_large;
    while !block.is_null() {
        // SAFETY: Every block on the private chain is owned and has its prefix.
        unsafe {
            if (*block).size >= size {
                return true;
            }
            block = (*block).next;
        }
    }
    false
}

/// Fully initializes a claimed block without publishing a slot to compiled ordinary allocation.
pub(super) fn carve(state: &mut GcState, block: *mut u8, class: usize) -> *mut GcHeader {
    let size = SIZE_CLASSES[class];
    let count = SLAB_SIZE / size;
    add_slab(state, block, class, count);
    state
        .slabs
        .last_mut()
        .expect("the slab was appended")
        .reserved = true;
    let mut head = state.reserve.heads[class];
    for i in (1..count).rev() {
        // SAFETY: Each complete slot is inside the fresh owned block and holds a free header.
        unsafe {
            let slot = block.add(i * size).cast::<FreeSlot>();
            (*slot).header = GcHeader {
                state: SLOT_FREE,
                kind: HEAP_KIND_SLAB,
                size: 0,
                word: 0,
            };
            (*slot).next = head;
            head = slot;
        }
    }
    state.reserve.heads[class] = head;
    block.cast()
}

fn large(state: &mut GcState, size: usize) -> Option<(*mut GcHeader, Placement)> {
    let mut link = &raw mut state.reserve.free_large;
    // SAFETY: Each link belongs to the state or to an owned, unallocated large block. Removing
    // a block reads its successor first; retained links remain valid throughout the search.
    unsafe {
        while !(*link).is_null() {
            let block = *link;
            if (*block).size >= size {
                *link = (*block).next;
                return Some((large_header(block), Placement::ReserveLarge((*block).size)));
            }
            link = &raw mut (*block).next;
        }
    }
    // Every free block is too small. Restore its reserve credit before acquiring larger backing.
    release_large(state);
    let layout = large_layout(size);
    loop {
        let credit = (state.cushion.given_back.count_ones() as usize * SLAB_SIZE)
            .saturating_sub(state.reserve.large_bytes);
        if size <= credit || state.cushion.blocks.is_empty() {
            // SAFETY: The requested layout is nonzero. After the reserve is exhausted, kept
            // errors may acquire backing beyond the maximum if the system supplies it.
            let raw = unsafe { system_alloc(layout, false) };
            if !raw.is_null() {
                state.large_bytes += size;
                state.reserve.large_bytes += size;
                #[cfg(test)]
                state.counts.large_allocated.fetch_add(1, Ordering::Relaxed);
                // SAFETY: The acquired block holds its prefix, header and requested payload.
                return Some((
                    unsafe { raw.add(LARGE_PREFIX_SIZE).cast() },
                    Placement::ReserveLarge(size),
                ));
            }
        }
        let block = state.cushion.blocks.pop()?;
        state.cushion.give_back(block);
    }
}

/// The ordinary regions, cushion mapping and live large chain have their own teardown paths.
pub(super) fn release_storage(state: &mut GcState) {
    release_large(state);
    if state.reserve.slab_bytes == 0 {
        return;
    }
    for slab in &state.slabs {
        if slab.reserved && !state.cushion.holds(slab.base) {
            // SAFETY: This entire standalone reserve mapping is no longer referenced.
            let result = unsafe { libc::munmap(slab.base.cast(), SLAB_SIZE) };
            #[cfg(test)]
            if result == 0 {
                test_grant_release(SLAB_SIZE);
            }
            let _ = result;
        }
    }
}

fn release_large(state: &mut GcState) {
    let mut large = state.reserve.free_large;
    state.reserve.free_large = ptr::null_mut();
    while !large.is_null() {
        // SAFETY: Every private free block is owned with the stored size and GC alignment.
        unsafe {
            let next = (*large).next;
            let size = (*large).size;
            system_dealloc(large.cast(), large_layout(size));
            state.large_bytes -= size;
            state.reserve.large_bytes -= size;
            state.freed_bytes += heap_limit::kept_bytes(size);
            large = next;
        }
        #[cfg(test)]
        state.counts.large_freed.fetch_add(1, Ordering::Relaxed);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn allocate(payload: usize) -> *mut JrtObjectHeader {
        with_gc(|state| {
            let object = alloc_raw(state, payload, 0);
            if !object.is_null() {
                // SAFETY: Each test requests at least a class word in its fresh object.
                unsafe { (*object).class_meta = &raw const super::super::tests::PLAIN_META };
            }
            object
        })
    }

    #[test]
    fn reclaimed_reserve_slots_never_reach_ordinary_heads_or_tails() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        for limited in [false, true] {
            for (class, size) in SIZE_CLASSES.into_iter().enumerate() {
                if cfg!(miri) && size < 1024 {
                    continue;
                }
                reset_runtime();
                set_stress_interval(0);
                arm_cushion();
                if limited {
                    let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
                    set_heap_max(full);
                }
                super::super::tests::refuse_new_system_memory();
                let first = in_reserve(|| allocate(size - GC_HEADER_SIZE));
                assert!(!first.is_null());
                with_gc(|s| {
                    assert!(s.slabs[0].reserved);
                    assert_eq!(s.slabs[0].carved, SLAB_SIZE / size);
                    assert_eq!(s.partial_slabs[class], NO_PARTIAL_SLAB);
                });
                // An ordinary refusal collects the unrooted error and rebuilds both owners.
                assert!(allocate(size - GC_HEADER_SIZE).is_null());
                assert!(
                    JRT_GC_ALLOC.free_lists[class]
                        .load(Ordering::Relaxed)
                        .is_null()
                );
                let blocks = with_gc(|s| s.cushion.blocks.len());
                let reused =
                    crate::rust_heap::refusing(|| in_reserve(|| allocate(size - GC_HEADER_SIZE)));
                assert_eq!(reused, first);
                assert_eq!(with_gc(|s| s.cushion.blocks.len()), blocks);
                reset_runtime();
                assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
            }
        }
    }

    /// Else a program that keeps a full heap would pay a whole collection for each exception.
    #[test]
    fn errors_at_a_full_heap_collect_only_to_claim_new_room() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        for payload in [64, 1024, 8192 + 16] {
            reset_runtime();
            set_stress_interval(0);
            arm_cushion();
            let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
            set_heap_max(full);
            assert!(!in_reserve(|| allocate(payload)).is_null());
            with_gc(|s| collect_locked(s, 0));
            let before = with_gc(|s| s.collections);
            assert!(!in_reserve(|| allocate(payload)).is_null());
            assert_eq!(with_gc(|s| s.collections), before, "{payload}");
        }
        reset_runtime();
    }

    #[test]
    fn reclaimed_large_traces_remain_owned_and_reusable_by_the_reserve() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
        set_heap_max(full);
        super::super::tests::refuse_new_system_memory();
        let trace = in_reserve(|| allocate(8192 + 16));
        assert!(!trace.is_null());
        let backing = with_gc(|s| s.backing_bytes());
        let blocks = with_gc(|s| s.cushion.blocks.len());
        for turn in 0..8 {
            with_gc(|s| collect_locked(s, 0));
            assert_eq!(with_gc(|s| s.backing_bytes()), backing);
            assert!(!with_gc(|s| s.reserve.free_large).is_null());
            assert!(allocate(8192 + 16).is_null());
            let payload = if turn % 2 == 0 { 8192 + 16 } else { 4097 };
            let reused = crate::rust_heap::refusing(|| in_reserve(|| allocate(payload)));
            assert_eq!(reused, trace);
            assert_eq!(
                JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed),
                counted_size(GC_HEADER_SIZE + align_gc_payload(8192 + 16))
            );
            assert_eq!(with_gc(|s| s.cushion.blocks.len()), blocks);
            assert_eq!(with_gc(|s| s.backing_bytes()), TEST_SYSTEM_GRANT.get().1);
        }
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }

    #[test]
    fn increasing_trace_sizes_reuse_reserve_credit_instead_of_accumulating_dead_blocks() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
        set_heap_max(full);
        super::super::tests::refuse_new_system_memory();
        for payload in [
            4097, 5000, 6000, 7000, 8192, 9000, 10000, 12000, 14000, 16000,
        ] {
            assert!(!in_reserve(|| allocate(payload)).is_null());
            with_gc(|s| {
                assert_eq!(s.cushion.blocks.len(), CUSHION_BLOCKS - 1);
                assert_eq!(
                    s.reserve.large_bytes,
                    counted_size(GC_HEADER_SIZE + align_gc_payload(payload))
                );
                assert!(s.backing_bytes() + s.table_bytes <= full);
                assert!(!s.may_acquire(4096));
                assert_eq!(s.backing_bytes(), TEST_SYSTEM_GRANT.get().1);
            });
        }
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }

    #[test]
    fn exhausted_reserve_can_grow_past_the_limit_without_lending_ordinary_room() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
        set_heap_max(full);
        with_gc(|s| {
            collect_locked(s, 0);
            // Retain every slot by omitting further collections, as a rooted Java graph would.
            let size = SIZE_CLASSES[NUM_SIZE_CLASSES - 1];
            let count = CUSHION_BLOCKS * (SLAB_SIZE / size) + 1;
            for _ in 0..count {
                let (header, placement) =
                    place(s, size, 0).expect("the system supplies reserve backing");
                assert!(matches!(placement, Placement::Slab));
                // SAFETY: This owned slot has its allocation header initialized before teardown.
                unsafe { write_slab_header(header, size) };
            }
            assert!(s.cushion.blocks.is_empty());
            assert_eq!(s.reserve.slab_bytes, SLAB_SIZE);
            assert!(s.backing_bytes() > s.heap_max);
            assert!(!s.may_acquire(1));
            assert!(
                JRT_GC_ALLOC
                    .free_lists
                    .iter()
                    .all(|h| h.load(Ordering::Relaxed).is_null())
            );
            assert_eq!(s.backing_bytes(), TEST_SYSTEM_GRANT.get().1);
        });
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }

    #[test]
    fn a_large_reserve_request_can_exceed_the_entire_initial_cushion() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let full = with_gc(|s| s.backing_bytes() + heap_limit::table_bytes(s));
        set_heap_max(full);
        with_gc(|s| {
            collect_locked(s, 0);
            let total = 2 * CUSHION_BLOCKS * SLAB_SIZE;
            let (header, placement) =
                place(s, total, 0).expect("the system supplies large reserve backing");
            let Placement::ReserveLarge(size) = placement else {
                panic!("a large reserve allocation keeps its owner");
            };
            assert!(s.cushion.blocks.is_empty());
            assert!(s.backing_bytes() > s.heap_max);
            assert!(!s.may_acquire(1));
            assert_eq!(s.backing_bytes(), TEST_SYSTEM_GRANT.get().1);
            // SAFETY: This test owns the direct placement, which has not joined the live chain.
            // It releases the original prefix/header/payload allocation with its stored layout.
            unsafe {
                system_dealloc(
                    header.cast::<u8>().sub(LARGE_PREFIX_SIZE),
                    large_layout(size),
                );
            }
            s.large_bytes -= size;
            s.reserve.large_bytes -= size;
            s.counts.large_freed.fetch_add(1, Ordering::Relaxed);
        });
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }
}
