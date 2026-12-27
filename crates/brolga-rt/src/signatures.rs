//! The generic signatures of a program's classes.
//!
//! The table is four `u32`: what `Class`'s record would hold in `elem_size`, the number of classes
//! the records refer to, and where in the table the message for a missing entry starts and its
//! length. Then those classes' records' addresses, the signature records and the message. The
//! program's `main` registers it before any Java code runs, and only when the program asks for a
//! generic type.

use std::sync::atomic::{AtomicPtr, Ordering};

use crate::gc::{ClassMeta, JrtClassHeader, JrtObjectHeader};
use crate::{CLASS_CLASS_META, get_or_alloc_class_object};

static TABLE: AtomicPtr<u8> = AtomicPtr::new(std::ptr::null_mut());

/// Records the signature table. Called once from `main`.
///
/// # Safety
/// `table` must point to a table laid out as the module documentation describes, aligned to 8,
/// which lives as long as the program.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_register_signatures(table: *const u8) {
    TABLE.store(table.cast_mut(), Ordering::Relaxed);
}

/// Resets the table between JIT runs, whose tables are freed with their module.
pub(crate) fn reset() {
    TABLE.store(std::ptr::null_mut(), Ordering::Relaxed);
}

// No function here panics by way of the standard library: a panic's message and place would be
// linked into programs that carry no table.

/// The registered table: `Class`'s record, the referenced classes' records and the signature
/// records. Aborts if there is none.
///
/// # Safety
/// The registered table is laid out as the module documentation says.
unsafe fn table() -> (u32, *const *const ClassMeta, *const u8) {
    let table = TABLE.load(Ordering::Relaxed);
    if table.is_null() {
        std::process::abort();
    }
    // SAFETY: A registered table has this layout and outlives the program.
    unsafe {
        let [class, count] = *table.cast::<[u32; 2]>();
        let classes = table.add(16).cast::<*const ClassMeta>();
        let records = table.add(16 + 8 * count as usize);
        (class, classes, records)
    }
}

/// Ends the program with the message the table holds for a class it has no entry for.
///
/// # Safety
/// A table must be registered.
unsafe fn missing_entry() -> ! {
    let table = TABLE.load(Ordering::Relaxed);
    // SAFETY: The header's third word is where the message starts, and its fourth the length.
    unsafe {
        let [_, _, at, length] = *table.cast::<[u32; 4]>();
        libc::write(2, table.add(at as usize).cast(), length as usize);
    }
    std::process::abort()
}

/// Where the record of the class `cls` stands for starts, or -1 if it has no signature and no
/// interface. Ends the program for a class the compiler left out of the table.
///
/// # Safety
/// `cls` must be a live `Class` object for a class that is neither an array, a primitive type,
/// `Object` nor `Record`, in a program that registered a table.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_signature_record(cls: *const JrtObjectHeader) -> i32 {
    // SAFETY: `cls` is a `Class` object, whose record is static.
    let meta = unsafe { (*cls.cast::<JrtClassHeader>()).target_meta };
    let record = if meta == CLASS_CLASS_META.get() {
        // SAFETY: The caller's program registered a table.
        unsafe { table() }.0
    } else {
        // SAFETY: A `Class` object's target is a static record.
        unsafe { (*meta).elem_size }
    };
    if record == 0 {
        // SAFETY: The caller's program registered a table.
        unsafe { missing_entry() };
    }
    record.cast_signed().wrapping_sub(2)
}

/// Byte `at` of the records.
///
/// # Safety
/// `at` must be inside the records of the registered table.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_signature_byte(at: i32) -> i32 {
    // SAFETY: Java reads inside a record from the offset it was given.
    i32::from(unsafe { *table().2.offset(at as isize) })
}

/// The class object for reference `index` of the records.
///
/// # Safety
/// `index` must be a reference the registered table has.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_signature_class(index: i32) -> *mut JrtObjectHeader {
    let _entry = crate::enter_runtime_entry!(jrt_signature_class);
    // SAFETY: Java passes a reference of a record, which the table holds.
    let meta = unsafe { *table().1.add(index as usize) };
    get_or_alloc_class_object(CLASS_CLASS_META.get(), meta)
}
