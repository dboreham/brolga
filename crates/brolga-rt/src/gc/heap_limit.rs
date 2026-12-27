//! Backing accounting, sampled collector storage and reclamation under a finite maximum.

use super::*;

const CONTAINER_RESERVE: usize = 16 << 20;
const CONTAINER_RESERVE_SHARE: usize = 10;
const CGROUP_LONGEST_WAIT: usize = 64;

/// An entry reserved before an object allocation that may collect and trim its table.
#[derive(Clone, Copy)]
pub(super) enum TableReservation {
    Intern,
    ClassObject,
}

impl GcState {
    pub(super) fn backing_bytes(&self) -> usize {
        self.regions.count * SLAB_REGION_SIZE
            + self.large_bytes
            + self.reserve.slab_bytes
            + self.cushion.region_len
            - self.cushion.given_back.count_ones() as usize * SLAB_SIZE
    }

    /// Transfers within owned backing need no acquisition and never reach this check.
    pub(super) fn may_acquire(&self, bytes: usize) -> bool {
        self.heap_max == usize::MAX
            || bytes
                <= self
                    .heap_max
                    .saturating_sub(self.table_bytes)
                    .saturating_sub(self.regions.count * SLAB_REGION_SIZE)
                    .saturating_sub(self.large_bytes - self.reserve.large_bytes)
                    .saturating_sub(self.cushion.region_len)
    }

    /// Optional scratch can use the remaining budget, with a bounded allowance near a full heap.
    #[inline(never)]
    pub(super) fn mark_capacity_limit(&self) -> usize {
        if self.heap_max == usize::MAX {
            return usize::MAX;
        }
        let retained = vector_bytes(&self.mark_stack);
        let tables = table_bytes(self).saturating_sub(retained);
        let room = self
            .heap_max
            .saturating_sub(self.backing_bytes())
            .saturating_sub(tables);
        (room / size_of::<*mut JrtObjectHeader>())
            .max(MARK_STACK_KEPT)
            .max(self.heap_max / 64 / size_of::<*mut JrtObjectHeader>())
    }

    #[inline(never)]
    pub(super) fn sample_tables(&mut self) {
        if self.heap_max != usize::MAX {
            // Retaining weak entries can lower HashMap's usable capacity without freeing buckets.
            self.intern_capacity = self
                .intern_capacity
                .max(self.interned_strings.as_ref().map_or(0, HashMap::capacity));
            let tables = table_bytes(self);
            if tables != self.table_bytes {
                // A table that grew or shrank has freed its former buffer.
                self.freed_bytes += self.table_bytes;
            }
            self.table_bytes = tables;
        }
    }

    #[inline(never)]
    pub(super) fn read_container_limit(&mut self) {
        if !self.cgroup_unread || self.collections < self.cgroup_retry_at {
            return;
        }
        let Ok(limit) = read_memory_limit() else {
            self.cgroup_wait = (self.cgroup_wait * 2).clamp(1, CGROUP_LONGEST_WAIT);
            self.cgroup_retry_at = self.collections.saturating_add(self.cgroup_wait);
            return;
        };
        self.cgroup_unread = false;
        if let Some(heap) = limit
            .and_then(|limit| usize::try_from(limit).ok())
            .and_then(|limit| container_heap(limit, physical_memory()))
        {
            let minimum = minimum_bytes(self);
            if heap < minimum {
                crate::report(format_args!(
                    "Error occurred during initialization\nToo small maximum heap: minimum is {minimum} bytes"
                ));
                std::process::exit(1);
            }
            self.heap_max = heap;
            self.sample_tables();
            self.gc_threshold = self.gc_threshold.min(heap);
            self.sync_fast_threshold();
        }
    }
}

/// Checks backing after any descriptor growth, before acquiring a region.
#[inline(never)]
pub(super) fn acquire_slab(state: &mut GcState) -> *mut u8 {
    if state.regions.spare.is_null() && !state.may_acquire(SLAB_REGION_SIZE) {
        return ptr::null_mut();
    }
    let previous_capacity = state.slabs.capacity();
    let needed = state.slabs.len() + 1 + state.cushion.blocks.len();
    if !reserve_slab_list(&mut state.slabs, needed) {
        return ptr::null_mut();
    }
    if state.slabs.capacity() != previous_capacity {
        state.sample_tables();
    }
    if state.regions.spare.is_null() && !state.may_acquire(SLAB_REGION_SIZE) {
        return ptr::null_mut();
    }
    if state.regions.spare.is_null() {
        release_freed(state, SLAB_REGION_SIZE);
    }
    allocate_slab(&mut state.regions, state.slabs.len())
}

/// Returns freed blocks to the system when `bytes` of new backing beside them would pass a finite
/// maximum by more than a sixteenth. The C library keeps them resident below its heap's last live
/// block, and a container counts them.
pub(super) fn release_freed(state: &mut GcState, bytes: usize) {
    if state.heap_max == usize::MAX {
        return;
    }
    let held = state.backing_bytes() + state.table_bytes + bytes;
    let limit = state.heap_max.saturating_add(state.heap_max / 16);
    if held + state.freed_bytes <= limit {
        return;
    }
    // What was freed since the last trim and what the library holds free each bound what is
    // resident: later blocks take free room again, and a trimmed block stays free in its heap.
    state.freed_bytes = state.freed_bytes.min(library_free_bytes());
    if held + state.freed_bytes <= limit {
        return;
    }
    state.freed_bytes = 0;
    #[cfg(test)]
    state.counts.heap_trims.fetch_add(1, Ordering::Relaxed);
    #[cfg(all(target_os = "linux", target_env = "gnu", not(miri)))]
    // SAFETY: `malloc_trim` has no preconditions.
    unsafe {
        libc::malloc_trim(0);
    }
}

/// How much of a freed large block of `size` bytes the C library may keep. A block with a mapping of
/// its own is gone.
pub(super) fn kept_bytes(size: usize) -> usize {
    if has_own_mapping(size) { 0 } else { size }
}

/// Bytes in free blocks of the C library's heap. A block with a mapping of its own is not among
/// them, because freeing it unmaps it.
fn library_free_bytes() -> usize {
    #[cfg(test)]
    if let Some(bytes) = tests::LIBRARY_FREE.get() {
        return bytes;
    }
    #[cfg(all(target_os = "linux", target_env = "gnu", not(miri)))]
    // SAFETY: `mallinfo2` has no preconditions.
    return unsafe { libc::mallinfo2() }.fordblks;
    #[cfg(not(all(target_os = "linux", target_env = "gnu", not(miri))))]
    0
}

/// The allowance for code, stacks, native services and allocator overhead is outside the heap.
fn container_heap(limit: usize, physical: usize) -> Option<usize> {
    let reserve = (CONTAINER_RESERVE + limit / CONTAINER_RESERVE_SHARE).min(limit / 2);
    (limit < physical).then(|| limit - reserve)
}

pub(crate) fn set_heap_max_from_container() {
    set_heap_max(usize::MAX);
    with_gc(|state| state.cgroup_unread = true);
}

/// Reserve, one ordinary region and initial collector storage, rounded up to a MiB.
pub(super) fn minimum() -> usize {
    with_gc(|state| minimum_bytes(state))
}

fn minimum_bytes(state: &GcState) -> usize {
    let descriptors =
        slab_list_capacity(state.slabs.len().max(1) + CUSHION_BLOCKS) * size_of::<Slab>();
    let cushion = CUSHION_BLOCKS * size_of::<*mut u8>();
    (CUSHION_BLOCKS * SLAB_SIZE
        + SLAB_REGION_SIZE
        + table_bytes(state)
        + descriptors.saturating_sub(vector_bytes(&state.slabs))
        + cushion.saturating_sub(vector_bytes(&state.cushion.blocks)))
    .div_ceil(SLAB_REGION_SIZE)
        * SLAB_REGION_SIZE
}

pub(super) fn over_limit() -> bool {
    with_gc(|state| {
        state.heap_max != usize::MAX
            && state.backing_bytes().saturating_add(state.table_bytes) > state.heap_max
    })
}

pub(super) fn vector_bytes<T>(vector: &Vec<T>) -> usize {
    vector.capacity() * size_of::<T>()
}

pub(super) fn key_bytes(key: &Vec<u16>) -> usize {
    vector_bytes(key)
}

/// Rust's hash table uses power-of-two buckets, one control byte per bucket and a final group.
/// Sixteen-byte group alignment conservatively covers the supported targets.
fn hash_bytes<K, V>(capacity: usize) -> usize {
    if capacity == 0 {
        return 0;
    }
    let buckets = capacity.saturating_add(1).next_power_of_two();
    let alignment = std::mem::align_of::<(K, V)>().max(16);
    (buckets * size_of::<(K, V)>()).next_multiple_of(alignment) + buckets + 16
}

/// All owned collector buffers; static metadata and independent runtime services stay outside.
pub(super) fn table_bytes(state: &GcState) -> usize {
    state.transient_bytes
        + vector_bytes(&state.slabs)
        + vector_bytes(&state.cushion.blocks)
        + vector_bytes(&state.mark_stack)
        + vector_bytes(&state.safepoints)
        + vector_bytes(&state.safepoint_offsets)
        + vector_bytes(&state.global_roots)
        + state.references.storage_bytes()
        + state.interned_strings.as_ref().map_or(0, |table| {
            hash_bytes::<Vec<u16>, Interned>(table.capacity().max(state.intern_capacity))
                + state.intern_text_bytes
        })
        + state.class_objects.as_ref().map_or(0, |table| {
            hash_bytes::<usize, *mut JrtObjectHeader>(table.capacity())
        })
        + state
            .enum_values
            .as_ref()
            .map_or(0, |table| hash_bytes::<usize, EnumValues>(table.capacity()))
}

/// Reads counters only, because programs ask for it in every request or frame.
pub(super) fn memory(state: &GcState) -> HeapMemory {
    let ordinary =
        state.regions.count * SLAB_REGION_SIZE + state.large_bytes - state.reserve.large_bytes;
    let used = JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed);
    let (max, total) = totals(state);
    HeapMemory {
        max,
        total,
        free: ordinary.saturating_sub(used).min(total),
    }
}

/// The maximum, and the backing with the table estimate.
pub(super) fn totals(state: &GcState) -> (usize, usize) {
    let max = if state.heap_max == usize::MAX {
        physical_memory()
    } else {
        state.heap_max
    };
    let tables = if state.heap_max == usize::MAX {
        table_bytes(state)
    } else {
        state.table_bytes
    };
    let total = state.backing_bytes().saturating_add(tables).min(max);
    (max, total)
}

/// Drops cached empty slabs after a collection, then rebuilds every published slot/tail index.
pub(super) fn release_cached_slabs(state: &mut GcState) {
    for head in &JRT_GC_ALLOC.free_lists {
        head.store(ptr::null_mut(), Ordering::Relaxed);
    }
    let previous_len = state.slabs.len();
    state.slabs.retain(|slab| {
        if slab.reserved {
            return true;
        }
        let size = SIZE_CLASSES[slab.class()];
        let empty = (0..slab.carved).all(|i| {
            // SAFETY: The carved prefix has initialized headers and has just been swept.
            unsafe { (*slab.base.add(i * size).cast::<GcHeader>()).state == SLOT_FREE }
        });
        // SAFETY: An empty slab contains no live object and no published free-list link.
        let released = empty && unsafe { release_slab(&mut state.regions, slab.base) };
        #[cfg(test)]
        if released {
            state.counts.slabs_freed.fetch_add(1, Ordering::Relaxed);
        }
        !released
    });
    if state.slabs.len() != previous_len {
        index_partial_slabs(state);
    }
    for slab in state.slabs.iter().rev() {
        if slab.reserved {
            continue;
        }
        let size = SIZE_CLASSES[slab.class()];
        let mut head = JRT_GC_ALLOC.free_lists[slab.class()].load(Ordering::Relaxed);
        for i in (0..slab.carved).rev() {
            // SAFETY: Each carved slot is initialized; only free slots receive links.
            unsafe {
                let at = slab.base.add(i * size);
                if (*at.cast::<GcHeader>()).state == SLOT_FREE {
                    let slot = at.cast::<FreeSlot>();
                    (*slot).next = head;
                    head = slot;
                }
            }
        }
        JRT_GC_ALLOC.free_lists[slab.class()].store(head, Ordering::Relaxed);
    }
}

pub(super) fn trim_vector<T: Copy>(vector: &mut Vec<T>, needed: usize) {
    if needed >= vector.capacity() {
        return;
    }
    let mut smaller = Vec::new();
    if smaller.try_reserve_exact(needed).is_ok() {
        smaller.extend_from_slice(vector);
        *vector = smaller;
    }
}

fn trim_hash<K: Eq + std::hash::Hash, V>(
    table: &mut Option<HashMap<K, V>>,
    needed: usize,
    capacity: usize,
) -> bool {
    let Some(table) = table else { return false };
    if hash_bytes::<K, V>(table.capacity().max(capacity)) <= hash_bytes::<K, V>(needed) {
        return false;
    }
    let mut smaller = HashMap::new();
    if smaller.try_reserve(needed).is_err() {
        return false;
    }
    smaller.extend(table.drain());
    *table = smaller;
    true
}

pub(super) fn trim_tables(state: &mut GcState, extra_slab: bool) {
    let needed = state.slabs.len()
        + state.empty_count
        + state.cushion.blocks.len()
        + usize::from(extra_slab);
    trim_vector(&mut state.slabs, needed);
    let blocks = state.cushion.blocks.len();
    trim_vector(&mut state.cushion.blocks, blocks);
    let safepoints = state.safepoints.len();
    trim_vector(&mut state.safepoints, safepoints);
    let offsets = state.safepoint_offsets.len();
    trim_vector(&mut state.safepoint_offsets, offsets);
    let globals = state.global_roots.len();
    trim_vector(&mut state.global_roots, globals);
    trim_vector(&mut state.mark_stack, 0);
    state.references.trim();
    let interned = state.interned_strings.as_ref().map_or(0, HashMap::len)
        + usize::from(matches!(
            state.table_reservation,
            Some(TableReservation::Intern)
        ));
    if trim_hash(&mut state.interned_strings, interned, state.intern_capacity) {
        state.intern_capacity = state.interned_strings.as_ref().map_or(0, HashMap::capacity);
    }
    let classes = state.class_object_slots
        + usize::from(matches!(
            state.table_reservation,
            Some(TableReservation::ClassObject)
        ));
    trim_hash(&mut state.class_objects, classes, 0);
    let enums = state.enum_values.as_ref().map_or(0, HashMap::len);
    trim_hash(&mut state.enum_values, enums, 0);
}

#[cfg(not(any(test, miri)))]
fn read_memory_limit() -> Result<Option<u64>, crate::cgroup::Unread> {
    crate::cgroup::memory_limit(crate::cgroup::read_start)
}

#[cfg(any(test, miri))]
fn read_memory_limit() -> Result<Option<u64>, crate::cgroup::Unread> {
    #[cfg(test)]
    {
        let busy = TEST_MEMORY_BUSY.get();
        if busy > 0 {
            TEST_MEMORY_BUSY.set(busy - 1);
            return Err(crate::cgroup::Unread::Busy);
        }
        Ok(TEST_MEMORY_LIMIT.get())
    }
    #[cfg(not(test))]
    Ok(None)
}

#[cfg(test)]
thread_local! {
    static TEST_MEMORY_LIMIT: std::cell::Cell<Option<u64>> = const { std::cell::Cell::new(None) };
    static TEST_MEMORY_BUSY: std::cell::Cell<u32> = const { std::cell::Cell::new(0) };
}

#[cfg(test)]
mod tests {
    use super::*;

    thread_local! {
        /// Stands in for what the C library says, which counts other tests' blocks too.
        pub(super) static LIBRARY_FREE: std::cell::Cell<Option<usize>> = const { std::cell::Cell::new(None) };
    }

    pub(super) static PLAIN: ClassMeta = ClassMeta {
        name_ptr: b"Plain".as_ptr(),
        name_len: 5,
        instance_size: 16,
        flags: 0,
        elem_size: 0,
        ref_field_count: 0,
        ref_offsets: ptr::null(),
        super_meta: ptr::null(),
        vtable_len: 0,
        itable_len: 0,
        vtable: ptr::null(),
        itable: ptr::null(),
        euler_in: 9,
        euler_out: 9,
        component_meta: ptr::null(),
        elem_euler_in: 0,
        elem_euler_out: 0,
    };

    pub(super) fn allocate(payload: usize) -> *mut JrtObjectHeader {
        with_gc(|state| {
            let object = alloc_raw(state, payload, 0);
            if !object.is_null() {
                // SAFETY: The test requested at least a class word and owns the fresh object.
                unsafe { (*object).class_meta = &raw const PLAIN };
            }
            object
        })
    }

    #[test]
    fn the_counted_text_of_interned_strings_is_what_the_table_holds() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        with_gc(|s| s.exception_metas.string = &raw const TEST_STRING_META);
        let held = |s: &GcState| {
            let table = s.interned_strings.as_ref().expect("a string is interned");
            assert_eq!(
                s.intern_text_bytes,
                table.keys().map(key_bytes).sum::<usize>()
            );
            s.intern_text_bytes
        };
        let pinned: Vec<u16> = "pinned".encode_utf16().collect();
        intern_string_utf16(&pinned);
        assert_eq!(with_gc(|s| held(s)), 12);
        with_gc(|s| {
            for entry in s
                .interned_strings
                .as_mut()
                .expect("it was made")
                .values_mut()
            {
                entry.pinned = false;
            }
        });
        intern_string_utf16(&"kept".encode_utf16().collect::<Vec<_>>());
        assert_eq!(with_gc(|s| held(s)), 20);
        with_gc(|s| collect_locked(s, 0));
        assert_eq!(with_gc(|s| held(s)), 8);
        reset_runtime();
    }

    /// The C library keeps freed blocks, so they count beside new backing until it gives them up.
    #[test]
    fn freed_blocks_go_back_only_when_new_backing_needs_their_room() {
        static COUNTS: HeapCounts = HeapCounts::new();
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        set_heap_max(16 << 20);
        with_gc(|s| s.counts = &COUNTS);
        let trims = || COUNTS.heap_trims.load(Ordering::Relaxed);
        let fill = || {
            // No collection comes in between.
            with_gc(|s| s.gc_threshold = s.heap_max);
            (0..100).for_each(|_| assert!(!allocate(100 << 10).is_null()));
        };
        fill();
        with_gc(|s| collect_locked(s, 0));
        assert!(with_gc(|s| s.freed_bytes) >= 100 * (100 << 10));
        // The new blocks took the room of the old ones, so the library holds little.
        LIBRARY_FREE.set(Some(1 << 20));
        fill();
        assert_eq!(trims(), 0);
        with_gc(|s| collect_locked(s, 0));
        // These did not fit the holes. The room of a trimmed block is not asked for again.
        LIBRARY_FREE.set(Some(10 << 20));
        fill();
        assert_eq!(trims(), 1);
        assert_eq!(with_gc(|s| s.freed_bytes), 0);
        LIBRARY_FREE.set(None);
        reset_runtime();
    }

    /// A block of its own mapping leaves with its memory, so nothing of it counts as freed. It still
    /// counts while it lives, and a refused mapping is a refused block.
    #[test]
    fn a_block_with_its_own_mapping_does_not_count_as_freed() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        set_heap_max(64 << 20);
        let length = 3 << 20;
        with_gc(|s| collect_locked(s, 0));
        let (large, freed) = with_gc(|s| (s.large_bytes, s.freed_bytes));
        let block = allocate(length);
        assert!(!block.is_null());
        // SAFETY: The payload holds `length` bytes, and no collection has run since.
        let payload = unsafe { slice::from_raw_parts_mut(block.cast::<u8>(), length) };
        let header = size_of::<JrtObjectHeader>();
        assert!(payload[header..].iter().all(|&byte| byte == 0));
        payload[length - 1] = 1;
        let size = with_gc(|s| s.large_bytes) - large;
        assert!(size >= length);
        with_gc(|s| collect_locked(s, 0));
        assert_eq!(with_gc(|s| s.large_bytes), large);
        assert_eq!(with_gc(|s| s.freed_bytes) - freed, kept_bytes(size));
        assert_eq!(kept_bytes(size) == 0, has_own_mapping(size));

        let (cap, held) = TEST_SYSTEM_GRANT.get();
        TEST_SYSTEM_GRANT.set((held + length / 2, held));
        assert!(allocate(length).is_null());
        TEST_SYSTEM_GRANT.set((cap, TEST_SYSTEM_GRANT.get().1));
        assert!(!allocate(length).is_null());
        reset_runtime();
    }

    #[test]
    fn text_of_dropped_interned_strings_and_former_tables_count_as_freed() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        set_heap_max(16 << 20);
        with_gc(|s| {
            s.exception_metas.string = &raw const TEST_STRING_META;
            s.table_bytes = 0;
            s.sample_tables();
            let before = s.freed_bytes;
            let tables = s.table_bytes;
            s.slabs.reserve_exact(1000);
            s.sample_tables();
            assert_eq!(s.freed_bytes - before, tables);
        });
        let text = vec![u16::from(b'x'); 5000];
        intern_string_utf16(&text);
        let before = with_gc(|s| s.freed_bytes);
        with_gc(|s| collect_locked(s, 0));
        assert!(with_gc(|s| s.freed_bytes) - before >= 10_000);
        reset_runtime();
    }

    #[test]
    fn free_memory_falls_with_objects_and_rises_with_their_collection() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        assert!(!allocate(64).is_null());
        let before = heap_memory();
        for _ in 0..100 {
            assert!(!allocate(1000).is_null());
        }
        let filled = heap_memory();
        assert!(
            before.free - filled.free >= 100 * 1000,
            "{before:?} {filled:?}"
        );
        assert_eq!(filled.total, before.total);
        with_gc(|s| collect_locked(s, 0));
        assert!(heap_memory().free > before.free);
        reset_runtime();
    }

    #[test]
    fn backing_accounting_matches_the_independent_system_grant() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let check = || {
            assert_eq!(
                with_gc(|state| state.backing_bytes()),
                TEST_SYSTEM_GRANT.get().1
            )
        };
        check();
        assert!(!allocate(16).is_null());
        check();
        assert!(!allocate(600 * 1024).is_null());
        check();
        with_gc(|state| collect_locked(state, 0));
        check();
        with_gc(|state| {
            release_empty_slabs(state, true);
            release_cached_slabs(state);
        });
        check();
        with_gc(|state| {
            let block = state
                .cushion
                .blocks
                .pop()
                .expect("the armed reserve has a block");
            state.cushion.give_back(block);
        });
        check();
        // At a full cap a reserve large allocation gives a block back before acquiring backing.
        let budget = with_gc(|state| {
            state.backing_bytes()
                + state.cushion.given_back.count_ones() as usize * SLAB_SIZE
                + table_bytes(state)
        });
        set_heap_max(budget);
        in_reserve(|| assert!(!allocate(16).is_null()));
        check();
        in_reserve(|| assert!(!allocate(8240).is_null()));
        check();
        assert!(with_gc(
            |state| state.backing_bytes() + state.table_bytes <= state.heap_max
        ));
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }

    #[test]
    fn every_collector_table_reduces_the_room_for_backing() {
        type Fill = fn(&mut GcState);
        let cases: &[(&str, Fill)] = &[
            ("slab descriptors", |s| {
                s.slabs.reserve_exact(37);
            }),
            ("cushion vector", |s| {
                s.cushion.blocks.reserve_exact(24);
            }),
            ("mark worklist", |s| {
                s.mark_stack.reserve_exact(77);
            }),
            ("stack maps", |s| {
                s.safepoints.reserve_exact(31);
            }),
            ("stack offsets", |s| {
                s.safepoint_offsets.reserve_exact(33);
            }),
            ("global roots", |s| {
                s.global_roots.reserve_exact(35);
            }),
            ("intern buckets", |s| {
                s.interned_strings = Some(HashMap::with_capacity(47));
            }),
            ("intern keys", |s| {
                let mut key = Vec::with_capacity(191);
                key.push(1);
                s.intern_text_bytes += key_bytes(&key);
                s.interned_strings
                    .as_mut()
                    .expect("the case initializes the table")
                    .insert(
                        key,
                        Interned {
                            string: ptr::null_mut(),
                            pinned: false,
                        },
                    );
            }),
            ("temporary UTF-16 buffer", |s| {
                s.transient_bytes += 258;
            }),
            ("class cache", |s| {
                s.class_objects = Some(HashMap::with_capacity(49));
            }),
            ("enum cache", |s| {
                s.enum_values = Some(HashMap::with_capacity(51));
            }),
        ];
        let mut state = GcState::new_const();
        state.heap_max = 1 << 20;
        for (name, fill) in cases {
            let before = table_bytes(&state);
            fill(&mut state);
            let after = table_bytes(&state);
            assert!(after > before, "{name}");
            state.heap_max = before + 4096;
            state.sample_tables();
            assert!(!state.may_acquire(4096), "{name}");
            state.heap_max = after + 4096;
            assert!(state.may_acquire(4096), "{name}");
        }
    }

    #[test]
    fn a_full_ordinary_budget_charges_every_owner_before_growth() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        assert!(!allocate(16).is_null());
        assert!(!allocate(600 * 1024).is_null());
        with_gc(|state| {
            state.sample_tables();
            assert_eq!(state.backing_bytes(), TEST_SYSTEM_GRANT.get().1);
            assert!(table_bytes(state) > 0);
            state.heap_max = TEST_SYSTEM_GRANT.get().1 + table_bytes(state);
            state.sample_tables();
            assert!(state.may_acquire(0));
            assert!(!state.may_acquire(1));
        });
        reset_runtime();
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
    }

    #[test]
    fn hash_tables_include_empty_buckets_and_control_bytes() {
        for capacity in [1, 3, 7, 14, 28, 56, 112] {
            let table = HashMap::<usize, usize>::with_capacity(capacity);
            let buckets = (table.capacity() + 1).next_power_of_two();
            assert_eq!(
                hash_bytes::<usize, usize>(table.capacity()),
                buckets * (2 * size_of::<usize>() + 1) + 16
            );
        }
    }

    #[test]
    fn a_fragmented_full_heap_collects_at_most_once_per_request() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        arm_cushion();
        let object = allocate(16);
        let mut roots = [object];
        let mut frame = GcRootFrame {
            prev: ptr::null_mut(),
            count: 1,
            _pad: 0,
            slots: roots.as_mut_ptr(),
        };
        with_gc(|state| state.top_frame = &raw mut frame);
        with_gc(|state| collect_locked(state, 0));
        let cap = with_gc(|state| state.backing_bytes() + table_bytes(state));
        set_heap_max(cap);
        for _ in 0..4 {
            let before = with_gc(|state| state.collections);
            assert!(allocate(1100 * 1024).is_null());
            assert_eq!(with_gc(|state| state.collections), before + 1);
            assert_eq!(with_gc(|state| state.regions.count), 1);
            assert_eq!(
                TEST_SYSTEM_GRANT.get().1,
                with_gc(|state| state.backing_bytes())
            );
        }
        with_gc(|state| state.top_frame = ptr::null_mut());
        reset_runtime();
    }

    #[test]
    fn a_limit_between_regions_releases_cached_slabs_before_refusal() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        assert!(!allocate(16).is_null());
        set_heap_max((SLAB_REGION_SIZE * 3) / 2);
        assert!(!allocate(1100 * 1024).is_null());
        assert_eq!(with_gc(|state| state.regions.count), 0);
        assert!(
            JRT_GC_ALLOC
                .free_lists
                .iter()
                .all(|head| head.load(Ordering::Relaxed).is_null())
        );
        assert!(with_gc(
            |state| state.backing_bytes() + state.table_bytes <= state.heap_max
        ));
        reset_runtime();
    }

    #[test]
    fn a_container_limit_leaves_a_reserve() {
        const MIB: usize = 1 << 20;
        assert_eq!(container_heap(300 * MIB, usize::MAX), Some(254 * MIB));
        assert_eq!(container_heap(8 * MIB, usize::MAX), Some(4 * MIB));
        assert_eq!(container_heap(0, usize::MAX), Some(0));
        assert_eq!(container_heap(256 * MIB, 256 * MIB), None);
        assert_eq!(container_heap(512 * MIB, 256 * MIB), None);
    }

    #[test]
    fn a_limit_that_could_not_be_read_is_asked_for_at_later_collections() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        TEST_MEMORY_LIMIT.set(Some(8 << 20));
        TEST_MEMORY_BUSY.set(2);
        set_heap_max_from_container();
        let ask = |collections| {
            with_gc(|s| s.collections = collections);
            heap_max();
            TEST_MEMORY_BUSY.get()
        };
        assert_eq!(ask(0), 1);
        assert_eq!(ask(0), 1);
        assert_eq!(ask(1), 0);
        assert_eq!(ask(2), 0);
        assert!(with_gc(|s| s.cgroup_unread));
        assert_eq!(ask(3), 0);
        assert_eq!(heap_max(), 4 << 20);
        TEST_MEMORY_LIMIT.set(None);
        reset_runtime();
    }

    #[test]
    fn the_container_limit_is_read_when_the_maximum_first_matters() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        TEST_MEMORY_LIMIT.set(Some(8 << 20));
        set_heap_max_from_container();
        assert!(!allocate(16).is_null());
        assert!(with_gc(|s| s.cgroup_unread));
        assert_eq!(heap_memory().max, 4 << 20);
        set_heap_max_from_container();
        set_heap_max(1 << 30);
        assert_eq!(heap_max(), 1 << 30);
        TEST_MEMORY_LIMIT.set(None);
        set_heap_max_from_container();
        assert_eq!(heap_max(), usize::MAX);
        reset_runtime();
    }
}

#[cfg(test)]
mod growth_tests {
    use super::*;

    #[test]
    fn slab_descriptor_growth_is_sampled_before_a_region_is_acquired() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        set_heap_max(SLAB_REGION_SIZE);
        assert!(with_gc(|state| alloc_raw(state, 16, 0)).is_null());
        assert_eq!(with_gc(|state| state.regions.count), 0);
        assert_eq!(TEST_SYSTEM_GRANT.get().1, 0);
        let tables = with_gc(|state| table_bytes(state));
        assert!(tables > 0);
        set_heap_max(SLAB_REGION_SIZE + tables);
        // No collection examines this reserved slot before resetting the heap.
        assert!(!with_gc(|state| alloc_raw(state, 16, 0)).is_null());
        assert_eq!(with_gc(|state| state.regions.count), 1);
        reset_runtime();
    }
}

#[cfg(test)]
mod worklist_tests {
    use super::*;

    #[test]
    fn a_full_finite_heap_keeps_a_bounded_worklist_floor() {
        let mut state = GcState::new_const();
        state.heap_max = 64 << 20;
        state.large_bytes = state.heap_max;
        assert_eq!(
            state.mark_capacity_limit() * size_of::<*mut JrtObjectHeader>(),
            1 << 20
        );
        state.heap_max = 1;
        assert_eq!(state.mark_capacity_limit(), MARK_STACK_KEPT);
        // No linked block was allocated for this arithmetic-only case.
        state.large_bytes = 0;
    }

    #[test]
    fn a_finite_collection_returns_its_worklist_capacity() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        set_heap_max(64 << 20);
        with_gc(|state| {
            state.mark_stack.reserve_exact(257);
            collect_locked(state, 0);
            assert_eq!(state.mark_stack.capacity(), 0);
        });
        reset_runtime();
    }
}

#[cfg(test)]
mod rescan_tests {
    use super::*;

    static OFFSETS: [u32; 1] = [8];
    static NODE: ClassMeta = ClassMeta {
        ref_field_count: 1,
        ref_offsets: OFFSETS.as_ptr(),
        ..super::tests::PLAIN
    };

    #[test]
    fn refused_worklist_growth_has_an_object_count_bound_on_rescans() {
        let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(0);
        let mut root = Box::new([ptr::null_mut()]);
        let slots = root.as_mut_ptr();
        let mut frame = GcRootFrame {
            prev: ptr::null_mut(),
            count: 1,
            _pad: 0,
            slots,
        };
        with_gc(|state| state.top_frame = &raw mut frame);
        let count = if cfg!(miri) { 16 } else { 64 };
        for _ in 0..count {
            let object = super::tests::allocate(16);
            assert!(!object.is_null());
            // SAFETY: This fresh object has a class word and one pointer field; the root slot
            // belongs to the box, is accessed through this pointer only and remains registered.
            unsafe {
                (*object).class_meta = &raw const NODE;
                object
                    .cast::<u8>()
                    .add(8)
                    .cast::<*mut JrtObjectHeader>()
                    .write(*slots);
                *slots = object;
            }
        }
        set_heap_max(64 << 20);
        TEST_MARK_RESCANS.set(0);
        crate::rust_heap::refusing(|| with_gc(|state| collect_locked(state, 0)));
        let passes = TEST_MARK_RESCANS.get();
        assert!(
            passes > 0 && passes <= count + 1,
            "{passes} rescans for {count} nodes"
        );
        assert_eq!(JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed), count * 24);
        with_gc(|state| state.top_frame = ptr::null_mut());
        reset_runtime();
    }
}

#[cfg(test)]
mod reservation_tests {
    use super::*;

    #[test]
    fn pressure_keeps_entries_reserved_for_allocations_in_progress() {
        let mut state = GcState::new_const();
        let mut interned = HashMap::with_capacity(3);
        for unit in 0..3 {
            interned.insert(
                vec![unit],
                Interned {
                    string: ptr::null_mut(),
                    pinned: true,
                },
            );
        }
        interned.reserve(1);
        state.interned_strings = Some(interned);
        state.table_reservation = Some(TableReservation::Intern);
        trim_tables(&mut state, false);
        state.table_reservation = None;
        let key = vec![3];
        let allocations = crate::rust_heap::allocations_in(|| {
            state
                .interned_strings
                .as_mut()
                .expect("the table exists")
                .insert(
                    key,
                    Interned {
                        string: ptr::null_mut(),
                        pinned: true,
                    },
                );
        });
        assert_eq!(
            allocations, 0,
            "the insertion must not allocate after the object exists"
        );

        let mut classes = HashMap::with_capacity(3);
        for id in 0..3 {
            classes.insert(id, ptr::null_mut());
        }
        classes.reserve(1);
        state.class_objects = Some(classes);
        state.class_object_slots = 3;
        state.table_reservation = Some(TableReservation::ClassObject);
        trim_tables(&mut state, false);
        state.table_reservation = None;
        let allocations = crate::rust_heap::allocations_in(|| {
            state
                .class_objects
                .as_mut()
                .expect("the table exists")
                .insert(3, ptr::null_mut());
        });
        assert_eq!(
            allocations, 0,
            "a class-object insertion also keeps its promised entry"
        );
        state.class_object_slots = 4;
    }
}
