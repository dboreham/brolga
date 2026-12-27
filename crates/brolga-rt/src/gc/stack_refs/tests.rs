use std::hint::black_box;

use super::*;

static NAME: &[u8] = b"Holder";
static OFFSETS: [u32; 1] = [8];

const fn meta(flags: u32, instance_size: u32, ref_field_count: u32) -> ClassMeta {
    ClassMeta {
        name_ptr: NAME.as_ptr(),
        name_len: NAME.len(),
        instance_size,
        flags,
        elem_size: 8,
        ref_field_count,
        ref_offsets: OFFSETS.as_ptr(),
        super_meta: ptr::null(),
        vtable_len: 0,
        itable_len: 0,
        vtable: ptr::null(),
        itable: ptr::null(),
        euler_in: 0,
        euler_out: 0,
        component_meta: ptr::null(),
        elem_euler_in: 0,
        elem_euler_out: 0,
    }
}

static HOLDER: ClassMeta = meta(0, 16, 1);
static PLAIN: ClassMeta = meta(0, 16, 0);
static ARRAY: ClassMeta = meta(CLASS_FLAG_ARRAY | CLASS_FLAG_REF_ARRAY, 0, 0);

/// An object as compiled code lays one out in a frame.
#[repr(C, align(8))]
struct FrameObject {
    header: u64,
    class_meta: *const ClassMeta,
    value: u64,
}

impl FrameObject {
    fn new() -> Self {
        Self {
            header: FRAME_HEADER_WORD,
            class_meta: &PLAIN,
            value: 7,
        }
    }

    fn reference(&mut self) -> *mut JrtObjectHeader {
        (&raw mut self.class_meta).cast()
    }
}

/// Runs `test` on an empty heap that checks at every collection.
fn stressed(test: impl FnOnce()) {
    let _guard = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    reset_runtime();
    set_stress_interval(1);
    // SAFETY: The table is the one for a program without tasks.
    unsafe { jrt_arm_stack_check(&JRT_STACK_CHECK) };
    test();
}

/// Keeps `obj` in a field of a new heap object, or in an element of a new array.
fn keep_in(meta: &'static ClassMeta, obj: *mut JrtObjectHeader) {
    // SAFETY: Both records are valid, and the offsets lie inside what they allocate.
    unsafe {
        let (holder, offset) = if meta.flags & CLASS_FLAG_ARRAY != 0 {
            (jrt_alloc_array(meta, 2), ARRAY_PAYLOAD_OFFSET + 8)
        } else {
            (jrt_alloc_object(meta), 8)
        };
        holder
            .cast::<u8>()
            .add(offset)
            .cast::<*mut JrtObjectHeader>()
            .write(obj);
    }
}

#[test]
#[should_panic(expected = "held by the field at offset 8 of a Holder")]
fn a_heap_field_that_points_into_a_stack_is_refused() {
    stressed(|| {
        let mut object = FrameObject::new();
        keep_in(&HOLDER, object.reference());
        collect_now();
        black_box(object.value);
    });
}

#[test]
#[should_panic(expected = "held by element 1 of a Holder")]
fn an_array_element_that_points_into_a_stack_is_refused() {
    stressed(|| {
        let mut object = FrameObject::new();
        keep_in(&ARRAY, object.reference());
        collect_now();
        black_box(object.value);
    });
}

#[test]
#[should_panic(expected = "held by a static field")]
fn a_static_field_that_points_into_a_stack_is_refused() {
    stressed(|| {
        let mut object = FrameObject::new();
        let mut slot = object.reference();
        // SAFETY: The slot outlives every collection before the next reset.
        unsafe { jrt_gc_register_global_root(&raw mut slot) };
        collect_now();
        black_box((object.value, slot));
    });
}

#[test]
#[should_panic(expected = "held by the pending exception")]
fn a_pending_exception_that_points_into_a_stack_is_refused() {
    stressed(|| {
        let mut object = FrameObject::new();
        set_pending_exception(object.reference());
        collect_now();
        black_box(object.value);
    });
}

#[inline(never)]
fn returns_its_frame_object() -> usize {
    let mut object = FrameObject::new();
    black_box(object.reference()).expose_provenance()
}

#[test]
#[cfg_attr(
    jrt_asan,
    ignore = "AddressSanitizer hides the order of Rust frames, which this test builds its case from"
)]
#[should_panic(expected = "a runtime frame outside the call that owns the object")]
fn a_reference_to_an_object_of_a_returned_frame_is_refused() {
    stressed(|| {
        let dangling = ptr::with_exposed_provenance_mut(returns_its_frame_object());
        with_gc_roots([dangling], |_| collect_now());
    });
}

#[inline(never)]
fn collects_below(obj: *mut JrtObjectHeader) {
    with_gc_roots([obj], |_| collect_now());
}

#[test]
fn a_callee_may_hold_its_callers_frame_object() {
    stressed(|| {
        let mut object = FrameObject::new();
        collects_below(object.reference());
        black_box(object.value);
    });
}
