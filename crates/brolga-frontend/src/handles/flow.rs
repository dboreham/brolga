//! Where the arguments of a call come from, followed through one method's bytecode: a class
//! literal, a parameter the method never stores to, a constant string or method type, or
//! anything else.

use ristretto_classfile::{
    Constant, ConstantPool,
    attributes::{ExceptionTableEntry, Instruction},
};

use super::{
    LOOKUP, METHOD_HANDLES,
    var_handles::{ARRAY_FACTORY, BUFFER_FACTORY, FACTORY, View},
};
use crate::{
    FrontendError,
    descriptor::{JvmType, parse_field_descriptor, parse_method_descriptor},
    finding::CodeOffsets,
};

const VAR_HANDLE: &str = "java/lang/invoke/VarHandle";
const BYTE_ORDER: &str = "java/nio/ByteOrder";

/// One local or operand stack entry.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) enum Value {
    Other,
    /// The null constant.
    Null,
    /// A `long` or `double`, which `pop2` and the `dup` forms treat as one entry of two words.
    Wide,
    /// A class literal, by the name its constant has.
    Class(String),
    /// The parameter in this local slot.
    Param(u16),
    /// A string constant.
    Text(String),
    /// An `int` constant.
    Int(i32),
    /// The `TYPE` field of a box class, by the descriptor of its primitive type.
    Primitive(char),
    /// A `Class[]` that only this method's stack holds, by the instruction that made it.
    Array(usize, Vec<Value>),
    /// A list that `List.of` made of these values, which nothing can change.
    List(Vec<Value>),
    /// A method type, by its descriptor.
    Type(String),
    /// A static field that holds a `VarHandle`, by the class and name of the reference to it.
    Held(String, String),
    /// What a `findVarHandle` or `findStaticVarHandle` with constant arguments returns.
    Found(Box<Found>),
    /// A constant of `ByteOrder`: whether it is the big-endian one.
    Order(bool),
    /// What `byteArrayViewVarHandle` with constant arguments returns, and whether it is exact.
    View(View, bool),
    /// The same for `byteBufferViewVarHandle`.
    BufferView(View, bool),
    /// What `arrayElementVarHandle` of a constant array class returns: the descriptor of the
    /// element type, and whether the handle is exact.
    Element(String, bool),
}

/// The arguments of a `VarHandle` lookup that are all constants, and the behaviour asked of the
/// handle it returns.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) struct Found {
    pub(super) class: String,
    pub(super) name: String,
    /// The descriptor of the field's type.
    pub(super) descriptor: String,
    pub(super) is_static: bool,
    pub(super) exact: bool,
}

/// The descriptor of the type that a `Class` value stands for.
pub(super) fn field_descriptor(class: &Value) -> Option<String> {
    Some(match class {
        Value::Class(name) if name.starts_with('[') => name.clone(),
        Value::Class(name) => format!("L{name};"),
        Value::Primitive(letter) => letter.to_string(),
        _ => return None,
    })
}

/// The method type that `MethodType.methodType` makes of `arguments`, the return type first,
/// when every one is a class literal.
fn method_type(arguments: &[Value]) -> Value {
    let Some((returned, parameters)) = arguments.split_first() else {
        return Value::Other;
    };
    let mut descriptor = String::from("(");
    for parameter in parameters {
        let classes = match parameter {
            Value::Array(_, items) | Value::List(items) => items.as_slice(),
            _ => std::slice::from_ref(parameter),
        };
        for class in classes {
            let Some(of) = field_descriptor(class) else {
                return Value::Other;
            };
            descriptor.push_str(&of);
        }
    }
    let Some(of) = field_descriptor(returned) else {
        return Value::Other;
    };
    descriptor.push(')');
    descriptor.push_str(&of);
    Value::Type(descriptor)
}

#[derive(Debug, Clone)]
struct State {
    locals: Vec<Value>,
    stack: Vec<Value>,
}

impl State {
    /// Joins `other` into this state, and says whether that changed it. A value only ever
    /// moves to `Other`, so a fixed point takes at most one change per entry.
    ///
    /// An entry that differs may still be an array that another entry holds, and what happens to
    /// it later would go unseen. So the arrays of such an entry are forgotten in every entry.
    fn join(&mut self, other: &State) -> bool {
        let mut lost = Vec::new();
        let locals = self.locals.iter().zip(&other.locals);
        for (mine, theirs) in locals.chain(self.stack.iter().zip(&other.stack)) {
            if mine != theirs {
                lost.extend([mine, theirs].into_iter().filter_map(|value| match value {
                    Value::Array(made, _) => Some(*made),
                    _ => None,
                }));
            }
        }
        let mut changed = false;
        let entries = self.locals.iter_mut().zip(&other.locals);
        for (mine, theirs) in entries.chain(self.stack.iter_mut().zip(&other.stack)) {
            let forgotten = matches!(mine, Value::Array(made, _) if lost.contains(made));
            if (mine != theirs || forgotten) && *mine != Value::Other {
                *mine = Value::Other;
                changed = true;
            }
        }
        changed
    }

    fn pop(&mut self) -> Value {
        self.stack.pop().unwrap_or(Value::Other)
    }

    /// Forgets what `value` holds, in every copy, when it is an array: the program is about to
    /// let something else hold it, which may write to it. Returns what to keep of the value.
    fn publish(&mut self, value: Value) -> Value {
        let Value::Array(made, _) = value else {
            return value;
        };
        for entry in self.stack.iter_mut().chain(&mut self.locals) {
            if matches!(entry, Value::Array(other, _) if *other == made) {
                *entry = Value::Other;
            }
        }
        Value::Other
    }

    /// Pops a value that goes somewhere other than the stack.
    fn pop_published(&mut self) -> Value {
        let value = self.pop();
        self.publish(value)
    }

    fn drop(&mut self, count: usize) {
        for _ in 0..count {
            self.pop();
        }
    }

    fn push(&mut self, value: Value) {
        self.stack.push(value);
    }

    fn push_of(&mut self, ty: &JvmType) {
        self.push(match ty {
            JvmType::Long | JvmType::Double => Value::Wide,
            _ => Value::Other,
        });
    }

    fn forget_local(&mut self, slot: usize) {
        if let Some(local) = self.locals.get_mut(slot) {
            *local = Value::Other;
        }
    }

    fn load(&mut self, slot: usize) {
        let value = self.locals.get(slot).cloned().unwrap_or(Value::Other);
        self.push(value);
    }

    /// `aastore`: what is stored in an array made here is part of every copy of it.
    fn store_element(&mut self) {
        let (value, index, array) = (self.pop_published(), self.pop(), self.pop());
        let Value::Array(made, mut items) = array else {
            return;
        };
        let at = match index {
            Value::Int(at) => usize::try_from(at).ok().filter(|&at| at < items.len()),
            _ => None,
        };
        let filled = match at {
            Some(at) => {
                items[at] = value;
                Value::Array(made, items)
            }
            None => Value::Other,
        };
        for entry in &mut self.stack {
            if matches!(entry, Value::Array(other, _) if *other == made) {
                *entry = filled.clone();
            }
        }
    }

    fn store(&mut self, slot: usize) {
        let value = self.pop_published();
        if let Some(local) = self.locals.get_mut(slot) {
            *local = value;
        }
    }

    /// Takes the top values that hold `words` words, top first.
    fn take(&mut self, words: usize) -> Vec<Value> {
        let mut taken = Vec::new();
        let mut held = 0;
        while held < words {
            let value = self.pop();
            held += if value == Value::Wide { 2 } else { 1 };
            taken.push(value);
        }
        taken
    }

    /// `dup` and its forms: copies the top `words` words below the `under` words beneath them.
    fn duplicate(&mut self, words: usize, under: usize) {
        let top = self.take(words);
        let below = self.take(under);
        self.stack.extend(top.iter().rev().cloned());
        self.stack.extend(below.into_iter().rev());
        self.stack.extend(top.into_iter().rev());
    }
}

/// The local slot a store or `iinc` writes.
fn stored_slot(instruction: &Instruction) -> Option<usize> {
    use Instruction as I;
    Some(match instruction {
        I::Istore(s) | I::Lstore(s) | I::Fstore(s) | I::Dstore(s) | I::Astore(s) => usize::from(*s),
        I::Istore_w(s) | I::Lstore_w(s) | I::Fstore_w(s) | I::Dstore_w(s) | I::Astore_w(s) => {
            usize::from(*s)
        }
        I::Iinc(s, _) => usize::from(*s),
        I::Iinc_w(s, _) => usize::from(*s),
        I::Istore_0 | I::Lstore_0 | I::Fstore_0 | I::Dstore_0 | I::Astore_0 => 0,
        I::Istore_1 | I::Lstore_1 | I::Fstore_1 | I::Dstore_1 | I::Astore_1 => 1,
        I::Istore_2 | I::Lstore_2 | I::Fstore_2 | I::Dstore_2 | I::Astore_2 => 2,
        I::Istore_3 | I::Lstore_3 | I::Fstore_3 | I::Dstore_3 | I::Astore_3 => 3,
        _ => return None,
    })
}

/// A method's code, as the analysis reads it.
pub(super) struct Code<'a, 'c> {
    pub(super) cp: &'a ConstantPool<'c>,
    pub(super) instructions: &'a [Instruction],
    pub(super) handlers: &'a [ExceptionTableEntry],
    pub(super) max_locals: u16,
    /// The local slot of each parameter, `this` included.
    pub(super) parameter_slots: Vec<u16>,
}

/// For each instruction of `calls`, the values on the operand stack before it, bottom first.
/// `None` for one that no path reaches.
pub(super) fn stacks_before(
    code: &Code<'_, '_>,
    calls: &[usize],
) -> Result<Vec<Option<Vec<Value>>>, FrontendError> {
    let offsets = CodeOffsets::new(code.instructions);
    let mut locals = vec![Value::Other; usize::from(code.max_locals)];
    let stored: Vec<usize> = code.instructions.iter().filter_map(stored_slot).collect();
    for &slot in &code.parameter_slots {
        if !stored.contains(&usize::from(slot))
            && let Some(local) = locals.get_mut(usize::from(slot))
        {
            *local = Value::Param(slot);
        }
    }

    let mut states: Vec<Option<State>> = vec![None; code.instructions.len()];
    let mut work = Vec::new();
    let flow =
        |states: &mut Vec<Option<State>>, work: &mut Vec<usize>, to: usize, state: &State| {
            let Some(slot) = states.get_mut(to) else {
                return;
            };
            match slot {
                Some(held) => {
                    if held.join(state) {
                        work.push(to);
                    }
                }
                None => {
                    *slot = Some(state.clone());
                    work.push(to);
                }
            }
        };
    let entry = State {
        locals,
        stack: Vec::new(),
    };
    flow(&mut states, &mut work, 0, &entry);

    let mut handlers = Vec::with_capacity(code.handlers.len());
    for handler in code.handlers {
        handlers.push((
            offsets.index_at(i64::from(handler.range_pc.start))?,
            offsets.index_at(i64::from(handler.range_pc.end))?,
            offsets.index_at(i64::from(handler.handler_pc))?,
        ));
    }

    while let Some(at) = work.pop() {
        let mut state = states[at].clone().expect("queued with a state");
        for &(start, end, handler) in &handlers {
            if (start..end).contains(&at) {
                let caught = State {
                    locals: state.locals.clone(),
                    stack: vec![Value::Other],
                };
                flow(&mut states, &mut work, handler, &caught);
            }
        }
        let instruction = &code.instructions[at];
        step(code.cp, at, instruction, &mut state)?;
        for displacement in instruction.branch_offsets() {
            let to = offsets.branch_target(at, displacement)?;
            flow(&mut states, &mut work, to, &state);
        }
        use Instruction as I;
        if !matches!(
            instruction,
            I::Goto(_)
                | I::Goto_w(_)
                | I::Tableswitch(_)
                | I::Lookupswitch(_)
                | I::Ireturn
                | I::Lreturn
                | I::Freturn
                | I::Dreturn
                | I::Areturn
                | I::Return
                | I::Athrow
        ) {
            flow(&mut states, &mut work, at + 1, &state);
        }
    }
    Ok(calls
        .iter()
        .map(|&at| states[at].as_ref().map(|state| state.stack.clone()))
        .collect())
}

/// The handle that the call of `class.name` on `stack` returns, when the constants say which.
fn handle_made(class: &str, name: &str, stack: &[Value]) -> Option<Value> {
    if class == VAR_HANDLE {
        let exact = match name {
            "withInvokeExactBehavior" => true,
            "withInvokeBehavior" => false,
            _ => return None,
        };
        return match stack.last()? {
            Value::Found(found) => {
                let mut found = found.clone();
                found.exact = exact;
                Some(Value::Found(found))
            }
            Value::View(view, _) => Some(Value::View(*view, exact)),
            Value::BufferView(view, _) => Some(Value::BufferView(*view, exact)),
            Value::Element(of, _) => Some(Value::Element(of.clone(), exact)),
            _ => None,
        };
    }
    let is_static = match name {
        "findVarHandle" => false,
        "findStaticVarHandle" => true,
        _ => return None,
    };
    let [.., Value::Class(class_name), Value::Text(field), of] = stack else {
        return None;
    };
    (class == LOOKUP).then(|| {
        Some(Value::Found(Box::new(Found {
            class: class_name.clone(),
            name: field.clone(),
            descriptor: field_descriptor(of)?,
            is_static,
            exact: false,
        })))
    })?
}

/// What a call of `ByteOrder.nativeOrder` or of a `MethodHandles` factory of handles of arrays
/// on `stack` returns, when the constants say.
fn factory_made(
    cp: &ConstantPool<'_>,
    index: u16,
    stack: &[Value],
) -> Result<Option<Value>, FrontendError> {
    let Ok((class, name_and_type)) = cp.try_get_method_ref(index) else {
        return Ok(None);
    };
    let name = cp.try_get_name_and_type(*name_and_type)?.0;
    let class = cp.try_get_class(*class)?.to_str_lossy();
    let name = cp.try_get_utf8(*name)?.to_str_lossy();
    // Every target the compiler supports is little-endian, as `nativeOrder` says.
    if class == BYTE_ORDER && name == "nativeOrder" {
        return Ok(Some(Value::Order(false)));
    }
    if class == METHOD_HANDLES && name == ARRAY_FACTORY {
        let Some(Value::Class(array)) = stack.last() else {
            return Ok(None);
        };
        return Ok(array
            .strip_prefix('[')
            .map(|of| Value::Element(of.to_owned(), false)));
    }
    let made = match &*name {
        FACTORY => Value::View,
        BUFFER_FACTORY => Value::BufferView,
        _ => return Ok(None),
    };
    if class != METHOD_HANDLES {
        return Ok(None);
    }
    let [.., Value::Class(array), Value::Order(big_endian)] = stack else {
        return Ok(None);
    };
    Ok(array
        .strip_prefix('[')
        .and_then(|of| View::of(of, *big_endian))
        .map(|view| made(view, false)))
}

/// What `instruction` does to the locals and the stack.
fn step(
    cp: &ConstantPool<'_>,
    at: usize,
    instruction: &Instruction,
    state: &mut State,
) -> Result<(), FrontendError> {
    use Instruction as I;
    use Value::{Other, Wide};
    let constant = |state: &mut State, index: u16| -> Result<(), FrontendError> {
        state.push(match cp.try_get(index)? {
            Constant::Class(_) => {
                Value::Class(cp.try_get_class(index)?.to_str_lossy().into_owned())
            }
            Constant::Long(_) | Constant::Double(_) => Wide,
            Constant::String(text) => {
                // A string with a lone surrogate has no exact copy here.
                let text = cp.try_get_utf8(*text)?;
                let copy = text.to_str_lossy();
                if text.to_utf16()?.into_iter().eq(copy.encode_utf16()) {
                    Value::Text(copy.into_owned())
                } else {
                    Other
                }
            }
            Constant::Integer(value) => Value::Int(*value),
            Constant::MethodType(descriptor) => {
                Value::Type(cp.try_get_utf8(*descriptor)?.to_str_lossy().into_owned())
            }
            _ => Other,
        });
        Ok(())
    };
    let field = |index: u16| -> Result<JvmType, FrontendError> {
        let (_, name_and_type) = cp.try_get_field_ref(index)?;
        let (_, descriptor) = cp.try_get_name_and_type(*name_and_type)?;
        parse_field_descriptor(&cp.try_get_utf8(*descriptor)?.to_str_lossy())
    };
    let invoke =
        |state: &mut State, name_and_type: u16, receiver: bool| -> Result<(), FrontendError> {
            let (_, descriptor) = cp.try_get_name_and_type(name_and_type)?;
            let signature = parse_method_descriptor(&cp.try_get_utf8(*descriptor)?.to_str_lossy())?;
            for _ in 0..signature.params.len() + usize::from(receiver) {
                state.pop_published();
            }
            if let Some(ty) = &signature.return_type {
                state.push_of(ty);
            }
            Ok(())
        };
    match instruction {
        I::Iconst_0 => state.push(Value::Int(0)),
        I::Iconst_1 => state.push(Value::Int(1)),
        I::Iconst_2 => state.push(Value::Int(2)),
        I::Iconst_3 => state.push(Value::Int(3)),
        I::Iconst_4 => state.push(Value::Int(4)),
        I::Iconst_5 => state.push(Value::Int(5)),
        I::Bipush(value) => state.push(Value::Int(i32::from(*value))),
        I::Sipush(value) => state.push(Value::Int(i32::from(*value))),
        I::Aconst_null => state.push(Value::Null),
        I::Iconst_m1 | I::Fconst_0 | I::Fconst_1 | I::Fconst_2 | I::New(_) => state.push(Other),
        I::Lconst_0 | I::Lconst_1 | I::Dconst_0 | I::Dconst_1 => state.push(Wide),
        I::Ldc(index) => constant(state, u16::from(*index))?,
        I::Ldc_w(index) | I::Ldc2_w(index) => constant(state, *index)?,
        I::Iload(s) | I::Fload(s) | I::Aload(s) => state.load(usize::from(*s)),
        I::Iload_w(s) | I::Fload_w(s) | I::Aload_w(s) => state.load(usize::from(*s)),
        I::Iload_0 | I::Fload_0 | I::Aload_0 => state.load(0),
        I::Iload_1 | I::Fload_1 | I::Aload_1 => state.load(1),
        I::Iload_2 | I::Fload_2 | I::Aload_2 => state.load(2),
        I::Iload_3 | I::Fload_3 | I::Aload_3 => state.load(3),
        I::Lload(_)
        | I::Dload(_)
        | I::Lload_w(_)
        | I::Dload_w(_)
        | I::Lload_0
        | I::Lload_1
        | I::Lload_2
        | I::Lload_3
        | I::Dload_0
        | I::Dload_1
        | I::Dload_2
        | I::Dload_3 => state.push(Wide),
        I::Iaload | I::Faload | I::Aaload | I::Baload | I::Caload | I::Saload => {
            state.drop(2);
            state.push(Other);
        }
        I::Laload | I::Daload => {
            state.drop(2);
            state.push(Wide);
        }
        I::Aastore => state.store_element(),
        I::Iastore
        | I::Lastore
        | I::Fastore
        | I::Dastore
        | I::Bastore
        | I::Castore
        | I::Sastore => state.drop(3),
        I::Pop => state.drop(1),
        I::Pop2 => {
            state.take(2);
        }
        I::Dup => state.duplicate(1, 0),
        I::Dup_x1 => state.duplicate(1, 1),
        I::Dup_x2 => state.duplicate(1, 2),
        I::Dup2 => state.duplicate(2, 0),
        I::Dup2_x1 => state.duplicate(2, 1),
        I::Dup2_x2 => state.duplicate(2, 2),
        I::Swap => {
            let (top, under) = (state.pop(), state.pop());
            state.push(top);
            state.push(under);
        }
        I::Iadd
        | I::Fadd
        | I::Isub
        | I::Fsub
        | I::Imul
        | I::Fmul
        | I::Idiv
        | I::Fdiv
        | I::Irem
        | I::Frem
        | I::Ishl
        | I::Ishr
        | I::Iushr
        | I::Iand
        | I::Ior
        | I::Ixor
        | I::Lcmp
        | I::Fcmpl
        | I::Fcmpg
        | I::Dcmpl
        | I::Dcmpg => {
            state.drop(2);
            state.push(Other);
        }
        I::Ladd
        | I::Dadd
        | I::Lsub
        | I::Dsub
        | I::Lmul
        | I::Dmul
        | I::Ldiv
        | I::Ddiv
        | I::Lrem
        | I::Drem
        | I::Lshl
        | I::Lshr
        | I::Lushr
        | I::Land
        | I::Lor
        | I::Lxor => {
            state.drop(2);
            state.push(Wide);
        }
        I::I2l | I::I2d | I::F2l | I::F2d | I::L2d | I::D2l => {
            state.drop(1);
            state.push(Wide);
        }
        I::L2i | I::L2f | I::D2i | I::D2f | I::I2f | I::F2i | I::I2b | I::I2c | I::I2s => {
            state.drop(1);
            state.push(Other);
        }
        I::Ifeq(_)
        | I::Ifne(_)
        | I::Iflt(_)
        | I::Ifge(_)
        | I::Ifgt(_)
        | I::Ifle(_)
        | I::Ifnull(_)
        | I::Ifnonnull(_)
        | I::Tableswitch(_)
        | I::Lookupswitch(_)
        | I::Monitorenter
        | I::Monitorexit => state.drop(1),
        I::If_icmpeq(_)
        | I::If_icmpne(_)
        | I::If_icmplt(_)
        | I::If_icmpge(_)
        | I::If_icmpgt(_)
        | I::If_icmple(_)
        | I::If_acmpeq(_)
        | I::If_acmpne(_) => state.drop(2),
        I::Getstatic(index) => {
            let (class, name_and_type) = cp.try_get_field_ref(*index)?;
            let name = *cp.try_get_name_and_type(*name_and_type)?.0;
            let primitive = match &*cp.try_get_class(*class)?.to_str_lossy() {
                _ if cp.try_get_utf8(name)?.to_str_lossy() != "TYPE" => None,
                "java/lang/Boolean" => Some('Z'),
                "java/lang/Byte" => Some('B'),
                "java/lang/Character" => Some('C'),
                "java/lang/Short" => Some('S'),
                "java/lang/Integer" => Some('I'),
                "java/lang/Long" => Some('J'),
                "java/lang/Float" => Some('F'),
                "java/lang/Double" => Some('D'),
                "java/lang/Void" => Some('V'),
                _ => None,
            };
            let ty = field(*index)?;
            match primitive {
                Some(letter) => state.push(Value::Primitive(letter)),
                None if matches!(&ty, JvmType::Reference(of) if of == VAR_HANDLE) => {
                    state.push(Value::Held(
                        cp.try_get_class(*class)?.to_str_lossy().into_owned(),
                        cp.try_get_utf8(name)?.to_str_lossy().into_owned(),
                    ));
                }
                // A field of another class with a constant's name holds whatever it holds.
                None if cp.try_get_class(*class)?.to_str_lossy() == BYTE_ORDER
                    && matches!(&ty, JvmType::Reference(of) if of == BYTE_ORDER) =>
                {
                    match &*cp.try_get_utf8(name)?.to_str_lossy() {
                        "BIG_ENDIAN" => state.push(Value::Order(true)),
                        "LITTLE_ENDIAN" => state.push(Value::Order(false)),
                        _ => state.push_of(&ty),
                    }
                }
                None => state.push_of(&ty),
            }
        }
        I::Putstatic(_) => {
            state.pop_published();
        }
        I::Getfield(index) => {
            state.drop(1);
            state.push_of(&field(*index)?);
        }
        I::Putfield(_) => {
            state.pop_published();
            state.drop(1);
        }
        I::Invokevirtual(index) | I::Invokespecial(index) => {
            let (class, name_and_type) = cp.try_get_method_ref(*index)?;
            let name_and_type = *name_and_type;
            let name = cp.try_get_name_and_type(name_and_type)?.0;
            let made = handle_made(
                &cp.try_get_class(*class)?.to_str_lossy(),
                &cp.try_get_utf8(*name)?.to_str_lossy(),
                &state.stack,
            );
            invoke(state, name_and_type, true)?;
            if let Some(made) = made {
                state.pop();
                state.push(made);
            }
        }
        I::Invokestatic(index) => {
            let made = factory_made(cp, *index, &state.stack)?;
            let name_and_type = match cp.try_get(*index)? {
                Constant::InterfaceMethodRef {
                    class_index,
                    name_and_type_index,
                } => {
                    let (name, descriptor) = cp.try_get_name_and_type(*name_and_type_index)?;
                    if &*cp.try_get_class(*class_index)?.to_str_lossy() == "java/util/List"
                        && cp.try_get_utf8(*name)?.to_str_lossy() == "of"
                    {
                        // The overloads that take each element as an argument of its own.
                        let descriptor = cp.try_get_utf8(*descriptor)?.to_str_lossy();
                        let parameters = parse_method_descriptor(&descriptor)?.params;
                        if parameters.iter().all(|parameter| {
                            matches!(parameter, JvmType::Reference(name) if name == "java/lang/Object")
                        }) {
                            let mut elements = state.take(parameters.len());
                            elements.reverse();
                            let elements = elements
                                .into_iter()
                                .map(|element| state.publish(element))
                                .collect();
                            state.push(Value::List(elements));
                            return Ok(());
                        }
                    }
                    *name_and_type_index
                }
                _ => {
                    let (class, name_and_type) = cp.try_get_method_ref(*index)?;
                    let (name, descriptor) = cp.try_get_name_and_type(*name_and_type)?;
                    let descriptor = cp.try_get_utf8(*descriptor)?.to_str_lossy();
                    if &*cp.try_get_class(*class)?.to_str_lossy() == "java/lang/invoke/MethodType"
                        && cp.try_get_utf8(*name)?.to_str_lossy() == "methodType"
                    {
                        // The overloads that take only classes and class arrays.
                        let parameters = parse_method_descriptor(&descriptor)?.params;
                        let classes = parameters.iter().all(|parameter| {
                            matches!(parameter, JvmType::Reference(name)
                                if name == "java/lang/Class" || name == "[Ljava/lang/Class;"
                                    || name == "java/util/List")
                        });
                        if classes {
                            let mut arguments = state.take(parameters.len());
                            arguments.reverse();
                            state.push(method_type(&arguments));
                            return Ok(());
                        }
                    }
                    *name_and_type
                }
            };
            invoke(state, name_and_type, false)?;
            if let Some(made) = made {
                state.pop();
                state.push(made);
            }
        }
        I::Invokeinterface(index, _) => {
            invoke(state, *cp.try_get_interface_method_ref(*index)?.1, true)?;
        }
        I::Invokedynamic(index) => {
            let Constant::InvokeDynamic {
                name_and_type_index,
                ..
            } = cp.try_get(*index)?
            else {
                return Ok(());
            };
            invoke(state, *name_and_type_index, false)?;
        }
        I::Anewarray(class) if &*cp.try_get_class(*class)?.to_str_lossy() == "java/lang/Class" => {
            // A method takes at most 255 parameters.
            let length = state.pop();
            // An array this instruction made before is another one, which a store to the new
            // one leaves alone.
            state.publish(Value::Array(at, Vec::new()));
            let made = match length {
                Value::Int(length @ 0..=255) => Value::Array(at, vec![Other; length as usize]),
                _ => Other,
            };
            state.push(made);
        }
        I::Newarray(_) | I::Anewarray(_) | I::Arraylength | I::Instanceof(_) => {
            state.drop(1);
            state.push(Other);
        }
        I::Multianewarray(_, dimensions) => {
            state.drop(usize::from(*dimensions));
            state.push(Other);
        }
        I::Istore(_)
        | I::Lstore(_)
        | I::Fstore(_)
        | I::Dstore(_)
        | I::Astore(_)
        | I::Istore_w(_)
        | I::Lstore_w(_)
        | I::Fstore_w(_)
        | I::Dstore_w(_)
        | I::Astore_w(_)
        | I::Istore_0
        | I::Lstore_0
        | I::Fstore_0
        | I::Dstore_0
        | I::Astore_0
        | I::Istore_1
        | I::Lstore_1
        | I::Fstore_1
        | I::Dstore_1
        | I::Astore_1
        | I::Istore_2
        | I::Lstore_2
        | I::Fstore_2
        | I::Dstore_2
        | I::Astore_2
        | I::Istore_3
        | I::Lstore_3
        | I::Fstore_3
        | I::Dstore_3
        | I::Astore_3 => {
            state.store(stored_slot(instruction).expect("a store names a slot"));
        }
        I::Iinc(slot, _) => state.forget_local(usize::from(*slot)),
        I::Iinc_w(slot, _) => state.forget_local(usize::from(*slot)),
        I::Ineg => {
            state.drop(1);
            state.push(Other);
        }
        // The rest change no entry that matters: the other negations, `checkcast`,
        // jumps, returns and `athrow`.
        _ => {}
    }
    Ok(())
}
