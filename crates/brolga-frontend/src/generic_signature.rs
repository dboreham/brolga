//! Parses the `Signature` attribute (JVMS 4.7.9.1) as the JVM does. The JVM accepts more than the
//! grammar and refuses some of what it allows; the unit tests list what probes of it showed.
//! Unlike the JVM's, the parser bounds how deeply types nest: [`MAX_NESTING`].

/// A class or interface signature.
#[derive(Debug, PartialEq, Eq)]
pub struct ClassSignature {
    pub parameters: Vec<TypeParameter>,
    pub superclass: ClassType,
    pub interfaces: Vec<ClassType>,
}

#[derive(Debug, PartialEq, Eq)]
pub struct TypeParameter {
    pub name: String,
    /// The class bound, if one is written, then the interface bounds.
    pub bounds: Vec<ReferenceType>,
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReferenceType {
    Class(ClassType),
    Variable(String),
    /// The element is not itself an array.
    Array {
        dimensions: usize,
        element: Box<ReferenceType>,
    },
    /// A primitive type's descriptor, which only an array's element can be.
    Primitive(char),
}

#[derive(Debug, PartialEq, Eq)]
pub struct ClassType {
    /// The internal name before any type argument.
    pub name: String,
    /// Empty where none are written.
    pub arguments: Vec<TypeArgument>,
    /// The `.Name<…>` suffixes, which only a type with arguments can have.
    pub inner: Vec<(String, Vec<TypeArgument>)>,
}

#[derive(Debug, PartialEq, Eq)]
pub enum TypeArgument {
    Any,
    Extends(ReferenceType),
    Super(ReferenceType),
    Exact(ReferenceType),
}

/// How many type argument lists and `.Name` suffixes may enclose one another. The parser and every
/// walk over its result recurse that far at most, so they fit a 2 MiB stack. Array dimensions are
/// read in a loop and do not count.
pub const MAX_NESTING: u32 = 100;

/// Why a signature cannot be read.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Refusal {
    /// The JVM throws `GenericSignatureFormatError`.
    Format,
    /// Types nest more than [`MAX_NESTING`] deep.
    TooDeep,
}

/// The class signature `text`.
pub fn class_signature(text: &str) -> Result<ClassSignature, Refusal> {
    read(text, |reader| {
        let parameters = reader.type_parameters()?;
        let superclass = reader.class_type()?;
        let mut interfaces = Vec::new();
        // What follows the last interface is not read.
        while reader.rest.starts_with('L') {
            interfaces.push(reader.class_type()?);
        }
        Some(ClassSignature {
            parameters,
            superclass,
            interfaces,
        })
    })
}

/// The type parameters of the method signature `text`, all of which the JVM reads to give them.
pub fn method_type_parameters(text: &str) -> Result<Vec<TypeParameter>, Refusal> {
    read(text, |reader| {
        let parameters = reader.type_parameters()?;
        reader.expect_char('(')?;
        while !reader.eat(')') {
            reader.java_type()?;
        }
        if !reader.eat('V') {
            reader.java_type()?;
        }
        while reader.eat('^') {
            if reader.rest.starts_with('[') {
                return None;
            }
            reader.reference_type()?;
        }
        // What follows is not read.
        Some(parameters)
    })
}

fn read<'a, T>(
    text: &'a str,
    parse: impl FnOnce(&mut Reader<'a>) -> Option<T>,
) -> Result<T, Refusal> {
    let mut reader = Reader {
        rest: text,
        depth: 0,
        refusal: Refusal::Format,
    };
    parse(&mut reader).ok_or(reader.refusal)
}

/// Whether a name may hold `c`. The whitespace is what `Character.isWhitespace` documents.
fn is_name_char(c: char) -> bool {
    let whitespace = matches!(c, '\t'..='\r' | '\u{1c}'..='\u{1f}')
        || (c.is_whitespace() && !matches!(c, '\u{85}' | '\u{a0}' | '\u{2007}' | '\u{202f}'));
    !whitespace && !matches!(c, '.' | ';' | '[' | '/' | '<' | '>' | ':')
}

struct Reader<'a> {
    rest: &'a str,
    depth: u32,
    refusal: Refusal,
}

impl<'a> Reader<'a> {
    fn eat(&mut self, expected: char) -> bool {
        let found = self.rest.strip_prefix(expected);
        self.rest = found.unwrap_or(self.rest);
        found.is_some()
    }

    fn expect_char(&mut self, expected: char) -> Option<()> {
        self.eat(expected).then_some(())
    }

    /// A name, which may be empty.
    fn identifier(&mut self) -> &'a str {
        let end = self
            .rest
            .find(|c| !is_name_char(c))
            .unwrap_or(self.rest.len());
        let (name, rest) = self.rest.split_at(end);
        self.rest = rest;
        name
    }

    fn starts_reference(&self) -> bool {
        self.rest.starts_with(['L', 'T', '['])
    }

    fn type_parameters(&mut self) -> Option<Vec<TypeParameter>> {
        let mut parameters = Vec::new();
        if !self.eat('<') {
            return Some(parameters);
        }
        // The first parameter is read even before a `>`, so `<>` declares one with no name.
        loop {
            let name = self.identifier().to_owned();
            let mut bounds = Vec::new();
            if self.eat(':') {
                if self.starts_reference() {
                    bounds.push(self.reference_type()?);
                } else if !self.rest.starts_with(':') {
                    return None;
                }
                while self.eat(':') {
                    bounds.push(self.reference_type()?);
                }
            } else if name.is_empty() && !parameters.is_empty() {
                return None;
            }
            parameters.push(TypeParameter { name, bounds });
            if self.eat('>') {
                break;
            }
        }
        Some(parameters)
    }

    /// Counts one more enclosing level, and refuses one too many.
    fn nest(&mut self) -> Option<()> {
        if self.depth == MAX_NESTING {
            self.refusal = Refusal::TooDeep;
            return None;
        }
        self.depth += 1;
        Some(())
    }

    fn primitive(&mut self) -> Option<ReferenceType> {
        let c = self.rest.chars().next()?;
        matches!(c, 'B' | 'C' | 'D' | 'F' | 'I' | 'J' | 'S' | 'Z').then(|| {
            self.rest = &self.rest[1..];
            ReferenceType::Primitive(c)
        })
    }

    /// A primitive or reference type.
    fn java_type(&mut self) -> Option<ReferenceType> {
        self.primitive().or_else(|| self.reference_type())
    }

    fn reference_type(&mut self) -> Option<ReferenceType> {
        let mut dimensions = 0;
        while self.eat('[') {
            dimensions += 1;
        }
        let element = if dimensions > 0
            && let Some(primitive) = self.primitive()
        {
            primitive
        } else if self.rest.starts_with('L') {
            ReferenceType::Class(self.class_type()?)
        } else {
            self.expect_char('T')?;
            let name = self.identifier().to_owned();
            self.expect_char(';')?;
            ReferenceType::Variable(name)
        };
        Some(if dimensions == 0 {
            element
        } else {
            ReferenceType::Array {
                dimensions,
                element: Box::new(element),
            }
        })
    }

    fn class_type(&mut self) -> Option<ClassType> {
        self.expect_char('L')?;
        let mut name = self.identifier().to_owned();
        while self.eat('/') {
            name.push('/');
            name.push_str(self.identifier());
        }
        let mut arguments = Vec::new();
        let mut inner = Vec::new();
        if self.rest.starts_with('<') {
            arguments = self.type_arguments()?;
            let outside = self.depth;
            while self.eat('.') {
                // Each suffix's type holds the one before it as its owner.
                self.nest()?;
                let name = self.identifier().to_owned();
                let arguments = if self.rest.starts_with('<') {
                    self.type_arguments()?
                } else {
                    Vec::new()
                };
                inner.push((name, arguments));
            }
            self.depth = outside;
        }
        self.expect_char(';')?;
        Some(ClassType {
            name,
            arguments,
            inner,
        })
    }

    fn type_arguments(&mut self) -> Option<Vec<TypeArgument>> {
        self.expect_char('<')?;
        self.nest()?;
        let mut arguments = Vec::new();
        loop {
            arguments.push(if self.eat('*') {
                TypeArgument::Any
            } else if self.eat('+') {
                TypeArgument::Extends(self.reference_type()?)
            } else if self.eat('-') {
                TypeArgument::Super(self.reference_type()?)
            } else {
                TypeArgument::Exact(self.reference_type()?)
            });
            if self.eat('>') {
                break;
            }
        }
        self.depth -= 1;
        Some(arguments)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_jvm_accepts_these_beyond_the_grammar() {
        for signature in [
            "Ljava/lang/Object;xyz",
            "Ljava/lang/Object;;",
            "Ljava/lang/Object;LJ;<",
            "<>Ljava/lang/Object;",
            "<A>Ljava/lang/Object;",
            "<:LB;>Ljava/lang/Object;",
            "<A::LJ;B>Ljava/lang/Object;",
            "<(:LB;>Ljava/lang/Object;",
            "L;",
            "L/Box;",
            "LBox<LBa(\u{a0}se;>;",
            "LBox<LBase;>.;",
            "LOuter<LBase;>..Plain;",
        ] {
            assert!(class_signature(signature).is_ok(), "{signature}");
        }
    }

    #[test]
    fn empty_angle_brackets_declare_one_unnamed_parameter() {
        let signature = class_signature("<>Ljava/lang/Object;").expect("accepted");
        assert_eq!(signature.parameters.len(), 1);
        assert_eq!(signature.parameters[0].name, "");
    }

    #[test]
    fn the_jvm_refuses_these() {
        for signature in [
            "",
            "TA;",
            "[I",
            "LBox<>;",
            "LBox<I>;",
            "LBox<[V>;",
            "LBox<+*>;",
            "<A:>Ljava/lang/Object;",
            "<A::>Ljava/lang/Object;",
            "<A:B>Ljava/lang/Object;",
            "<A;>Ljava/lang/Object;",
            "LOuter.Plain;",
            "LBox<LBa se;>;",
            "LBox<LBa\u{2028}se;>;",
            "Ljava/lang/Object;LJ",
            "Ljava/lang/Object;LI<>;",
        ] {
            assert_eq!(
                class_signature(signature),
                Err(Refusal::Format),
                "{signature}"
            );
        }
    }

    #[test]
    fn the_jvm_reads_the_whole_of_a_method_signature() {
        for signature in [
            "()V",
            "()Vxyz",
            "()BROKEN",
            "<>()V",
            "([I)[[J",
            "()VV",
            "(LNope;TQ;)LNope;^LNope;^TQ;x",
        ] {
            assert!(method_type_parameters(signature).is_ok(), "{signature}");
        }
        for signature in [
            "",
            "BROKEN",
            "Ljava/lang/Object;",
            "<T:Ljava/lang/Object;>BROKEN",
            "<T:Ljava/lang/Object;>",
            "(",
            "()",
            "(Q)V",
            "(V)V",
            "()[V",
            "()V^",
            "()V^I",
            "()V^[LNope;",
            "()LBox<>;",
        ] {
            assert_eq!(
                method_type_parameters(signature),
                Err(Refusal::Format),
                "{signature}"
            );
        }
    }

    #[test]
    fn types_nest_only_so_deep() {
        let arguments =
            |levels: usize| format!("{}LX;{}", "LB<".repeat(levels), ">;".repeat(levels));
        let suffixes = |count: usize| format!("LB<LX;>{};", ".C".repeat(count));
        let bound = usize::try_from(MAX_NESTING).expect("the bound is small");
        for signature in [arguments(bound), suffixes(bound)] {
            assert!(class_signature(&signature).is_ok(), "{signature}");
        }
        for signature in [
            arguments(bound + 1),
            suffixes(bound + 1),
            arguments(20_000),
            suffixes(30_000),
        ] {
            assert_eq!(class_signature(&signature), Err(Refusal::TooDeep));
        }
        // Dimensions take no stack.
        let arrays = format!("LB<{}I>;", "[".repeat(65_000));
        assert!(class_signature(&arrays).is_ok());
    }
}
