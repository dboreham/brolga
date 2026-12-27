//! `java.lang.ref`: the registered references, what a collection does with them, and the entry
//! points `Reference` calls.
//!
//! The rule is that a referent left unmarked by marking has its reference cleared before its
//! slot is reused. `referent` is not among a class's reference offsets, so marking never follows
//! it. Compiled code never loads or stores it, so an address it holds reaches a program only
//! through [`jrt_reference_get`], whose result the stack maps root.

use super::*;
use crate::{runtime_writes::write_field, throw_guard::enter_runtime_entry};

/// The fields `java.lang.ref.Reference` declares, which the compiler's layout must match.
#[repr(C)]
struct JrtReferenceHeader {
    class_meta: *const ClassMeta,
    /// Not traced. Only the runtime reads or writes it.
    referent: *mut JrtObjectHeader,
    /// Traced. The `ReferenceQueue` the reference is registered with, or null; while the
    /// reference waits in its queue, what Java code links it with.
    queue: *mut JrtObjectHeader,
}

pub const REFERENCE_REFERENT_OFFSET: usize = offset_of!(JrtReferenceHeader, referent);
pub const REFERENCE_QUEUE_OFFSET: usize = offset_of!(JrtReferenceHeader, queue);

/// The entries a list keeps room for however few it holds.
const LIST_KEPT: usize = if cfg!(test) { 4 } else { 64 };

/// The collector's lists. Neither is a root by itself; their capacity counts as heap storage.
///
/// `pending.capacity() >= pending.len() + registered.len()` always holds, so that a collection
/// moves references from one to the other without asking the allocator for memory.
pub(super) struct References {
    /// Set by the first registration.
    pub(super) paths: Option<&'static ReferencePaths>,
    /// Constructed references whose referent was not null when they were last looked at.
    registered: Vec<*mut JrtObjectHeader>,
    /// References a collection cleared, waiting for Java code to move them to their queues.
    pending: Vec<*mut JrtObjectHeader>,
}

impl References {
    pub(super) const fn new() -> Self {
        Self {
            paths: None,
            registered: Vec::new(),
            pending: Vec::new(),
        }
    }
}

impl References {
    pub(super) fn storage_bytes(&self) -> usize {
        (self.registered.capacity() + self.pending.capacity()) * size_of::<*mut JrtObjectHeader>()
    }

    pub(super) fn trim(&mut self) {
        let registered = self.registered.len();
        let pending = self.pending.len() + registered;
        super::heap_limit::trim_vector(&mut self.registered, registered);
        super::heap_limit::trim_vector(&mut self.pending, pending);
    }

    /// Every reference either list holds.
    pub(super) fn listed(&self) -> impl Iterator<Item = &*mut JrtObjectHeader> {
        self.registered.iter().chain(&self.pending)
    }
}

/// What a collection does in a program that constructs references.
#[repr(C)]
pub struct ReferencePaths {
    pub(super) process: fn(&mut GcState, &mut Worklist, &mut usize),
}

/// Only compiled code that registers a reference names this table, so in any other program the
/// linker drops it and the code it points to. The runtime never names it, because the optimizer
/// would then turn the collector's call into a direct one and keep that code in every program.
#[unsafe(no_mangle)]
pub static JRT_REFERENCE_PATHS: ReferencePaths = ReferencePaths { process };

/// Runs after marking has finished and before anything is swept, with the program stopped. It
/// allocates nothing it cannot do without and calls no Java code.
fn process(state: &mut GcState, worklist: &mut Worklist, peak: &mut usize) {
    let mut pending = std::mem::take(&mut state.references.pending);
    assert!(
        pending.capacity() - pending.len() >= state.references.registered.len(),
        "every registered reference has room to be pending"
    );
    // Marking what is pending can mark referents, so it comes before any reference is cleared.
    keep_pending(state, &mut pending, worklist, peak);
    let registered = &mut state.references.registered;
    registered.retain(|&reference| {
        if !is_marked(reference) {
            return false;
        }
        // SAFETY: A marked entry is a live `Reference`.
        let (referent, queue) = unsafe { fields(reference) };
        if referent.is_null() {
            return false;
        }
        if is_marked(referent) {
            return true;
        }
        // SAFETY: A live `Reference` holds `referent` at this offset.
        unsafe {
            write_field::<*mut JrtObjectHeader>(
                reference,
                REFERENCE_REFERENT_OFFSET,
                ptr::null_mut(),
            );
        }
        if !queue.is_null() {
            assert!(pending.len() < pending.capacity(), "pending has room");
            pending.push(reference);
        }
        false
    });
    let needed = pending.len() + registered.len();
    cut(registered, registered.len());
    cut(&mut pending, needed);
    state.references.pending = pending;
}

/// Keeps the pending references that are reachable or whose queue is, and marks them. The others
/// can never be polled, so they go: a queue dropped with its references does not keep them.
///
/// Each pass but the last keeps at least one more, so there are at most as many passes as
/// pending references.
fn keep_pending(
    state: &GcState,
    pending: &mut Vec<*mut JrtObjectHeader>,
    worklist: &mut Worklist,
    peak: &mut usize,
) {
    let mut kept = 0;
    loop {
        let before = kept;
        for i in before..pending.len() {
            let reference = pending[i];
            // SAFETY: Every pending reference was marked by the collection that last looked at
            // the list, so it has not been swept.
            let (_, queue) = unsafe { fields(reference) };
            assert!(!queue.is_null(), "a pending reference has a queue");
            if is_marked(reference) || is_marked(queue) {
                mark_object(reference, worklist);
                pending.swap(kept, i);
                kept += 1;
            }
        }
        if kept == before {
            break;
        }
        worklist.drain(peak);
        trace_overflowed(state, worklist, peak);
    }
    pending.truncate(kept);
}

/// Gives back a list's room after it has emptied out, keeping at least `needed` places. A smaller
/// list the allocator refuses leaves the larger one in place.
fn cut(list: &mut Vec<*mut JrtObjectHeader>, needed: usize) {
    let kept = needed.saturating_mul(2).max(LIST_KEPT);
    if list.capacity() / 2 > kept {
        let mut smaller = Vec::new();
        if smaller.try_reserve_exact(kept).is_ok() {
            smaller.extend_from_slice(list);
            *list = smaller;
        }
    }
}

/// Whether marking reached `obj`.
fn is_marked(obj: *mut JrtObjectHeader) -> bool {
    // SAFETY: `obj` is a payload of this heap, which has a header whatever its state.
    match unsafe { (*payload_to_header(obj)).state } {
        SLOT_MARKED => true,
        SLOT_UNMARKED => false,
        state => panic!("a reference holds a corrupted or swept object (state={state:#x})"),
    }
}

/// The referent and queue fields of `reference`.
///
/// # Safety
/// `reference` must be a live `Reference`.
pub(super) unsafe fn fields(
    reference: *mut JrtObjectHeader,
) -> (*mut JrtObjectHeader, *mut JrtObjectHeader) {
    // SAFETY: The caller gives a live `Reference`, whose layout this struct is.
    unsafe {
        let reference = reference.cast::<JrtReferenceHeader>();
        ((*reference).referent, (*reference).queue)
    }
}

/// Makes room for one more registered reference, or says the allocator refused.
fn reserve() -> bool {
    with_gc(|state| {
        let References {
            registered,
            pending,
            ..
        } = &mut state.references;
        registered.try_reserve(1).is_ok() && pending.try_reserve(registered.len() + 1).is_ok()
    })
}

pub(crate) fn stressed() -> bool {
    with_gc(|state| *state.stress_interval.get_or_insert_with(read_gc_stress_env) > 0)
}

/// Gives `reference` its referent and registers it with the collector. Either both happen or,
/// with `OutOfMemoryError` pending, neither does.
///
/// # Safety
/// `reference` must be a live `Reference` whose `referent` is null, `referent` null or a live
/// object, and `paths` [`JRT_REFERENCE_PATHS`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_reference_init(
    reference: *mut JrtObjectHeader,
    referent: *mut JrtObjectHeader,
    paths: *const ReferencePaths,
) {
    let _entry = enter_runtime_entry!(jrt_reference_init);
    if referent.is_null() {
        return;
    }
    // SAFETY: The caller passes the static table.
    let paths: &'static ReferencePaths = unsafe { &*paths };
    // The caller may not use either object again, so no stack map need hold them.
    with_gc_roots([reference, referent], |_| {
        // Only this part may collect or throw. Stress mode collects here too, since no
        // allocation on the managed heap would.
        if stressed() {
            collect_now();
        }
        if !reserve() {
            collect_now();
            if !reserve() {
                throw_out_of_memory();
                return;
            }
        }
        // Nothing from here on allocates, so no collection sees the referent stored and the
        // reference unregistered, or the other way round.
        with_gc(|state| {
            // SAFETY: A live `Reference` holds `referent` at this offset.
            unsafe { write_field(reference, REFERENCE_REFERENT_OFFSET, referent) };
            state.references.paths = Some(paths);
            state.references.registered.push(reference);
        });
    });
}

/// `Reference.get()`.
///
/// # Safety
/// `reference` must be a live `Reference`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_reference_get(
    reference: *mut JrtObjectHeader,
) -> *mut JrtObjectHeader {
    // SAFETY: The caller gives a live `Reference`.
    let (referent, _) = unsafe { fields(reference) };
    if !referent.is_null() && stressed() {
        // SAFETY: `referent` is a payload of this heap.
        let state = unsafe { (*payload_to_header(referent)).state };
        assert!(state != SLOT_FREE, "a reference holds a freed object");
    }
    referent
}

/// `Reference.refersTo(obj)`, which hands `obj`'s referent to no one.
///
/// # Safety
/// `reference` must be a live `Reference`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_reference_refers_to(
    reference: *mut JrtObjectHeader,
    obj: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller gives a live `Reference`.
    let (referent, _) = unsafe { fields(reference) };
    i32::from(referent == obj)
}

/// Sets `reference`'s referent to null. A collection drops the reference from its list.
///
/// # Safety
/// `reference` must be a live `Reference`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_reference_clear(reference: *mut JrtObjectHeader) {
    // SAFETY: A live `Reference` holds `referent` at this offset.
    unsafe {
        write_field::<*mut JrtObjectHeader>(reference, REFERENCE_REFERENT_OFFSET, ptr::null_mut());
    }
}

/// Takes one reference a collection cleared, for the caller to add to its queue, or null.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_reference_take_pending() -> *mut JrtObjectHeader {
    with_gc(|state| state.references.pending.pop().unwrap_or(ptr::null_mut()))
}

/// Whether references a collection cleared still wait to be moved to their queues.
pub(crate) fn has_cleared_references() -> bool {
    with_gc(|state| !state.references.pending.is_empty())
}

/// Whether a collection could clear a reference.
pub(crate) fn has_registered_references() -> bool {
    with_gc(|state| !state.references.registered.is_empty())
}

/// How many collections have run and how many bytes are live, which differ from an earlier pair
/// once something has been allocated or collected since.
pub(crate) fn heap_mark() -> (usize, usize) {
    with_gc(|state| {
        (
            state.collections,
            JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed),
        )
    })
}

/// A collection for a waiting `ReferenceQueue.remove`, while something else will wake a thread,
/// waits for this part of the live bytes to be allocated, and at least [`REST_MINIMUM`].
const REST_SHARE: usize = 4;
const REST_MINIMUM: usize = 1 << 18;

/// Whether enough has been allocated since the last collection for such a collection to pay.
pub(crate) fn rest_collection_pays() -> bool {
    with_gc(|state| {
        let allocated = JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed) - state.live_after;
        allocated >= (state.live_after / REST_SHARE).max(REST_MINIMUM)
    })
}

/// `Reference.reachabilityFence(obj)`: a call compiled code cannot see into, so `obj` is live at
/// every safepoint before it.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_reachability_fence(_obj: *mut JrtObjectHeader) {}

#[cfg(test)]
mod tests;
