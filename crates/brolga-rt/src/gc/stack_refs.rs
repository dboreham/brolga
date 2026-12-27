//! Under `JRT_GC_STRESS`: nothing the heap or the runtime keeps points into a Java stack, and no
//! frame holds a reference into a frame it called. Both are judged by address alone, because the
//! object may be gone with its frame.

use std::{cell::OnceCell, fmt, ops::Range};

use super::*;

thread_local! {
    /// The running thread's stack, which may cost a system call to find.
    static THREAD_STACK: OnceCell<(usize, usize)> = const { OnceCell::new() };
}

/// Lists the task stacks, as `[low, high)`.
type TaskStacks = fn(&mut dyn FnMut(usize, usize));

/// The check a stress collection runs before it marks.
#[repr(C)]
pub struct StackCheck {
    pub(super) run: fn(&GcState, usize, Option<TaskStacks>),
    /// `None` in a program that starts no task.
    pub(super) task_stacks: Option<TaskStacks>,
}

/// Only a program built with proof checks names one of these tables, so in any other the linker
/// drops the check. The runtime names neither, as with `JRT_REFERENCE_PATHS`.
#[unsafe(no_mangle)]
pub static JRT_STACK_CHECK: StackCheck = StackCheck {
    run: check,
    task_stacks: None,
};

/// [`JRT_STACK_CHECK`] for a program that can start a task.
#[unsafe(no_mangle)]
pub static JRT_TASK_STACK_CHECK: StackCheck = StackCheck {
    run: check,
    task_stacks: Some(crate::tasks::for_each_stack),
};

/// Makes this thread's stress collections run `check`. The synthesized `main` of a program built
/// with proof checks calls this before it allocates.
///
/// # Safety
/// `check` must be [`JRT_STACK_CHECK`] or [`JRT_TASK_STACK_CHECK`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_arm_stack_check(check: *const StackCheck) {
    // SAFETY: The caller gives one of the two static tables.
    with_gc(|state| state.stack_check = unsafe { check.as_ref() });
}

/// Every stack Java code runs on.
struct Stacks {
    /// As `[low, high)`.
    each: Vec<(usize, usize)>,
    /// From the lowest to the highest address of any. Few references of the heap lie in it.
    span: Range<usize>,
}

impl Stacks {
    /// `None` when the allocator refuses the list, which the collector must get by without.
    fn all(task_stacks: Option<TaskStacks>) -> Option<Self> {
        let mut stacks = Vec::new();
        let mut complete = true;
        let mut add = |low, high| {
            complete = complete && stacks.try_reserve(1).is_ok();
            if complete {
                stacks.push((low, high));
            }
        };
        let (low, high) =
            THREAD_STACK.with(|s| *s.get_or_init(crate::limits::running_thread_stack));
        add(low, high);
        if let Some(task_stacks) = task_stacks {
            task_stacks(&mut add);
        }
        let low = stacks.iter().map(|&(low, _)| low).min()?;
        let high = stacks.iter().map(|&(_, high)| high).max()?;
        complete.then_some(Self {
            each: stacks,
            span: low..high,
        })
    }

    /// The stack that holds `address`. The first is the running thread's. Under a very large stack
    /// limit its low end is the end of the mapping below it, which moves up as the C heap grows,
    /// so an address found there is looked up again with the bounds of now.
    fn of(&self, address: usize) -> Option<usize> {
        self.each
            .iter()
            .position(|&(low, high)| (low..high).contains(&address))
            .filter(|&stack| stack != 0 || address >= crate::limits::running_thread_stack().0)
    }

    /// Checks a reference that may outlive every frame. It runs for every reference of the heap at
    /// each collection, so it makes nothing for the message until there is one.
    #[inline]
    fn kept<D: fmt::Display>(&self, obj: *mut JrtObjectHeader, holder: impl FnOnce() -> D) {
        if self.span.contains(&obj.addr()) && self.of(obj.addr()).is_some() {
            refuse(format_args!("{}", holder()));
        }
    }

    /// Checks a reference held at or above `from` on a stack. A frame's object is only reachable
    /// from that frame and the ones it calls, which lie below it.
    fn held(&self, obj: *mut JrtObjectHeader, from: usize, holder: fmt::Arguments<'_>) {
        let Some(stack) = self.of(obj.addr()) else {
            return;
        };
        let holds = self.of(from);
        // AddressSanitizer moves the locals of Rust frames off the stack, which hides their order.
        if cfg!(jrt_asan) && holds.is_none() {
            return;
        }
        if holds != Some(stack) || obj.addr() < from {
            refuse(holder);
        }
    }
}

#[cold]
fn refuse(holder: fmt::Arguments<'_>) -> ! {
    panic!("a reference into a Java stack is held by {holder}");
}

/// Panics on the first reference that breaks the rule. It runs before marking, which would
/// follow such a reference into whatever the stack holds now.
#[cold]
fn check(state: &GcState, entry_fp: usize, task_stacks: Option<TaskStacks>) {
    let Some(stacks) = Stacks::all(task_stacks) else {
        return;
    };
    check_heap(state, &stacks);
    check_runtime(state, &stacks);
    check_frames(state, entry_fp, &stacks);
}

/// The fields and elements of every allocated object, reachable or not.
fn check_heap(state: &GcState, stacks: &Stacks) {
    for_each_object(state, |slot| {
        // SAFETY: The walk gives only headers of carved slots and live large objects, and an
        // allocated one holds an object whose header is written before the next collection.
        unsafe {
            if !matches!((*slot).state, SLOT_UNMARKED | SLOT_MARKED) {
                return;
            }
            let obj = header_to_payload(slot);
            let meta = (*obj).class_meta;
            if meta.is_null() || (*meta).flags & CLASS_FLAG_STRING != 0 {
                return;
            }
            let base = obj.cast::<u8>();
            if (*meta).flags & CLASS_FLAG_REF_ARRAY != 0 {
                let len = (*obj.cast::<JrtArrayHeader>()).length.max(0) as usize;
                let elements = base
                    .add(ARRAY_PAYLOAD_OFFSET)
                    .cast::<*mut JrtObjectHeader>();
                for i in 0..len {
                    stacks.kept(*elements.add(i), || {
                        format!("element {i} of a {}", ClassName(meta))
                    });
                }
            } else if (*meta).flags & CLASS_FLAG_ARRAY == 0 {
                for i in 0..(*meta).ref_field_count as usize {
                    let offset = *(*meta).ref_offsets.add(i) as usize;
                    stacks.kept(*base.add(offset).cast::<*mut JrtObjectHeader>(), || {
                        format!("the field at offset {offset} of a {}", ClassName(meta))
                    });
                }
            }
        }
    });
}

/// Writes the name in a class's record. The walk makes one for each reference it checks, so the
/// text is made only for a message.
struct ClassName(*const ClassMeta);

impl fmt::Display for ClassName {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        // SAFETY: `check_heap` takes the record from a live object, and a record's name is static
        // data of `name_len` bytes.
        let bytes = unsafe { slice::from_raw_parts((*self.0).name_ptr, (*self.0).name_len) };
        f.write_str(&String::from_utf8_lossy(bytes))
    }
}

/// Every place outside the heap and the stacks where the runtime keeps a reference.
fn check_runtime(state: &GcState, stacks: &Stacks) {
    stacks.kept(
        JRT_PENDING_EXCEPTION.load(Ordering::Relaxed),
        || "the pending exception",
    );
    for &slot in &state.global_roots {
        if !slot.is_null() {
            // SAFETY: A registered slot stays valid until `reset_runtime`, which clears the list.
            stacks.kept(unsafe { *slot }, || "a static field");
        }
    }
    for entry in state.interned_strings.iter().flat_map(HashMap::values) {
        stacks.kept(entry.string, || "the table of interned strings");
    }
    for &object in state.class_objects.iter().flat_map(HashMap::values) {
        stacks.kept(object, || "the table of class objects");
    }
    for &reference in state.references.listed() {
        stacks.kept(reference, || "the collector's list of references");
        // SAFETY: A listed reference is a `Reference` that has not been swept.
        let (referent, _) = unsafe { references::fields(reference) };
        stacks.kept(referent, || "the referent of a Reference");
    }
    let stubs = STUB_ROOTS.load(Ordering::Relaxed);
    if !stubs.is_null() {
        // SAFETY: Only `set_stub_roots` stores here, a `StubRoots`.
        let stubs: StubRoots = unsafe { std::mem::transmute(stubs) };
        stubs(&mut |obj| stacks.kept(obj, || "a native stub"));
    }
}

/// The references in the frames and shadow roots of the running stack and every suspended one,
/// and the objects the task scheduler holds.
fn check_frames(state: &GcState, entry_fp: usize, stacks: &Stacks) {
    let frame = |fp: usize, return_address: usize| {
        if let Some((sp, offsets)) = frame_roots(state, fp, return_address) {
            for &offset in offsets {
                // SAFETY: The stack map names a reference slot of this active frame.
                let obj = unsafe { *((sp + offset as usize) as *const *mut JrtObjectHeader) };
                stacks.held(
                    obj,
                    sp,
                    format_args!("a frame outside the call that owns the object"),
                );
            }
        }
        true
    };
    walk_segments(
        state.stack_top_fp,
        entry_fp,
        |top, entry| {
            walk_frames(top, entry, frame);
            true
        },
        |segment| frame(segment.java_fp, segment.return_address),
    );
    check_shadow_roots(state.top_frame, stacks);
    if let Some(tasks) = crate::tasks::cooperative() {
        (tasks.roots)(&mut |root| match root {
            TaskRoot::Stack {
                stack,
                suspended_fp,
            } => {
                walk_frames(stack.stack_top_fp, suspended_fp, frame);
                check_shadow_roots(stack.top_frame, stacks);
            }
            TaskRoot::Object(obj) => stacks.kept(obj, || "the task scheduler"),
        });
    }
}

fn check_shadow_roots(mut frame: *mut GcRootFrame, stacks: &Stacks) {
    while !frame.is_null() {
        // SAFETY: Active `GcRootFrame` nodes live on their stack until popped, and a suspended
        // stack keeps its frames.
        unsafe {
            for i in 0..(*frame).count as usize {
                stacks.held(
                    *(*frame).slots.add(i),
                    frame.addr(),
                    format_args!("a runtime frame outside the call that owns the object"),
                );
            }
            frame = (*frame).prev;
        }
    }
}

#[cfg(all(test, not(miri)))]
mod tests;
