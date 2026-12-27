//! The names reports show. The library has methods of its own, named `__jrt…`, that the front
//! end or the library calls in place of the method the source names. Every report names a
//! method through [`shown`], so none of those names reaches a user.

use std::borrow::Cow;

use crate::message_format::MESSAGE_FORMAT;
use crate::spliterator_streams::STREAM;
use crate::{format_calls, is_library_class, regex_calls};

/// The prefix of the library's own methods.
pub const PREFIX: &str = "__jrt";

/// What a library method of the project's own is to a report.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stands {
    /// It does the work of a method that the source calls, and reports name that method.
    Method(&'static str, Descriptor),
    /// As [`Stands::Method`], for a method of another class.
    MethodOf(&'static str, &'static str, Descriptor),
    /// A step inside the library with no counterpart. Traces and chains leave it out.
    Step,
    /// A step below the method it names. Traces and chains leave it out, since the method is
    /// there already, and a report that names it as a callee gives that name.
    StepOf(&'static str),
    /// Nothing calls it, so no report can reach it.
    Uncalled,
}

/// The descriptor of the method a library method stands for, from its own.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Descriptor {
    Same,
    /// A factory in place of a constructor, which returns nothing.
    Constructor,
    /// The source's call passes none of the arguments.
    NoParameters,
    /// The front end passes one more argument, after the source's.
    WithoutLast,
}

use Descriptor::{Constructor, NoParameters, Same, WithoutLast};
use Stands::{Method, MethodOf, Step, StepOf, Uncalled};

const LOOKUP: &str = "java/lang/invoke/MethodHandles$Lookup";

/// The class the compiler makes up for the calls that concatenate strings. No class file can
/// name a class with a `;`, so it is never a program's.
pub const CONCATENATION: &str = "brolgac;StringBuilder";

/// Every `__jrt` method name of the library but the variants that [`format_calls`] and
/// [`regex_calls`] list: the name, the class where the name means something else there than
/// elsewhere, and what it stands for. The first row that matches applies.
pub const NAMES: &[(&str, Option<&str>, Stands)] = &[
    // For a method the source calls.
    ("__jrtApplyDatePattern", None, Method("applyPattern", Same)),
    ("__jrtApplyPattern", None, Method("applyPattern", Same)),
    ("__jrtFormat", None, Method("format", Same)),
    ("__jrtFormatDates", None, Method("format", Same)),
    ("__jrtFormatLogMessage", None, Method("format", Same)),
    ("__jrtGetBundle", None, Method("getBundle", WithoutLast)),
    ("__jrtNew", None, Method("<init>", Constructor)),
    (
        "__jrtOf",
        Some(LOOKUP),
        MethodOf("java/lang/invoke/MethodHandles", "lookup", NoParameters),
    ),
    // Steps below a method that they name.
    ("__jrtKept", None, StepOf("compile")),
    ("__jrtStackTrace", None, StepOf("getStackTrace")),
    (STREAM, None, StepOf("stream")),
    // Steps with no name of their own.
    ("__jrtArray", None, Step),
    ("__jrtBound", None, Step),
    ("__jrtBuffer", None, Step),
    ("__jrtCalendar", None, Step),
    ("__jrtCharacteristics", None, Step),
    ("__jrtChars", None, Step),
    ("__jrtChecked", None, Step),
    ("__jrtCodePoints", None, Step),
    ("__jrtComparator", None, Step),
    ("__jrtCopy", None, Step),
    ("__jrtCountingDown", None, Step),
    ("__jrtDateField", None, Step),
    ("__jrtDates", None, Step),
    ("__jrtDecodeRun", None, Step),
    ("__jrtDecodeUtf8", None, Step),
    ("__jrtDrawn", None, Step),
    ("__jrtDrawnDoubles", None, Step),
    ("__jrtDrawnInts", None, Step),
    ("__jrtDrawnLongs", None, Step),
    ("__jrtEncodeRun", None, Step),
    ("__jrtEpochSecond", None, Step),
    ("__jrtExceptions", None, Step),
    ("__jrtFile", None, Step),
    ("__jrtFrame", None, Step),
    ("__jrtFromArray", None, Step),
    ("__jrtFromArrayList", None, Step),
    ("__jrtFromCollection", None, Step),
    ("__jrtFromIterator", None, Step),
    ("__jrtFromRange", None, Step),
    ("__jrtFromTraversal", None, Step),
    ("__jrtInstantEpochSecond", None, Step),
    ("__jrtInstantNano", None, Step),
    ("__jrtKeepsCause", None, Step),
    ("__jrtKeySource", None, Step),
    ("__jrtListedShortName", None, Step),
    ("__jrtMainEnded", None, Step),
    ("__jrtMessageFormat", None, Step),
    ("__jrtModCount", None, Step),
    ("__jrtNamesDaylight", None, Step),
    ("__jrtNano", None, Step),
    ("__jrtOf", None, Step),
    ("__jrtOfFile", None, Step),
    ("__jrtOfMillis", None, Step),
    ("__jrtOver", None, Step),
    ("__jrtPropertyCharset", None, Step),
    ("__jrtRefusesRemoveIf", None, Step),
    ("__jrtRemovesByKey", None, Step),
    ("__jrtRequestFields", None, Step),
    ("__jrtRun", None, Step),
    ("__jrtShortName", None, Step),
    ("__jrtSize", None, Step),
    ("__jrtSource", None, Step),
    ("__jrtStringChars", None, Step),
    ("__jrtSystemConsole", None, Step),
    ("__jrtThrowing", None, Step),
    ("__jrtTyped", None, Step),
    ("__jrtUncaught", None, Step),
    ("__jrtUpcall", None, Step),
    ("__jrtUrlStore", None, Step),
    ("__jrtValueSource", None, Step),
    ("__jrtWhole", None, Step),
    ("__jrtWith", None, Step),
    ("__jrtZoneName", None, Step),
    ("__jrtZoneText", None, Step),
    // Declared, and called by nothing.
    ("__jrtDowncall", None, Uncalled),
];

/// What the library method `owner.name` is: a variant of a call, or its row of [`NAMES`].
pub fn stands(owner: &str, name: &str) -> Option<Stands> {
    let variant =
        format_calls::replaced_by(owner, name).or_else(|| regex_calls::replaced_by(owner, name));
    if let Some(written) = variant {
        return Some(Method(written, Same));
    }
    NAMES
        .iter()
        .find(|(n, only, _)| *n == name && only.is_none_or(|o| o == owner))
        .map(|&(_, _, stands)| stands)
}

/// The library methods, by class, name and descriptor, that are named after another class. A
/// frame table may name that class without the program holding it.
pub const NAMED_ELSEWHERE: &[(&str, &str, &str)] = &[(
    LOOKUP,
    "__jrtOf",
    "(Ljava/lang/Class;)Ljava/lang/invoke/MethodHandles$Lookup;",
)];

/// A method as a report names it. Never a method to resolve by.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Shown<'a> {
    pub owner: &'a str,
    /// Empty for a step that has no name, as is its descriptor: see [`member`].
    pub name: &'a str,
    pub descriptor: Cow<'a, str>,
    /// Whether traces and chains leave the method out.
    pub step: bool,
}

impl Shown<'_> {
    /// [`member`] of this name. `class` is the owner as the report writes it.
    pub fn member(&self, class: &str, suffix: &str) -> String {
        member(class, self.name, suffix)
    }
}

/// How a report writes the member `name` of `class`, with `suffix`, a descriptor or a parameter
/// list. A step of the library has no name, and is then the class alone.
pub fn member(class: &str, name: &str, suffix: &str) -> String {
    if name.is_empty() {
        class.to_owned()
    } else {
        format!("{class}.{name}{suffix}")
    }
}

/// How a report names the method `owner.name` of `descriptor`. Only a method of the library is
/// ever renamed: a program's own keeps its name, whatever that is.
pub fn shown<'a>(owner: &'a str, name: &'a str, descriptor: &'a str) -> Shown<'a> {
    let own = |step, name| Shown {
        owner,
        name,
        descriptor: Cow::Borrowed(descriptor),
        step,
    };
    let nameless = |owner| Shown {
        owner,
        name: "",
        descriptor: Cow::Borrowed(""),
        step: true,
    };
    if owner == CONCATENATION {
        return nameless("java/lang/String");
    }
    if !is_library_class(owner) {
        return own(false, name);
    }
    // The front end adds a `Void` parameter to the constructors of a date-free template.
    if owner == MESSAGE_FORMAT && name == "<init>" && descriptor.ends_with("Ljava/lang/Void;)V") {
        return Shown {
            descriptor: changed(descriptor, WithoutLast),
            ..own(false, name)
        };
    }
    if !name.starts_with(PREFIX) {
        return own(false, name);
    }
    let method = |owner, name, change| Shown {
        owner,
        name,
        descriptor: changed(descriptor, change),
        step: false,
    };
    match stands(owner, name) {
        Some(Method(written, change)) => method(owner, written, change),
        Some(MethodOf(class, written, change)) => method(class, written, change),
        Some(StepOf(written)) => Shown {
            step: true,
            // These take an argument that the method they name does not: the collection that
            // `stream()` is called on, and the running thread.
            ..method(
                owner,
                written,
                if name == STREAM || name == "__jrtStackTrace" {
                    NoParameters
                } else {
                    Same
                },
            )
        },
        // A name the table lacks is left unnamed, which is never a wrong name.
        Some(Step | Uncalled) | None => nameless(owner),
    }
}

fn changed(descriptor: &str, change: Descriptor) -> Cow<'_, str> {
    let (parameters, returns) = descriptor
        .split_once(')')
        .expect("a method descriptor closes its parameters");
    match change {
        Same => Cow::Borrowed(descriptor),
        Constructor => Cow::Owned(format!("{parameters})V")),
        NoParameters => Cow::Owned(format!("(){returns}")),
        WithoutLast => {
            let mut rest = &parameters[1..];
            let mut last = 0;
            while !rest.is_empty() {
                last = parameters.len() - rest.len();
                let element = rest.trim_start_matches('[');
                let end = if element.starts_with('L') {
                    element.find(';').expect("a class type ends with ;")
                } else {
                    0
                };
                rest = &element[end + 1..];
            }
            Cow::Owned(format!("{}){returns}", &parameters[..last]))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_factory_and_an_added_argument_show_the_written_descriptor() {
        let new = shown("java/lang/String", "__jrtNew", "([BI)Ljava/lang/String;");
        assert_eq!((new.name, &*new.descriptor), ("<init>", "([BI)V"));
        let bundle = shown(
            "java/util/ResourceBundle",
            "__jrtGetBundle",
            "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/util/ResourceBundle;",
        );
        assert_eq!(
            &*bundle.descriptor,
            "(Ljava/lang/String;)Ljava/util/ResourceBundle;"
        );
    }

    #[test]
    fn a_constructor_the_front_end_added_an_argument_to_shows_the_written_descriptor() {
        let new = shown(
            MESSAGE_FORMAT,
            "<init>",
            "(Ljava/lang/String;Ljava/lang/Void;)V",
        );
        assert_eq!(&*new.descriptor, "(Ljava/lang/String;)V");
    }

    #[test]
    fn a_programs_own_method_keeps_its_name() {
        let own = shown("app/Main", "__jrtNew", "()V");
        assert_eq!((own.name, own.step), ("__jrtNew", false));
        let stream = shown("app/Main", STREAM, "()Ljava/util/stream/Stream;");
        assert_eq!((stream.name, stream.step), (STREAM, false));
        let own = shown("__jrt/StringBuilder", "ordinary", "()V");
        assert_eq!(
            (own.owner, own.name, own.step),
            ("__jrt/StringBuilder", "ordinary", false)
        );
    }

    /// Every row that names another class is in [`NAMED_ELSEWHERE`]. The fixture `ShownOwners`
    /// calls each of them.
    #[test]
    fn every_method_named_after_another_class_is_listed() {
        let moved: Vec<&str> = NAMES
            .iter()
            .filter(|(.., stands)| matches!(stands, MethodOf(..)))
            .map(|&(name, ..)| name)
            .collect();
        let listed: Vec<&str> = NAMED_ELSEWHERE.iter().map(|&(_, name, _)| name).collect();
        assert_eq!(moved, listed);
    }

    #[test]
    fn a_step_with_no_name_is_its_class_alone() {
        for (owner, name) in [(CONCATENATION, "finish"), ("java/util/List", "__jrtSize")] {
            let step = shown(owner, name, "()I");
            assert_eq!((step.name, &*step.descriptor), ("", ""));
            assert_eq!(step.member("a.B", "()I"), "a.B");
        }
    }

    #[test]
    fn every_regex_variant_is_shown_as_the_call_it_replaces() {
        for call in &regex_calls::CALLS {
            for variant in [call.kept, call.plain] {
                let shown = shown(call.owner, variant, call.descriptor);
                assert_eq!(
                    (shown.name, &*shown.descriptor),
                    (call.name, call.descriptor)
                );
            }
        }
    }
}
