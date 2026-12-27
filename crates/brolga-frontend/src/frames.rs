//! Frame chains: the Java frames one compiled instruction stands for, innermost first. An op the
//! optimizer inlined carries the frames of every call it was inlined through, so a stack trace
//! still reports the methods that no longer exist in machine code.

use rustc_hash::{FxHashMap, FxHashSet};

use pliron::{context::Ptr, operation::Operation};

use crate::{BytecodeSite, MethodId, null_messages::NullMessage};

/// The package of the class library's glue to the runtime. It has no counterpart in the JDK, so
/// its frames never appear in a trace.
pub const RUNTIME_GLUE_PACKAGE: &str = "brolga/internal/";

/// The packages our standard library defines classes in, in internal form: every package under
/// `jstdlib/` and `classlib/src`. A frame of a class in one of them prints as a `java.base`
/// frame.
///
/// Deciding by name is exact for `java/`, which is why this is a name test and not a record of
/// where the class was read from: the JVM refuses a program class in `java.*` with a
/// `SecurityException`. The glue package is reserved by this compiler. The JVM would accept a
/// program class there, but here it is treated as glue: hidden from traces, and shadowed by a
/// library class of the same name. `com/sun/net/httpserver/` is the JDK module `jdk.httpserver`,
/// which hides a class path's class of that package on a JVM too. Do not add `javax/`, `jdk/`,
/// `sun/` or all of `com/sun/`: programs may define classes there, and theirs are program frames.
/// A library class in a new package
/// needs the package here, and `library_classes_are_in_library_packages` fails until it is
/// added.
pub const LIBRARY_PACKAGES: &[&str] = &["java/", "com/sun/net/httpserver/", RUNTIME_GLUE_PACKAGE];

/// True if `class` (internal form) is a class of our standard library (see [`LIBRARY_PACKAGES`]).
pub fn is_library_class(class: &str) -> bool {
    LIBRARY_PACKAGES
        .iter()
        .any(|prefix| class.starts_with(prefix))
}

/// An interned frame chain.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct ChainId(pub u32);

/// An interned method of a frame.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct MethodIdx(pub u32);

/// An interned `NullPointerException` message.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct MessageId(pub u32);

/// One Java frame and the chain of the frame that called it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Frame {
    pub method: MethodIdx,
    /// Source line, or `None` when the method has no line table.
    pub line: Option<u32>,
    /// The caller's chain when this frame was inlined into it.
    pub caller: Option<ChainId>,
    /// What a `NullPointerException` raised here says. Only the chain of a call that raises one
    /// for a null reference has a message.
    pub message: Option<MessageId>,
}

/// Interned frame chains and their methods. Equal chains share one id. Frames hold method
/// indices, so interning one hashes three integers.
#[derive(Debug, Clone, Default)]
pub struct FrameChains {
    frames: Vec<Frame>,
    index: FxHashMap<Frame, ChainId>,
    methods: Vec<MethodId>,
    method_index: FxHashMap<MethodId, MethodIdx>,
    messages: Vec<NullMessage>,
    message_index: FxHashMap<NullMessage, MessageId>,
}

impl FrameChains {
    pub fn intern(&mut self, frame: Frame) -> ChainId {
        let next =
            ChainId(u32::try_from(self.frames.len()).expect("frame chain count fits in u32"));
        let id = *self.index.entry(frame).or_insert(next);
        if id == next {
            self.frames.push(frame);
        }
        id
    }

    pub fn method_index(&mut self, method: &MethodId) -> MethodIdx {
        if let Some(&idx) = self.method_index.get(method) {
            return idx;
        }
        let idx = MethodIdx(u32::try_from(self.methods.len()).expect("method count fits in u32"));
        self.methods.push(method.clone());
        self.method_index.insert(method.clone(), idx);
        idx
    }

    pub fn message_index(&mut self, message: NullMessage) -> MessageId {
        let next =
            MessageId(u32::try_from(self.messages.len()).expect("message count fits in u32"));
        if let Some(&id) = self.message_index.get(&message) {
            return id;
        }
        self.message_index.insert(message.clone(), next);
        self.messages.push(message);
        next
    }

    pub fn message(&self, id: MessageId) -> &NullMessage {
        &self.messages[id.0 as usize]
    }

    pub fn method(&self, idx: MethodIdx) -> &MethodId {
        &self.methods[idx.0 as usize]
    }

    pub fn get(&self, id: ChainId) -> &Frame {
        &self.frames[id.0 as usize]
    }

    pub fn len(&self) -> usize {
        self.frames.len()
    }

    pub fn is_empty(&self) -> bool {
        self.frames.is_empty()
    }

    /// The frames of `id`, innermost first.
    pub fn frames(&self, id: ChainId) -> impl Iterator<Item = &Frame> {
        std::iter::successors(Some(self.get(id)), |f| f.caller.map(|c| self.get(c)))
    }

    /// `chain` with `tail` as the caller of its outermost frame.
    pub fn rebase(&mut self, chain: Option<ChainId>, tail: Option<ChainId>) -> Option<ChainId> {
        let Some(id) = chain else {
            return tail;
        };
        let frame = *self.get(id);
        let caller = self.rebase(frame.caller, tail);
        Some(self.intern(Frame { caller, ..frame }))
    }
}

/// What the optimizer and lowering need to give every op its frame chain.
#[derive(Debug, Default)]
pub struct OpFrames {
    pub chains: FrameChains,
    /// The caller chain of each op the inliner copied into another function. An op not listed
    /// here was not inlined.
    pub callers: FxHashMap<Ptr<Operation>, ChainId>,
    /// The frame chain of each `java.poll_signal`, which the placement of polls gives it.
    pub polls: FxHashMap<Ptr<Operation>, ChainId>,
    /// The ops that stand at an instruction that is not theirs: the body of a function with no
    /// frame, inlined at a call. That instruction's message is not about them.
    pub borrowed: FxHashSet<Ptr<Operation>>,
    /// The message of each dereferencing instruction of a program method, by method and bytecode
    /// offset. The library's instructions have none, since a JVM would describe its own code.
    pub null_messages: FxHashMap<(MethodIdx, u32), MessageId>,
    /// Functions with no Java method of their own, such as the classes synthesized for lambdas.
    /// The JVM shows no frame for them, so neither does a trace here.
    pub synthesized: FxHashSet<String>,
    /// The functional interface methods of the classes synthesized for lambdas and method
    /// references, bridges included, each with the site of the `invokedynamic` that made the
    /// class. Library code calls them to run a callback, and they have no frame of their own, so
    /// the frame of a poll in one is its creating method at this site, whatever the optimizer
    /// inlined into the function.
    pub adapters: FxHashMap<String, BytecodeSite>,
    /// The `SourceFile` attribute of each class that has one.
    pub source_files: FxHashMap<String, String>,
}

#[cfg(test)]
mod package_tests {
    use super::is_library_class;

    #[test]
    fn only_the_internal_brolga_package_is_reserved() {
        assert!(is_library_class("brolga/internal/WaitQueue"));
        assert!(!is_library_class("brolga/Main"));
        assert!(!is_library_class("brolga/internalx/Main"));
        assert!(!is_library_class(concat!("jdk/internal/", "brolga/Main")));
    }
}
