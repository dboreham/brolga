//! The views of the bytes of a `byte[]` or a `ByteBuffer` as numbers of another type, from
//! `MethodHandles.byteArrayViewVarHandle` and `byteBufferViewVarHandle`.

use ristretto_classfile::ClassFile;

use crate::java_dialect::ViewBound;

use crate::handles::{METHOD_HANDLES, method_references};

/// The class of the checked reads and writes, and of the placeholders for the accesses.
pub(crate) const BYTE_VIEWS: &str = "brolga/internal/ByteViews";
/// The superclass of the handles.
pub(crate) const BYTE_VIEW: &str = "java/lang/invoke/ByteViewVarHandle";
pub(crate) const MAKE: &str = "make";
/// What [`BYTE_VIEWS`] calls the [`MAKE`] of the views of a `ByteBuffer`.
pub(crate) const MAKE_OVER_BUFFER: &str = "makeOverBuffer";
pub(crate) const MAKE_DESCRIPTOR: &str = "(Ljava/lang/Class;Z)Ljava/lang/invoke/VarHandle;";
pub(crate) const FACTORY: &str = "byteArrayViewVarHandle";
/// The same for a `ByteBuffer`.
pub(crate) const BUFFER_VIEWS: &str = "java/nio/ByteBufferViews";
pub(super) const BUFFER_VIEW: &str = "java/lang/invoke/ByteBufferViewVarHandle";
pub(crate) const BUFFER_FACTORY: &str = "byteBufferViewVarHandle";

/// The type of the numbers and the order of their bytes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct View {
    /// An index into [`TYPES`].
    kind: u8,
    pub(crate) big_endian: bool,
}

/// The descriptor and the name of each type a view can have.
const TYPES: [(&str, &str); 6] = [
    ("S", "Short"),
    ("C", "Char"),
    ("I", "Int"),
    ("J", "Long"),
    ("F", "Float"),
    ("D", "Double"),
];

impl View {
    pub(crate) fn all() -> impl Iterator<Item = Self> {
        (0..TYPES.len()).flat_map(|kind| {
            let kind = u8::try_from(kind).expect("there are six types");
            [false, true].map(|big_endian| Self { kind, big_endian })
        })
    }

    /// The view whose type has the descriptor `descriptor`.
    pub(crate) fn of(descriptor: &str, big_endian: bool) -> Option<Self> {
        Self::all().find(|v| v.descriptor() == descriptor && v.big_endian == big_endian)
    }

    pub(crate) fn descriptor(self) -> &'static str {
        TYPES[usize::from(self.kind)].0
    }

    /// The name of the method of [`BYTE_VIEWS`] that does `verb` to this view.
    pub(crate) fn method(self, verb: &str) -> String {
        let order = if self.big_endian { "Big" } else { "Little" };
        format!("{verb}{}{order}", TYPES[usize::from(self.kind)].1)
    }
}

/// One access that a placeholder of [`BYTE_VIEWS`] stands for.
#[derive(Debug, Clone, Copy)]
pub(crate) struct ViewAccess {
    pub(crate) view: View,
    pub(crate) store: bool,
    pub(crate) bound: ViewBound,
}

/// The access that a call of `name` in `class` stands for.
pub(crate) fn placeholder(class: &str, name: &str) -> Option<ViewAccess> {
    let bound = match class {
        BYTE_VIEWS => ViewBound::Length,
        BUFFER_VIEWS => ViewBound::Buffer,
        _ => return None,
    };
    View::all()
        .flat_map(|view| [false, true].map(|store| ViewAccess { view, store, bound }))
        .find(|a| a.view.method(if a.store { "store" } else { "load" }) == name)
}

/// Whether `cf` calls `factory` of `MethodHandles`.
pub(super) fn asks_for_one(cf: &ClassFile, factory: &str) -> bool {
    method_references(cf)
        .iter()
        .any(|(class, name, _)| class == METHOD_HANDLES && name == factory)
}
