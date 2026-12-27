use super::*;
use crate::rust_heap::refusing;

const fn meta(
    name: &'static str,
    size: u32,
    offsets: &'static [u32],
    super_meta: *const ClassMeta,
) -> ClassMeta {
    ClassMeta {
        name_ptr: name.as_ptr(),
        name_len: name.len(),
        instance_size: size,
        flags: 0,
        elem_size: 0,
        ref_field_count: offsets.len() as u32,
        ref_offsets: offsets.as_ptr(),
        super_meta,
        vtable_len: 0,
        itable_len: 0,
        vtable: ptr::null(),
        itable: ptr::null(),
        euler_in: 2,
        euler_out: 2,
        component_meta: ptr::null(),
        elem_euler_in: 0,
        elem_euler_out: 0,
    }
}

/// `queue` alone is traced.
static REFERENCE: ClassMeta = meta("java/lang/ref/Reference", 24, &[16], ptr::null());
/// A subclass with a strong field of its own at offset 24.
static HOLDER: ClassMeta = meta("Holder", 32, &[16, 24], &raw const REFERENCE);
/// An object with one strong field at offset 8, which also stands for a queue.
static NODE: ClassMeta = meta("Node", 16, &[8], ptr::null());

/// A reset heap under the test lock, with stress mode as `interval` says.
struct Heap<'a>(#[allow(dead_code, reason = "held for its drop")] std::sync::MutexGuard<'a, ()>);

impl Heap<'_> {
    fn new(interval: usize) -> Self {
        let guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset_runtime();
        set_stress_interval(interval);
        Heap(guard)
    }
}

impl Drop for Heap<'_> {
    fn drop(&mut self) {
        reset_runtime();
    }
}

/// `N` global roots, which live as long as the heap does. The slots stay behind the one raw
/// pointer the collector reads them through.
struct Roots<const N: usize>(*mut [*mut JrtObjectHeader; N]);

impl<const N: usize> Roots<N> {
    fn new() -> Self {
        let slots = Box::into_raw(Box::new([ptr::null_mut(); N]));
        for i in 0..N {
            // SAFETY: The slots live until this value drops, after the last collection that
            // reads them.
            unsafe { jrt_gc_register_global_root(slots.cast::<*mut JrtObjectHeader>().add(i)) };
        }
        Roots(slots)
    }

    fn set(&self, i: usize, obj: *mut JrtObjectHeader) {
        // SAFETY: One thread touches the slots, and no reference to them is held.
        unsafe { (*self.0)[i] = obj };
    }

    fn get(&self, i: usize) -> *mut JrtObjectHeader {
        // SAFETY: As in `set`.
        unsafe { (*self.0)[i] }
    }
}

impl<const N: usize> Drop for Roots<N> {
    fn drop(&mut self) {
        // SAFETY: The box `new` took apart. Nothing collects between here and the heap's reset.
        drop(unsafe { Box::from_raw(self.0) });
    }
}

fn alloc(meta: &ClassMeta) -> *mut JrtObjectHeader {
    // SAFETY: The test records are valid and static.
    unsafe { jrt_alloc_object(meta) }
}

/// Writes the traced field at `offset`.
fn store(obj: *mut JrtObjectHeader, offset: usize, value: *mut JrtObjectHeader) {
    // SAFETY: Each caller names a reference field of the object's record.
    unsafe {
        obj.cast::<u8>()
            .add(offset)
            .cast::<*mut JrtObjectHeader>()
            .write(value);
    }
}

fn init(reference: *mut JrtObjectHeader, referent: *mut JrtObjectHeader) {
    // SAFETY: A new `Reference`, a live referent and the static table.
    unsafe { jrt_reference_init(reference, referent, &JRT_REFERENCE_PATHS) };
}

fn get(reference: *mut JrtObjectHeader) -> *mut JrtObjectHeader {
    // SAFETY: A live `Reference`.
    unsafe { jrt_reference_get(reference) }
}

fn slot_state(obj: *mut JrtObjectHeader) -> u8 {
    // SAFETY: A payload of this heap, in a slab that stays.
    unsafe { (*payload_to_header(obj)).state }
}

fn lists() -> (usize, usize) {
    with_gc(|s| (s.references.registered.len(), s.references.pending.len()))
}

/// A registered reference with a new referent nothing else holds, and `queue` or none.
fn weak(meta: &ClassMeta, queue: *mut JrtObjectHeader) -> *mut JrtObjectHeader {
    with_gc_roots([queue, ptr::null_mut(), ptr::null_mut()], |roots| {
        let reference = alloc(meta);
        roots.set(1, reference);
        store(reference, REFERENCE_QUEUE_OFFSET, queue);
        let referent = alloc(&NODE);
        roots.set(2, referent);
        init(reference, referent);
        reference
    })
}

#[test]
fn a_cleared_reference_with_a_queue_is_pending_and_a_reachable_referent_is_kept() {
    let _heap = Heap::new(0);
    let roots = Roots::<5>::new();
    let queue = alloc(&NODE);
    roots.set(0, queue);
    let dead = weak(&REFERENCE, queue);
    roots.set(1, dead);
    let unqueued = weak(&REFERENCE, ptr::null_mut());
    roots.set(2, unqueued);
    let kept = weak(&REFERENCE, queue);
    roots.set(3, kept);
    let target = get(kept);
    roots.set(4, target);

    collect_now();

    assert!(get(dead).is_null() && get(unqueued).is_null());
    assert_eq!(get(kept), target);
    assert_eq!(lists(), (1, 1));
    assert_eq!(jrt_reference_take_pending(), dead);
    assert!(jrt_reference_take_pending().is_null());
}

#[test]
fn a_dead_or_cleared_reference_leaves_the_list_and_is_never_pending() {
    let _heap = Heap::new(0);
    let roots = Roots::<2>::new();
    let queue = alloc(&NODE);
    roots.set(0, queue);
    weak(&REFERENCE, queue);
    let cleared = weak(&REFERENCE, queue);
    roots.set(1, cleared);
    // SAFETY: A live `Reference`.
    unsafe { jrt_reference_clear(cleared) };

    collect_now();

    assert_eq!(lists(), (0, 0));
}

/// Stress mode collects inside the registration, when neither object is in any stack map.
#[test]
fn a_collection_during_registration_frees_neither_object() {
    let _heap = Heap::new(0);
    let reference = alloc(&REFERENCE);
    let referent = alloc(&NODE);
    set_stress_interval(1);
    init(reference, referent);
    assert_eq!(slot_state(reference), SLOT_UNMARKED);
    assert_eq!(slot_state(referent), SLOT_UNMARKED);
    assert_eq!(get(reference), referent);
    let roots = Roots::<1>::new();
    roots.set(0, reference);
    // The registration took effect, so the next collection clears the reference.
    collect_now();
    assert!(get(reference).is_null());
    assert_eq!(slot_state(referent), SLOT_FREE);
}

#[test]
fn a_null_referent_is_not_registered() {
    let _heap = Heap::new(1);
    let roots = Roots::<1>::new();
    let reference = alloc(&REFERENCE);
    roots.set(0, reference);
    init(reference, ptr::null_mut());
    assert_eq!(lists(), (0, 0));
}

#[test]
fn a_registration_the_allocator_refuses_stores_nothing_and_throws() {
    static THROWABLE: ClassMeta = meta(
        "java/lang/Throwable",
        (THROWABLE_CAUSE_SET_OFFSET + 8) as u32,
        &[8, 16],
        ptr::null(),
    );
    static OOM: ClassMeta = meta(
        "java/lang/OutOfMemoryError",
        (THROWABLE_CAUSE_SET_OFFSET + 8) as u32,
        &[8, 16],
        &raw const THROWABLE,
    );
    let _heap = Heap::new(0);
    set_runtime_class_metas(RuntimeClassMetas {
        oom: &raw const OOM,
        string: &raw const TEST_STRING_META,
        ..RuntimeClassMetas::new_const()
    });
    // As a program's start does, so that the error itself can be made.
    arm_cushion();
    let roots = Roots::<2>::new();
    let reference = alloc(&REFERENCE);
    roots.set(0, reference);
    let referent = alloc(&NODE);
    roots.set(1, referent);
    let before = with_gc(|s| s.collections);

    refusing(|| init(reference, referent));

    assert!(!get_pending_exception().is_null());
    assert!(with_gc(|s| s.collections) > before);
    assert!(get(reference).is_null());
    assert_eq!(lists(), (0, 0));
}

/// Undrained entries and new registrations that all die need room for both.
/// The pending list has a place for every reference one collection could add.
fn assert_room() {
    with_gc(|s| {
        let lists = &s.references;
        assert!(lists.pending.capacity() >= lists.pending.len() + lists.registered.len());
    });
}

#[test]
fn a_collection_never_needs_room_for_the_pending_list() {
    let _heap = Heap::new(0);
    let n = if cfg!(miri) { 12 } else { 300 };
    let roots = Roots::<2>::new();
    let queue = alloc(&NODE);
    roots.set(0, queue);
    // A chain through the `Holder`s' own fields keeps the references.
    let add = |count: usize| {
        for _ in 0..count {
            let reference = weak(&HOLDER, queue);
            store(reference, 24, roots.get(1));
            roots.set(1, reference);
        }
    };
    add(n);
    assert_room();
    refusing(collect_now);
    assert_eq!(lists(), (0, n));
    add(n);
    assert_room();
    refusing(collect_now);
    assert_eq!(lists(), (0, 2 * n));

    // Draining and dropping lets the lists shrink, and the room still holds afterwards.
    while !jrt_reference_take_pending().is_null() {}
    roots.set(1, ptr::null_mut());
    collect_now();
    assert!(with_gc(|s| s.references.pending.capacity()) <= 4 * LIST_KEPT);
    add(n);
    assert_room();
    refusing(collect_now);
    assert_eq!(lists(), (0, n));
}

#[test]
fn a_pending_reference_nothing_can_poll_is_dropped() {
    let _heap = Heap::new(0);
    let roots = Roots::<2>::new();
    let queue = alloc(&NODE);
    roots.set(0, queue);
    let reference = weak(&REFERENCE, queue);
    roots.set(1, reference);
    collect_now();
    assert_eq!(lists(), (0, 1));

    // The reference and its queue are both unreachable now.
    roots.set(0, ptr::null_mut());
    roots.set(1, ptr::null_mut());
    collect_now();

    assert_eq!(lists(), (0, 0));
    assert_eq!(slot_state(reference), SLOT_FREE);
    assert_eq!(slot_state(queue), SLOT_FREE);
}

/// A pending reference reachable only through its queue stays, with what it holds: here another
/// queue, which keeps a second pending reference, and the referent of a third reference, which
/// must therefore not be cleared. The second lies before the first in the list, so it takes a
/// second pass, and the refusing allocator makes each pass rescan.
#[test]
fn a_pending_reference_is_kept_for_its_queue_along_with_what_it_holds() {
    let _heap = Heap::new(0);
    let roots = Roots::<6>::new();
    let first_queue = alloc(&NODE);
    roots.set(0, first_queue);
    let second_queue = alloc(&NODE);
    roots.set(1, second_queue);
    let second = weak(&REFERENCE, second_queue);
    roots.set(2, second);
    let first = weak(&HOLDER, first_queue);
    roots.set(3, first);
    collect_now();
    assert_eq!(lists(), (0, 2));
    // Put `second` ahead of `first`, whichever order the collection gave them.
    with_gc(|s| s.references.pending = vec_with_room([second, first]));

    let third = weak(&REFERENCE, ptr::null_mut());
    roots.set(4, third);
    let held = get(third);
    roots.set(5, held);
    // `first` holds a pair: the third's referent and the second queue.
    let pair = alloc(&HOLDER);
    store(pair, 16, second_queue);
    store(pair, 24, held);
    store(first, 24, pair);
    roots.set(5, ptr::null_mut());
    // Only the first queue is a root now.
    for i in 1..4 {
        roots.set(i, ptr::null_mut());
    }
    with_gc(|s| s.mark_stack = Vec::new());

    refusing(collect_now);

    assert_eq!(lists(), (1, 2));
    assert_eq!(get(third), held);
    assert_eq!(slot_state(second_queue), SLOT_UNMARKED);
    assert_eq!(slot_state(second), SLOT_UNMARKED);
}

/// `entries` in a list with the room the registered references need.
fn vec_with_room<const N: usize>(entries: [*mut JrtObjectHeader; N]) -> Vec<*mut JrtObjectHeader> {
    let mut list = Vec::with_capacity(N + 8);
    list.extend_from_slice(&entries);
    list
}

#[test]
fn a_reset_forgets_the_table_and_both_lists() {
    let _heap = Heap::new(0);
    let roots = Roots::<2>::new();
    let queue = alloc(&NODE);
    roots.set(0, queue);
    let cleared = weak(&REFERENCE, queue);
    roots.set(1, cleared);
    collect_now();
    weak(&REFERENCE, queue);
    assert_eq!(lists(), (1, 1));

    reset_runtime();

    assert_eq!(lists(), (0, 0));
    assert!(with_gc(|s| s.references.paths.is_none()));
    collect_now();
}

/// The referent is reached only once the rescan has traced what a refused push left out.
#[test]
fn processing_waits_for_the_rescan_of_refused_pushes() {
    let _heap = Heap::new(0);
    let roots = Roots::<2>::new();
    let holder = alloc(&NODE);
    roots.set(0, holder);
    let reference = weak(&REFERENCE, ptr::null_mut());
    roots.set(1, reference);
    let referent = get(reference);
    store(holder, 8, referent);
    with_gc(|s| s.mark_stack = Vec::new());

    refusing(collect_now);

    assert_eq!(get(reference), referent);
}

#[test]
fn both_reference_lists_reduce_the_room_for_backing() {
    for registered in [true, false] {
        let mut state = GcState::new_const();
        let list = if registered {
            &mut state.references.registered
        } else {
            &mut state.references.pending
        };
        list.reserve_exact(73);
        let bytes = list.capacity() * size_of::<*mut JrtObjectHeader>();
        state.heap_max = bytes + 4096;
        state.sample_tables();
        assert_eq!(state.table_bytes, bytes);
        assert!(state.may_acquire(4096));
        assert!(!state.may_acquire(4097));
    }
}
