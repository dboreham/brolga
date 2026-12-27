//! Access control (JVMS §5.4.4): which classes and members a class may use. `javac` enforces it
//! on what is compiled together, so only classes compiled apart can break it, and the JVM then
//! throws `IllegalAccessError` at the use. The compiler refuses the use instead.

use crate::{
    hierarchy::{ClassInfo, ProgramMetadata, Visibility},
    resolve::package_of,
};

/// Whether a class may use a member.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Access {
    Granted,
    /// A `protected` instance member named through a superclass of the caller. The verifier
    /// lets the instruction use it only on an object of the caller's class (§4.10.1.8).
    OwnReceiver,
    Denied,
}

impl ProgramMetadata {
    /// Whether `caller` may use the class or interface `class`.
    pub(crate) fn class_accessible(&self, caller: &str, class: &ClassInfo) -> bool {
        class.is_public || package_of(&class.name) == package_of(caller)
    }

    /// Whether `caller` may use a member that `declarer` declares, through an instruction that
    /// names it in `named`.
    pub(crate) fn member_access(
        &self,
        caller: &str,
        named: &str,
        declarer: &str,
        visibility: Visibility,
        is_static: bool,
    ) -> Access {
        let same_package = || package_of(declarer) == package_of(caller);
        let granted = match visibility {
            Visibility::Public => true,
            Visibility::Package => same_package(),
            Visibility::Private => declarer == caller || self.nestmates(caller, declarer),
            Visibility::Protected if same_package() => true,
            Visibility::Protected if !self.is_subtype(caller, declarer) => false,
            Visibility::Protected if is_static || self.is_subtype(named, caller) => true,
            Visibility::Protected if self.is_subtype(caller, named) => return Access::OwnReceiver,
            Visibility::Protected => false,
        };
        if granted {
            Access::Granted
        } else {
            Access::Denied
        }
    }
}
