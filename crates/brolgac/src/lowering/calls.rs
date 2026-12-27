//! Where each `java` dialect call goes once lowered. Lowering and reachability analysis both
//! classify calls here, so the analysis follows exactly the edges that lowering emits.

use brolga_frontend::{
    CallKind, ClassInfo, ConcreteMethods, FindingKind, MethodInfo, ProgramMetadata, ResolvedMethod,
    hierarchy::{Visibility, is_concatenation},
    is_library_class,
    java_dialect::DispatchKind,
    shown,
};
use rustc_hash::FxHashSet;

use super::{IntrinsicCallKind, ResolvedIntrinsic, find_missing_class, resolve_call_intrinsic};
use crate::{jrt_dialect::DispatchSlot, layout::Layouts};

/// A set of method symbols.
pub(crate) trait SymbolSet {
    fn contains(&self, symbol: &str) -> bool;
}

impl SymbolSet for FxHashSet<String> {
    fn contains(&self, symbol: &str) -> bool {
        FxHashSet::contains(self, symbol)
    }
}

impl SymbolSet for ConcreteMethods {
    fn contains(&self, symbol: &str) -> bool {
        ConcreteMethods::contains(self, symbol)
    }
}

/// The concrete methods that reachability analysis did not reach.
pub(crate) struct Unreached<'a> {
    pub concrete: &'a ConcreteMethods,
    pub reached: &'a FxHashSet<String>,
}

impl SymbolSet for Unreached<'_> {
    fn contains(&self, symbol: &str) -> bool {
        self.concrete.contains(symbol) && !self.reached.contains(symbol)
    }
}

/// The compiled functions a call may target.
pub(crate) struct CallableFuncs<'a> {
    pub defined: &'a dyn SymbolSet,
    /// Methods that reachability analysis removed. Reachable code never calls one directly.
    pub removed: &'a dyn SymbolSet,
}

impl CallableFuncs<'_> {
    pub fn has(&self, symbol: &str) -> bool {
        if self.defined.contains(symbol) {
            return true;
        }
        assert!(
            !self.removed.contains(symbol),
            "reachable code calls `{symbol}` directly, but reachability analysis removed it"
        );
        false
    }
}

/// A `String` method that lowers to inline code instead of a call.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum InlineStringCall {
    Length,
    IsEmpty,
    CharAt,
    HashCode,
}

/// Runtime implementation of a built-in exception constructor.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct BuiltinExceptionInit {
    pub runtime_sym: &'static str,
    /// Leading call arguments, receiver included, that the runtime function takes.
    pub arg_count: usize,
}

/// Where a call goes once lowered.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum CallTarget {
    Inline(InlineStringCall),
    /// The call has no effect and lowers to nothing.
    Erased,
    /// A `brolga-rt` function that takes every call operand.
    Runtime(&'static str),
    ExceptionInit(BuiltinExceptionInit),
    /// A direct call to the compiled method `symbol`.
    Direct(String),
    /// Dispatch through vtable `slot` on a receiver whose static type is `receiver`.
    VTable {
        receiver: String,
        slot: usize,
    },
    /// Dispatch through `slot` of the itable for `interface`.
    ITable {
        interface: String,
        interface_id: u32,
        slot: usize,
    },
    /// A load of the running task's `Thread`, which runs nothing.
    CurrentThread,
    /// The target cannot be resolved, selected or compiled.
    Unresolved(FindingKind),
}

const CLS_OBJECT: &str = "java/lang/Object";
const CLS_RECORD: &str = "java/lang/Record";
const CLS_STRING: &str = "java/lang/String";

impl CallTarget {
    /// The finding for a call nothing can run.
    pub fn into_gap(self) -> Option<FindingKind> {
        match self {
            Self::Unresolved(kind) => Some(kind),
            _ => None,
        }
    }
}

pub(crate) fn classify_static(
    metadata: &ProgramMetadata,
    funcs: &CallableFuncs<'_>,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> CallTarget {
    if is_concatenation(owner, name) {
        return CallTarget::Runtime("jrt_concat");
    }
    match resolve_call_intrinsic(IntrinsicCallKind::Static, owner, name, descriptor) {
        Some(ResolvedIntrinsic::Runtime(sym)) => return CallTarget::Runtime(sym),
        Some(ResolvedIntrinsic::CurrentThread) => return CallTarget::CurrentThread,
        None => {}
    }
    let Some(target) = metadata.static_call_target(owner, name, descriptor) else {
        return unresolved(metadata, CallKind::Static, owner, name, descriptor);
    };
    if !target.method.is_runtime && funcs.has(&target.method.symbol) {
        CallTarget::Direct(target.method.symbol.clone())
    } else {
        native_method(target.declarer, target.method).map_or_else(
            || unresolved(metadata, CallKind::Static, owner, name, descriptor),
            CallTarget::Unresolved,
        )
    }
}

pub(crate) fn classify_special(
    metadata: &ProgramMetadata,
    funcs: &CallableFuncs<'_>,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> CallTarget {
    if (owner == CLS_OBJECT || owner == CLS_RECORD) && name == "<init>" && descriptor == "()V" {
        return CallTarget::Erased;
    }
    if metadata.is_builtin_exception(owner) && name == "<init>" {
        return builtin_exception_init(owner, descriptor).map_or_else(
            || {
                CallTarget::Unresolved(FindingKind::UnsupportedExceptionConstructor {
                    owner: owner.to_owned(),
                    descriptor: descriptor.to_owned(),
                })
            },
            CallTarget::ExceptionInit,
        );
    }
    match resolve_call_intrinsic(IntrinsicCallKind::Special, owner, name, descriptor) {
        Some(ResolvedIntrinsic::Runtime(sym)) => return CallTarget::Runtime(sym),
        Some(ResolvedIntrinsic::CurrentThread) => unreachable!("its entry is static"),
        None => {}
    }
    let Some(ResolvedMethod { declarer, method }) =
        metadata.special_call_target(owner, name, descriptor)
    else {
        return unresolved(metadata, CallKind::Special, owner, name, descriptor);
    };
    if method.is_runtime {
        // A `super` call to a method the runtime implements, such as `Throwable.getCause`.
        let spec = brolga_rt::lookup_runtime_fn(&method.symbol)
            .unwrap_or_else(|| panic!("runtime method `{}` missing from brolga-rt", method.symbol));
        return CallTarget::Runtime(spec.name);
    }
    if funcs.has(&method.symbol) {
        CallTarget::Direct(method.symbol.clone())
    } else {
        native_method(declarer, method).map_or_else(
            || unresolved(metadata, CallKind::Special, owner, name, descriptor),
            CallTarget::Unresolved,
        )
    }
}

pub(crate) fn classify_virtual(
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    funcs: &CallableFuncs<'_>,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> CallTarget {
    if owner == CLS_STRING {
        match (name, descriptor) {
            ("length", "()I") => return CallTarget::Inline(InlineStringCall::Length),
            ("isEmpty", "()Z") => return CallTarget::Inline(InlineStringCall::IsEmpty),
            ("charAt", "(I)C") => return CallTarget::Inline(InlineStringCall::CharAt),
            ("hashCode", "()I") => return CallTarget::Inline(InlineStringCall::HashCode),
            _ => {}
        }
    }
    if owner.starts_with('[') && name == "clone" && descriptor == "()Ljava/lang/Object;" {
        return CallTarget::Runtime("jrt_array_clone");
    }
    match resolve_call_intrinsic(IntrinsicCallKind::Virtual, owner, name, descriptor) {
        Some(ResolvedIntrinsic::Runtime(sym)) => return CallTarget::Runtime(sym),
        Some(ResolvedIntrinsic::CurrentThread) => unreachable!("its entry is static"),
        None => {}
    }
    let Some(resolved) = metadata
        .resolve_method(owner, name, descriptor)
        .filter(|r| !r.method.is_static)
    else {
        return unresolved(metadata, CallKind::Virtual, owner, name, descriptor);
    };
    if resolved.method.visibility == Visibility::Private {
        // A private method is selected as resolved (JVMS §5.4.6), so the call is direct.
        let sym = &resolved.method.symbol;
        return if funcs.has(sym) {
            CallTarget::Direct(sym.clone())
        } else {
            native_method(resolved.declarer, resolved.method).map_or_else(
                || unresolved(metadata, CallKind::Virtual, owner, name, descriptor),
                CallTarget::Unresolved,
            )
        };
    }
    let declarer = &resolved.declarer.name;
    let slot = layout
        .method_vtable_slot(owner, declarer, name, descriptor)
        .unwrap_or_else(|| panic!("no vtable slot for resolved {declarer}.{name}{descriptor}"));
    CallTarget::VTable {
        receiver: owner.to_owned(),
        slot,
    }
}

pub(crate) fn classify_interface(
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    funcs: &CallableFuncs<'_>,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> CallTarget {
    // A public `Object` method that the runtime implements for every receiver, such as the final
    // `getClass`, is called the same way through an interface reference (JVMS §5.4.3.4 step 3).
    if let Some(ResolvedIntrinsic::Runtime(sym)) =
        resolve_call_intrinsic(IntrinsicCallKind::Virtual, owner, name, descriptor)
    {
        return CallTarget::Runtime(sym);
    }
    let Some(resolved) = metadata
        .resolve_method(owner, name, descriptor)
        .filter(|r| !r.method.is_static)
    else {
        return unresolved(metadata, CallKind::Interface, owner, name, descriptor);
    };
    if resolved.method.visibility == Visibility::Private {
        // A private interface method is selected as resolved (JVMS §5.4.6).
        let sym = &resolved.method.symbol;
        return if funcs.has(sym) {
            CallTarget::Direct(sym.clone())
        } else {
            unresolved(metadata, CallKind::Interface, owner, name, descriptor)
        };
    }
    if !resolved.declarer.is_interface {
        // Resolved to a public `Object` method (JVMS §5.4.3.4 step 3): every class's vtable
        // starts with `Object`'s slots.
        let declarer = &resolved.declarer.name;
        let slot = layout
            .method_vtable_slot(declarer, declarer, name, descriptor)
            .unwrap_or_else(|| panic!("no vtable slot for {declarer}.{name}{descriptor}"));
        return CallTarget::VTable {
            receiver: owner.to_owned(),
            slot,
        };
    }
    let (interface_id, slot) = layout
        .interface_method_slot(owner, name, descriptor)
        .unwrap_or_else(|| panic!("no itable slot for resolved {owner}.{name}{descriptor}"));
    CallTarget::ITable {
        interface: owner.to_owned(),
        interface_id,
        slot,
    }
}

/// The table slot through which a call of `kind` to `owner.name descriptor` dispatches, as
/// [`classify_virtual`] and [`classify_interface`] find it. Panics unless the call resolves to a
/// non-private instance method, as every call devirtualization replaced does.
pub(crate) fn dispatch_slot(
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    kind: DispatchKind,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> DispatchSlot {
    let resolved = metadata
        .resolve_method(owner, name, descriptor)
        .filter(|r| !r.method.is_static && r.method.visibility != Visibility::Private)
        .unwrap_or_else(|| panic!("devirtualized {owner}.{name}{descriptor} does not resolve"));
    let declarer = &resolved.declarer.name;
    let vtable = |receiver: &str| {
        let slot = layout
            .method_vtable_slot(receiver, declarer, name, descriptor)
            .unwrap_or_else(|| panic!("no vtable slot for {declarer}.{name}{descriptor}"));
        DispatchSlot::VTable {
            slot: u32::try_from(slot).expect("vtable slot fits in u32"),
        }
    };
    match kind {
        DispatchKind::Virtual => vtable(owner),
        DispatchKind::Interface if !resolved.declarer.is_interface => vtable(declarer),
        DispatchKind::Interface => {
            let (interface_id, slot) = layout
                .interface_method_slot(owner, name, descriptor)
                .unwrap_or_else(|| panic!("no itable slot for {owner}.{name}{descriptor}"));
            DispatchSlot::ITable {
                interface_id,
                slot: u32::try_from(slot).expect("itable slot fits in u32"),
            }
        }
    }
}

/// The finding for a call that runs `method`, when it is a native method nothing implements.
/// The runtime implements every native method of the class library.
pub(crate) fn native_method(declarer: &ClassInfo, method: &MethodInfo) -> Option<FindingKind> {
    (method.is_native && !method.is_runtime && !is_library_class(&declarer.name)).then(|| {
        FindingKind::NativeMethod {
            owner: declarer.name.clone(),
            name: method.name.clone(),
            descriptor: method.descriptor.clone(),
        }
    })
}

fn unresolved(
    metadata: &ProgramMetadata,
    call_kind: CallKind,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> CallTarget {
    let check_interfaces = call_kind == CallKind::Interface;
    // The finding names the call that the source makes.
    let written = shown(owner, name, descriptor);
    let call_kind = if written.name == "<init>" {
        CallKind::Special
    } else {
        call_kind
    };
    let missing_class = find_missing_class(metadata, owner, check_interfaces).map(|missing| {
        if missing == owner {
            written.owner.to_owned()
        } else {
            missing
        }
    });
    CallTarget::Unresolved(FindingKind::UnresolvedMethod {
        call_kind,
        owner: written.owner.to_owned(),
        name: written.name.to_owned(),
        descriptor: written.descriptor.into_owned(),
        missing_class,
    })
}

/// Maps a constructor of a built-in exception class to its runtime function.
fn builtin_exception_init(owner: &str, descriptor: &str) -> Option<BuiltinExceptionInit> {
    let (runtime_sym, arg_count) = match (owner, descriptor) {
        (_, "()V") => ("jrt_throwable_init", 1),
        (_, "(Ljava/lang/String;)V") => ("jrt_throwable_init_msg", 2),
        (_, "(Ljava/lang/Throwable;)V") => ("jrt_throwable_init_cause", 2),
        (_, "(Ljava/lang/String;Ljava/lang/Throwable;)V") => ("jrt_throwable_init_msg_cause", 3),
        (
            "java/lang/Throwable" | "java/lang/Exception" | "java/lang/RuntimeException",
            "(Ljava/lang/String;Ljava/lang/Throwable;ZZ)V",
        ) => ("jrt_throwable_init_full", 5),
        ("java/lang/ArrayIndexOutOfBoundsException", "(I)V") => ("jrt_aioobe_init_index", 2),
        ("java/lang/IndexOutOfBoundsException", "(I)V") => ("jrt_ioobe_init_index_int", 2),
        ("java/lang/IndexOutOfBoundsException", "(J)V") => ("jrt_ioobe_init_index_long", 2),
        _ => return None,
    };
    Some(BuiltinExceptionInit {
        runtime_sym,
        arg_count,
    })
}
