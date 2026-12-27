//! The elements of an array, from `MethodHandles.arrayElementVarHandle`.

use ristretto_classfile::ClassFile;

use crate::handles::{METHOD_HANDLES, method_references};

/// The class of the checks that need the handle, and of the placeholder that makes one.
pub(crate) const ARRAY_HANDLES: &str = "brolga/internal/ArrayHandles";
/// The superclass of the handles.
pub(super) const ARRAY_HANDLE: &str = "java/lang/invoke/ArrayElementVarHandle";
pub(crate) const MAKE_DESCRIPTOR: &str = "(Ljava/lang/Class;)Ljava/lang/invoke/VarHandle;";
pub(crate) const FACTORY: &str = "arrayElementVarHandle";

/// The descriptors of the primitive element types.
pub(super) const PRIMITIVES: [&str; 8] = ["Z", "B", "C", "S", "I", "J", "F", "D"];

pub(super) fn asks_for_one(cf: &ClassFile) -> bool {
    method_references(cf)
        .iter()
        .any(|(class, name, _)| class == METHOD_HANDLES && name == FACTORY)
}
