//! The array records of `java.lang.reflect.Array.newInstance`, which can make an array of a
//! class that no code creates an array of.
//!
//! A program that calls it passes the records it was compiled with. An array class has one
//! record, so a component that has one there gets that one, and any other gets a record built
//! once. Array casts and `instanceof` follow `component_meta`, and a store compares an element
//! with the component's interval, so a built record passes the same tests as an emitted one.

use std::{
    alloc::{Layout, alloc, dealloc},
    collections::HashMap,
    ptr::{self, NonNull},
    sync::{Mutex, OnceLock, PoisonError},
};

use crate::{
    CLASS_CLASS_META,
    gc::{
        CLASS_FLAG_ARRAY, CLASS_FLAG_INTERFACE, CLASS_FLAG_REF_ARRAY, ClassMeta, ITABLE_HOLE,
        JrtClassHeader, JrtObjectHeader, add_class_object, jrt_alloc_array, throw_out_of_memory,
    },
    throw_guard::enter_runtime_entry,
};

/// The head of the table of a program's array records. `count` pointers to them follow.
#[repr(C)]
pub struct ArrayRecords {
    pub count: usize,
}

/// The id of the first record built at run time. Class and array ids count up from the low end,
/// so no class test but `Object`'s accepts an id from here on.
const FIRST_BUILT_ID: u32 = 1 << 31;

/// One past the last id of a built record: the lowest value that means something else, below
/// the `u32::MAX` of an interface's element interval.
const END_BUILT_ID: u32 = ITABLE_HOLE;

/// The array records of the running program.
struct Records {
    /// By the address of the component's record.
    by_component: HashMap<usize, *const ClassMeta>,
    /// An emitted record, whose method tables every array shares.
    template: *const ClassMeta,
    /// The records built at run time, which live until the next [`reset`].
    built: Vec<Built>,
    next_id: u32,
}

// SAFETY: The records are not written once published, and the lock orders access to them.
unsafe impl Send for Records {}

/// A built record and, after it in the same allocation, its name.
struct Built(NonNull<ClassMeta>);

impl Built {
    fn layout(name_len: usize) -> Option<Layout> {
        let size = size_of::<ClassMeta>().checked_add(name_len)?;
        Layout::from_size_align(size, align_of::<ClassMeta>()).ok()
    }
}

impl Drop for Built {
    fn drop(&mut self) {
        // SAFETY: The record was written when it was made.
        let name_len = unsafe { self.0.as_ref() }.name_len;
        if let Some(layout) = Self::layout(name_len) {
            // SAFETY: `build` allocated the record with this layout.
            unsafe { dealloc(self.0.as_ptr().cast(), layout) };
        }
    }
}

static RECORDS: Mutex<Option<Records>> = Mutex::new(None);

/// Set by the first program that makes an array here, so that [`reset`] links nothing else into
/// one that makes none.
static RELEASE: OnceLock<fn()> = OnceLock::new();

/// Frees the built records and forgets the program's. Called once its objects are gone.
pub(crate) fn reset() {
    if let Some(release) = RELEASE.get() {
        release();
    }
}

fn release() {
    drop(
        RECORDS
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .take(),
    );
}

/// The reference array records of `table`, by component.
///
/// # Safety
/// `table` must be followed by `count` pointers to static array records.
unsafe fn emitted(table: *const ArrayRecords) -> Option<Records> {
    // SAFETY: The caller guarantees the count and the pointers after it.
    let entries = unsafe {
        std::slice::from_raw_parts(table.add(1).cast::<*const ClassMeta>(), (*table).count)
    };
    let mut by_component = HashMap::new();
    by_component.try_reserve(entries.len()).ok()?;
    for &meta in entries {
        // SAFETY: Each entry is a valid array record.
        let component = unsafe { (*meta).component_meta };
        if !component.is_null() {
            by_component.insert(component.addr(), meta);
        }
    }
    Some(Records {
        by_component,
        template: *entries.first()?,
        built: Vec::new(),
        next_id: FIRST_BUILT_ID,
    })
}

/// Builds the record of the arrays of `component`, or `None` without memory for it.
///
/// # Safety
/// `component` must be a record of a class, interface or array, and `template` an array record.
unsafe fn build(component: *const ClassMeta, template: *const ClassMeta, id: u32) -> Option<Built> {
    // SAFETY: Both records are valid.
    let (flags, template) = unsafe { ((*component).flags, &*template) };
    // SAFETY: A record's name lasts as long as the record.
    let element =
        unsafe { std::slice::from_raw_parts((*component).name_ptr, (*component).name_len) };
    let (open, close): (&[u8], &[u8]) = if flags & CLASS_FLAG_ARRAY != 0 {
        (b"[", b"")
    } else {
        (b"[L", b";")
    };
    let name_len = open.len() + element.len() + close.len();
    // No class interval holds an interface's id, so every store into its arrays is checked by
    // the runtime.
    let (elem_euler_in, elem_euler_out) = if flags & CLASS_FLAG_INTERFACE != 0 {
        (u32::MAX, u32::MAX)
    } else {
        // SAFETY: As above.
        unsafe { ((*component).euler_in, (*component).euler_out) }
    };
    // SAFETY: The layout has a size.
    let record = NonNull::new(unsafe { alloc(Built::layout(name_len)?) })?.cast::<ClassMeta>();
    // SAFETY: `name_len` bytes follow the record in its allocation.
    let name = unsafe { record.add(1) }.cast::<u8>().as_ptr();
    let mut at = 0;
    for part in [open, element, close] {
        // SAFETY: The three parts add up to `name_len`.
        unsafe { ptr::copy_nonoverlapping(part.as_ptr(), name.add(at), part.len()) };
        at += part.len();
    }
    // SAFETY: The allocation starts with room for a `ClassMeta`.
    unsafe {
        record.write(ClassMeta {
            name_ptr: name,
            name_len,
            instance_size: 0,
            flags: CLASS_FLAG_ARRAY | CLASS_FLAG_REF_ARRAY,
            elem_size: size_of::<*const JrtObjectHeader>() as u32,
            ref_field_count: 0,
            ref_offsets: ptr::null(),
            super_meta: ptr::null(),
            vtable_len: template.vtable_len,
            itable_len: template.itable_len,
            vtable: template.vtable,
            itable: template.itable,
            euler_in: id,
            euler_out: id,
            component_meta: component,
            elem_euler_in,
            elem_euler_out,
        });
    }
    Some(Built(record))
}

/// The record of the arrays of `component`, or `None` without memory or an id for it.
///
/// A record built here has its `Class` object already, so that nothing asked of it later has to
/// allocate one.
///
/// # Safety
/// As for [`emitted`] and [`build`].
unsafe fn record_of(
    component: *const ClassMeta,
    table: *const ArrayRecords,
) -> Option<*const ClassMeta> {
    // No step here panics: a panic's source location would be linked into programs that make no
    // array this way.
    RELEASE.get_or_init(|| release);
    let mut held = RECORDS.lock().unwrap_or_else(PoisonError::into_inner);
    let records = match &mut *held {
        Some(records) => records,
        // SAFETY: The caller's guarantee is `emitted`'s.
        none => none.insert(unsafe { emitted(table) }?),
    };
    if let Some(&record) = records.by_component.get(&component.addr()) {
        return Some(record);
    }
    if records.next_id >= END_BUILT_ID {
        return None;
    }
    records.by_component.try_reserve(1).ok()?;
    records.built.try_reserve(1).ok()?;
    // SAFETY: The caller guarantees `component`, and the template is an emitted array record.
    let built = unsafe { build(component, records.template, records.next_id) }?;
    let record = built.0.as_ptr().cast_const();
    if !add_class_object(CLASS_CLASS_META.get(), record) {
        return None;
    }
    records.next_id += 1;
    records.built.push(built);
    records.by_component.insert(component.addr(), record);
    Some(record)
}

/// Makes the next built record take `id`.
#[cfg(test)]
pub(crate) fn set_next_id(id: u32) {
    let mut held = RECORDS.lock().unwrap_or_else(PoisonError::into_inner);
    held.as_mut().expect("a record was asked for").next_id = id;
}

/// Whether any program's records are held.
#[cfg(test)]
pub(crate) fn holds_records() -> bool {
    RECORDS
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
        .is_some()
}

/// A new array of `length` elements of the reference type that the `Class` object `component`
/// stands for. The caller has checked the length and that the arrays have at most 255
/// dimensions.
///
/// # Safety
/// `component` must point to the `Class` object of a class, interface or array, and `table` be
/// the program's table of array records.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_reflect_new_array(
    component: *const JrtObjectHeader,
    length: i32,
    table: *const ArrayRecords,
) -> *mut JrtObjectHeader {
    let _entry = enter_runtime_entry!(jrt_reflect_new_array);
    // SAFETY: `component` is a `Class` object, whose record lasts as long as the program, and
    // `table` is the program's. The lock is released before the array's allocation.
    let record = unsafe { record_of((*component.cast::<JrtClassHeader>()).target_meta, table) };
    let Some(record) = record else {
        throw_out_of_memory();
        return ptr::null_mut();
    };
    // SAFETY: The record is a valid array record.
    unsafe { jrt_alloc_array(record, length) }
}
