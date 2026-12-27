//! Bytecode of the classes the compiler generates for method handles and `VarHandle`s.

use ristretto_classfile::{
    ClassAccessFlags, ClassFile, ConstantPool, Field, FieldAccessFlags, FieldType, JAVA_25, Method,
    MethodAccessFlags,
    attributes::{Annotation, Attribute, Instruction},
};

use crate::{FrontendError, finding::CodeOffsets};
use rustc_hash::FxHashMap;

const CLASS: &str = "java/lang/Class";
const METHOD_TYPE: &str = "java/lang/invoke/MethodType";
/// The stack no generated method goes beyond, besides the arguments it passes on.
const STACK: u16 = 12;

pub(crate) fn class_file_error(e: ristretto_classfile::Error) -> FrontendError {
    FrontendError::from(e)
}

/// A class being generated.
pub(crate) struct Builder {
    pub(crate) class: ClassFile<'static>,
    /// Where each constant stands in the pool, so that one used often has one entry.
    pool: FxHashMap<Constant, u16>,
}

/// A constant that a generated class asks for by its content.
#[derive(PartialEq, Eq, Hash)]
enum Constant {
    Utf8(String),
    Class(String),
    Text(String),
    Field(u16, String, String),
    Method(u16, String, String),
    InterfaceMethod(u16, String, String),
}

/// Instructions being assembled.
#[derive(Default)]
pub(crate) struct Code(pub(crate) Vec<Instruction>);

impl Code {
    pub(crate) fn push(&mut self, instruction: Instruction) {
        self.0.push(instruction);
    }

    /// Runs `body` only if the `boolean` on the stack is true. `body` ends the method.
    pub(crate) fn when(&mut self, body: Code) {
        self.guarded(Instruction::Ifeq, body);
    }

    /// Runs `body` only if the two references on the stack are not one. `body` ends the method.
    pub(crate) fn unless_same(&mut self, body: Code) {
        self.guarded(Instruction::If_acmpeq, body);
    }

    /// Runs `body` only if the two references on the stack are one. `body` ends the method.
    pub(crate) fn when_same(&mut self, body: Code) {
        self.guarded(Instruction::If_acmpne, body);
    }

    /// `branch`, which skips `body` when it jumps.
    pub(crate) fn guarded(&mut self, branch: fn(i16) -> Instruction, body: Code) {
        // The displacement counts from the branch, which is three bytes long.
        let length = CodeOffsets::new(&body.0).byte_offset(body.0.len());
        let displacement = i16::try_from(length + 3).expect("a generated branch is short");
        self.0.push(branch(displacement));
        self.0.extend(body.0);
    }
}

pub(crate) fn load(descriptor: &str, slot: u16) -> Instruction {
    let slot = u8::try_from(slot).expect("parameters take at most 255 slots");
    match descriptor.as_bytes()[0] {
        b'Z' | b'B' | b'C' | b'S' | b'I' => Instruction::Iload(slot),
        b'J' => Instruction::Lload(slot),
        b'F' => Instruction::Fload(slot),
        b'D' => Instruction::Dload(slot),
        _ => Instruction::Aload(slot),
    }
}

pub(crate) fn returns(descriptor: &str) -> Instruction {
    match descriptor.as_bytes()[0] {
        b'V' => Instruction::Return,
        b'Z' | b'B' | b'C' | b'S' | b'I' => Instruction::Ireturn,
        b'J' => Instruction::Lreturn,
        b'F' => Instruction::Freturn,
        b'D' => Instruction::Dreturn,
        _ => Instruction::Areturn,
    }
}

pub(crate) fn store(descriptor: &str, slot: u16) -> Instruction {
    let slot = u8::try_from(slot).expect("a generated method has few locals");
    match descriptor.as_bytes()[0] {
        b'Z' | b'B' | b'C' | b'S' | b'I' => Instruction::Istore(slot),
        b'J' => Instruction::Lstore(slot),
        b'F' => Instruction::Fstore(slot),
        b'D' => Instruction::Dstore(slot),
        _ => Instruction::Astore(slot),
    }
}

pub(crate) fn words(descriptor: &str) -> u16 {
    if matches!(descriptor, "J" | "D") {
        2
    } else {
        1
    }
}

pub(crate) fn is_reference(descriptor: &str) -> bool {
    matches!(descriptor.as_bytes()[0], b'L' | b'[')
}

/// The name a class constant has for the reference type `descriptor`.
pub(crate) fn constant_name(descriptor: &str) -> &str {
    descriptor
        .strip_prefix('L')
        .and_then(|d| d.strip_suffix(';'))
        .unwrap_or(descriptor)
}

/// The descriptor of the type whose class constant is `name`.
pub(crate) fn descriptor_of(name: &str) -> String {
    if name.starts_with('[') {
        name.to_owned()
    } else {
        format!("L{name};")
    }
}

/// A method descriptor's parameter descriptors and return descriptor.
pub(crate) fn split(descriptor: &str) -> (Vec<String>, String) {
    let close = descriptor.find(')').expect("a method descriptor closes");
    let mut rest = &descriptor[1..close];
    let mut parameters = Vec::new();
    while !rest.is_empty() {
        let dimensions = rest.len() - rest.trim_start_matches('[').len();
        let end = if rest[dimensions..].starts_with('L') {
            rest.find(';').expect("a class name ends") + 1
        } else {
            dimensions + 1
        };
        parameters.push(rest[..end].to_owned());
        rest = &rest[end..];
    }
    (parameters, descriptor[close + 1..].to_owned())
}

pub(crate) fn joined(parameters: &[String], result: &str) -> String {
    format!("({}){result}", parameters.concat())
}

impl Builder {
    pub(crate) fn new(
        name: &str,
        superclass: &str,
        interfaces: &[&str],
        access_flags: ClassAccessFlags,
    ) -> Result<Self, FrontendError> {
        let mut cp = ConstantPool::default();
        let this_class = cp.add_class(name).map_err(class_file_error)?;
        let super_class = cp.add_class(superclass).map_err(class_file_error)?;
        let interfaces = interfaces
            .iter()
            .map(|i| cp.add_class(i))
            .collect::<Result<_, _>>()
            .map_err(class_file_error)?;
        Ok(Self {
            pool: FxHashMap::default(),
            class: ClassFile {
                version: JAVA_25,
                constant_pool: cp,
                access_flags,
                this_class,
                super_class,
                interfaces,
                ..ClassFile::default()
            },
        })
    }

    pub(crate) fn final_class(
        name: &str,
        superclass: &str,
        interfaces: &[&str],
    ) -> Result<Self, FrontendError> {
        Self::new(
            name,
            superclass,
            interfaces,
            ClassAccessFlags::PUBLIC | ClassAccessFlags::FINAL | ClassAccessFlags::SUPER,
        )
    }

    /// The pool index of `constant`, which `add` puts there the first time.
    fn constant(
        &mut self,
        constant: Constant,
        add: impl FnOnce(&mut ConstantPool<'static>) -> ristretto_classfile::Result<u16>,
    ) -> Result<u16, FrontendError> {
        if let Some(&index) = self.pool.get(&constant) {
            return Ok(index);
        }
        let index = add(&mut self.class.constant_pool).map_err(class_file_error)?;
        self.pool.insert(constant, index);
        Ok(index)
    }

    fn utf8(&mut self, text: &str) -> Result<u16, FrontendError> {
        self.constant(Constant::Utf8(text.to_owned()), |cp| cp.add_utf8(text))
    }

    pub(crate) fn class(&mut self, name: &str) -> Result<u16, FrontendError> {
        self.constant(Constant::Class(name.to_owned()), |cp| cp.add_class(name))
    }

    /// Pushes the string `text`.
    pub(crate) fn text(&mut self, text: &str) -> Result<Instruction, FrontendError> {
        let index = self.constant(Constant::Text(text.to_owned()), |cp| cp.add_string(text))?;
        Ok(Instruction::Ldc_w(index))
    }

    pub(crate) fn method_ref(
        &mut self,
        owner: &str,
        name: &str,
        descriptor: &str,
        interface: bool,
    ) -> Result<u16, FrontendError> {
        let owner = self.class(owner)?;
        let (n, d) = (name.to_owned(), descriptor.to_owned());
        if interface {
            self.constant(Constant::InterfaceMethod(owner, n, d), |cp| {
                cp.add_interface_method_ref(owner, name, descriptor)
            })
        } else {
            self.constant(Constant::Method(owner, n, d), |cp| {
                cp.add_method_ref(owner, name, descriptor)
            })
        }
    }

    pub(crate) fn call_static(
        &mut self,
        code: &mut Code,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Result<(), FrontendError> {
        let method = self.method_ref(owner, name, descriptor, false)?;
        code.push(Instruction::Invokestatic(method));
        Ok(())
    }

    pub(crate) fn call_special(
        &mut self,
        code: &mut Code,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Result<(), FrontendError> {
        let method = self.method_ref(owner, name, descriptor, false)?;
        code.push(Instruction::Invokespecial(method));
        Ok(())
    }

    pub(crate) fn field_ref(
        &mut self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Result<u16, FrontendError> {
        let owner = self.class(owner)?;
        self.constant(
            Constant::Field(owner, name.to_owned(), descriptor.to_owned()),
            |cp| cp.add_field_ref(owner, name, descriptor),
        )
    }

    /// Pushes the `Class` object of the type `descriptor`.
    pub(crate) fn class_object(
        &mut self,
        code: &mut Code,
        descriptor: &str,
    ) -> Result<(), FrontendError> {
        let boxed = match descriptor.as_bytes()[0] {
            b'Z' => "java/lang/Boolean",
            b'B' => "java/lang/Byte",
            b'C' => "java/lang/Character",
            b'S' => "java/lang/Short",
            b'I' => "java/lang/Integer",
            b'J' => "java/lang/Long",
            b'F' => "java/lang/Float",
            b'D' => "java/lang/Double",
            b'V' => "java/lang/Void",
            _ => {
                let class = self.class(constant_name(descriptor))?;
                code.push(Instruction::Ldc_w(class));
                return Ok(());
            }
        };
        let field = self.field_ref(boxed, "TYPE", "Ljava/lang/Class;")?;
        code.push(Instruction::Getstatic(field));
        Ok(())
    }

    /// Pushes the `MethodType` of `descriptor`.
    pub(crate) fn method_type(
        &mut self,
        code: &mut Code,
        descriptor: &str,
    ) -> Result<(), FrontendError> {
        let (parameters, result) = split(descriptor);
        self.class_object(code, &result)?;
        code.push(push_small(parameters.len()));
        let class = self.class(CLASS)?;
        code.push(Instruction::Anewarray(class));
        for (i, parameter) in parameters.iter().enumerate() {
            code.push(Instruction::Dup);
            code.push(push_small(i));
            self.class_object(code, parameter)?;
            code.push(Instruction::Aastore);
        }
        self.call_static(
            code,
            METHOD_TYPE,
            "methodType",
            "(Ljava/lang/Class;[Ljava/lang/Class;)Ljava/lang/invoke/MethodType;",
        )
    }

    pub(crate) fn field(&mut self, name: &str, descriptor: &str) -> Result<(), FrontendError> {
        let name_index = self.utf8(name)?;
        let descriptor_index = self.utf8(descriptor)?;
        let field_type = FieldType::parse(descriptor).map_err(class_file_error)?;
        self.class.fields.push(Field {
            access_flags: FieldAccessFlags::PRIVATE | FieldAccessFlags::FINAL,
            name_index,
            descriptor_index,
            field_type,
            attributes: Vec::new(),
        });
        Ok(())
    }

    /// Has the method last declared ask its callers to take it in, as `@brolga.internal.Inline`
    /// does.
    pub(crate) fn request_inline(&mut self) -> Result<(), FrontendError> {
        let cp = &mut self.class.constant_pool;
        let name_index = cp
            .add_utf8("RuntimeInvisibleAnnotations")
            .map_err(class_file_error)?;
        let type_index = cp
            .add_utf8(crate::lifter::INLINE_ANNOTATION)
            .map_err(class_file_error)?;
        let method = self
            .class
            .methods
            .last_mut()
            .expect("a method was declared");
        method
            .attributes
            .push(Attribute::RuntimeInvisibleAnnotations {
                name_index,
                annotations: vec![Annotation {
                    type_index,
                    elements: Vec::new(),
                }],
            });
        Ok(())
    }

    /// Declares a method, with `code` and its local count unless it is abstract.
    pub(crate) fn method(
        &mut self,
        access_flags: MethodAccessFlags,
        name: &str,
        descriptor: &str,
        body: Option<(Code, u16)>,
    ) -> Result<(), FrontendError> {
        let name_index = self.utf8(name)?;
        let descriptor_index = self.utf8(descriptor)?;
        let attributes = match body {
            Some((code, max_locals)) => vec![Attribute::Code {
                name_index: self.utf8("Code")?,
                max_stack: STACK + max_locals,
                max_locals,
                code: code.0,
                exception_table: Vec::new(),
                attributes: Vec::new(),
            }],
            None => Vec::new(),
        };
        self.class.methods.push(Method {
            access_flags,
            name_index,
            descriptor_index,
            attributes,
        });
        Ok(())
    }
}

pub(crate) fn push_small(value: usize) -> Instruction {
    match value {
        0 => Instruction::Iconst_0,
        1 => Instruction::Iconst_1,
        2 => Instruction::Iconst_2,
        3 => Instruction::Iconst_3,
        4 => Instruction::Iconst_4,
        5 => Instruction::Iconst_5,
        v => Instruction::Sipush(i16::try_from(v).expect("at most 255 parameters")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn interned_pool_entries_keep_member_kinds_and_descriptors_distinct() {
        let mut builder = Builder::final_class("Pool", "java/lang/Object", &[]).unwrap();
        let class = builder.class("C").unwrap();
        let text = builder.text("C").unwrap();
        let method = builder.method_ref("C", "m", "()V", false).unwrap();
        let interface = builder.method_ref("C", "m", "()V", true).unwrap();
        let returning = builder.method_ref("C", "m", "()I", false).unwrap();
        let field = builder.field_ref("C", "f", "I").unwrap();
        let wide = builder.field_ref("C", "f", "J").unwrap();
        let utf8 = builder.utf8("Code").unwrap();
        assert_ne!(method, interface);
        assert_ne!(method, returning);
        assert_ne!(method, builder.method_ref("D", "m", "()V", false).unwrap());
        assert_ne!(method, builder.method_ref("C", "n", "()V", false).unwrap());
        assert_ne!(field, wide);
        assert_ne!(field, builder.field_ref("D", "f", "I").unwrap());
        assert_ne!(field, builder.field_ref("C", "g", "I").unwrap());
        assert_ne!(text, Instruction::Ldc_w(class));
        let entries = builder.class.constant_pool.len();
        for _ in 0..100 {
            assert_eq!(builder.class("C").unwrap(), class);
            assert_eq!(builder.text("C").unwrap(), text);
            assert_eq!(builder.method_ref("C", "m", "()V", false).unwrap(), method);
            assert_eq!(
                builder.method_ref("C", "m", "()V", true).unwrap(),
                interface
            );
            assert_eq!(
                builder.method_ref("C", "m", "()I", false).unwrap(),
                returning
            );
            assert_eq!(builder.field_ref("C", "f", "I").unwrap(), field);
            assert_eq!(builder.field_ref("C", "f", "J").unwrap(), wide);
            assert_eq!(builder.utf8("Code").unwrap(), utf8);
        }
        assert_eq!(builder.class.constant_pool.len(), entries);
    }
}
