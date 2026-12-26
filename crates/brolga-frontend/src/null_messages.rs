//! The text of the `NullPointerException` each dereferencing instruction of a program method can
//! raise, as JEP 358 describes it and HotSpot prints it. It is read from the lifted values, whose
//! defining instructions name where a null came from.

use std::{cell::RefCell, collections::BTreeSet, ops::Range};

use pliron::{context::Context, operation::Operation, value::Value};

use crate::java_dialect::JavaUpcastOp;
use ristretto_classfile::{Constant, ConstantPool, attributes::Instruction};
use rustc_hash::{FxHashMap, FxHashSet};

/// How many names deep a description goes. An array index does not count.
const MAX_DEPTH: u32 = 5;

/// The most parts one description has, which bounds the work a hostile class file can ask for.
const MAX_PARTS: usize = 256;

/// What the failing instruction was doing.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum NullAction {
    /// `Cannot invoke "<method>"`.
    Invoke(String),
    /// `Cannot read field "<name>"`.
    ReadField(String),
    /// `Cannot assign field "<name>"`.
    AssignField(String),
    /// A whole text that names nothing from the class file.
    Fixed(&'static str),
}

/// Where the null came from.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum NullSource {
    /// `because "<expression>" is null`.
    Expression(String),
    /// `because the return value of "<method>" is null`.
    Result(String),
}

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct NullMessage {
    pub action: NullAction,
    pub source: Option<NullSource>,
}

/// One entry of a `LocalVariableTable`, in bytecode offsets.
pub(crate) struct LocalName {
    pub range: Range<u32>,
    pub slot: u16,
    pub name_index: u16,
}

/// The local variable tables of one method, searchable by slot and offset. Where records of a
/// slot overlap, the first in table order names it, as on HotSpot.
pub(crate) struct LocalNames {
    /// Per slot, in offset order: where the name changes, and the name from there on.
    slots: FxHashMap<u16, Vec<(u32, Option<u16>)>>,
}

impl LocalNames {
    pub fn new(records: &[LocalName]) -> Self {
        let mut edges: FxHashMap<u16, Vec<(u32, bool, usize)>> = FxHashMap::default();
        for (i, record) in records.iter().enumerate() {
            if !record.range.is_empty() {
                let slot = edges.entry(record.slot).or_default();
                slot.push((record.range.start, true, i));
                slot.push((record.range.end, false, i));
            }
        }
        let slots = edges
            .into_iter()
            .map(|(slot, mut edges)| {
                edges.sort_unstable();
                let mut covering = BTreeSet::new();
                let changes = edges
                    .chunk_by(|a, b| a.0 == b.0)
                    .map(|at_offset| {
                        for &(_, starts, i) in at_offset {
                            if starts {
                                covering.insert(i);
                            } else {
                                covering.remove(&i);
                            }
                        }
                        let first = covering.first().map(|&i: &usize| records[i].name_index);
                        (at_offset[0].0, first)
                    })
                    .collect();
                (slot, changes)
            })
            .collect();
        LocalNames { slots }
    }

    /// The constant pool index of the name of `slot` at bytecode offset `at`.
    fn name_index(&self, slot: u16, at: u32) -> Option<u16> {
        let changes = self.slots.get(&slot)?;
        let after = changes.partition_point(|&(offset, _)| offset <= at);
        changes[..after].last()?.1
    }
}

/// A set of parameter slots. A method's parameters take at most 255.
#[derive(Clone, Copy, Default)]
pub(crate) struct Slots([u64; 4]);

impl Slots {
    fn insert(&mut self, slot: u16) {
        self.0[usize::from(slot / 64)] |= 1 << (slot % 64);
    }

    fn contains(&self, slot: u16) -> bool {
        self.0
            .get(usize::from(slot / 64))
            .is_some_and(|word| word & (1 << (slot % 64)) != 0)
    }

    fn add(&mut self, other: Slots) {
        for (word, more) in self.0.iter_mut().zip(other.0) {
            *word |= more;
        }
    }

    fn is_empty(&self) -> bool {
        self.0 == [0; 4]
    }
}

/// The action of `instruction` and how far below the top of the operand stack the reference it
/// dereferences lies, or `None` when it dereferences none.
pub(crate) fn dereference(
    cp: &ConstantPool<'_>,
    instruction: &Instruction,
) -> Option<(NullAction, usize)> {
    use Instruction as I;
    let fixed = |text, below| Some((NullAction::Fixed(text), below));
    match instruction {
        I::Invokevirtual(index) => invocation(cp, *index),
        // A constructor's receiver is never null.
        I::Invokespecial(index) => invocation(cp, *index).filter(
            |(action, _)| !matches!(action, NullAction::Invoke(m) if m.contains(".<init>(")),
        ),
        I::Invokeinterface(index, _) => invocation(cp, *index),
        I::Getfield(index) => Some((NullAction::ReadField(field_name(cp, *index)?), 0)),
        I::Putfield(index) => Some((NullAction::AssignField(field_name(cp, *index)?), 1)),
        I::Iaload => fixed("Cannot load from int array", 1),
        I::Laload => fixed("Cannot load from long array", 1),
        I::Faload => fixed("Cannot load from float array", 1),
        I::Daload => fixed("Cannot load from double array", 1),
        I::Aaload => fixed("Cannot load from object array", 1),
        I::Baload => fixed("Cannot load from byte/boolean array", 1),
        I::Caload => fixed("Cannot load from char array", 1),
        I::Saload => fixed("Cannot load from short array", 1),
        I::Iastore => fixed("Cannot store to int array", 2),
        I::Lastore => fixed("Cannot store to long array", 2),
        I::Fastore => fixed("Cannot store to float array", 2),
        I::Dastore => fixed("Cannot store to double array", 2),
        I::Aastore => fixed("Cannot store to object array", 2),
        I::Bastore => fixed("Cannot store to byte/boolean array", 2),
        I::Castore => fixed("Cannot store to char array", 2),
        I::Sastore => fixed("Cannot store to short array", 2),
        I::Arraylength => fixed("Cannot read the array length", 0),
        I::Athrow => fixed("Cannot throw exception", 0),
        I::Monitorenter => fixed("Cannot enter synchronized block", 0),
        I::Monitorexit => fixed("Cannot exit synchronized block", 0),
        _ => None,
    }
}

fn invocation(cp: &ConstantPool<'_>, index: u16) -> Option<(NullAction, usize)> {
    let (method, params) = method_text(cp, index)?;
    Some((NullAction::Invoke(method), params))
}

/// `Class.name(Param, Param)` of a method reference, and how many parameters it takes.
fn method_text(cp: &ConstantPool<'_>, index: u16) -> Option<(String, usize)> {
    let (class_index, name_and_type) = match cp.get(index)? {
        Constant::MethodRef {
            class_index,
            name_and_type_index,
        }
        | Constant::InterfaceMethodRef {
            class_index,
            name_and_type_index,
        } => (*class_index, *name_and_type_index),
        _ => return None,
    };
    let (name, descriptor) = name_and_descriptor(cp, name_and_type)?;
    let class = class_text(&cp.try_get_class(class_index).ok()?.to_str_lossy());
    let params = parameter_types(&descriptor);
    let listed: Vec<String> = params.iter().map(|p| type_text(p)).collect();
    Some((
        format!("{class}.{name}({})", listed.join(", ")),
        params.len(),
    ))
}

fn name_and_descriptor(cp: &ConstantPool<'_>, index: u16) -> Option<(String, String)> {
    let Constant::NameAndType {
        name_index,
        descriptor_index,
    } = cp.get(index)?
    else {
        return None;
    };
    let name = cp.try_get_utf8(*name_index).ok()?.to_str_lossy();
    let descriptor = cp.try_get_utf8(*descriptor_index).ok()?.to_str_lossy();
    Some((name.into_owned(), descriptor.into_owned()))
}

/// The class and name of a field reference.
fn field_ref(cp: &ConstantPool<'_>, index: u16) -> Option<(String, String)> {
    let Constant::FieldRef {
        class_index,
        name_and_type_index,
    } = cp.get(index)?
    else {
        return None;
    };
    let class = class_text(&cp.try_get_class(*class_index).ok()?.to_str_lossy());
    Some((class, name_and_descriptor(cp, *name_and_type_index)?.0))
}

fn field_name(cp: &ConstantPool<'_>, index: u16) -> Option<String> {
    Some(field_ref(cp, index)?.1)
}

/// A class named in internal form. Only `Object` and `String` lose their package, and an array
/// class keeps its descriptor.
fn class_text(internal: &str) -> String {
    match internal {
        "java/lang/Object" => "Object".to_owned(),
        "java/lang/String" => "String".to_owned(),
        _ => internal.replace('/', "."),
    }
}

/// The field descriptors of a method descriptor's parameters.
fn parameter_types(descriptor: &str) -> Vec<&str> {
    let mut types = Vec::new();
    let mut rest = descriptor.strip_prefix('(').unwrap_or_default();
    while !rest.is_empty() && !rest.starts_with(')') {
        let element = rest.trim_start_matches('[');
        let dimensions = rest.len() - element.len();
        let length = if element.starts_with('L') {
            element.find(';').map_or(element.len(), |end| end + 1)
        } else {
            element.len().min(1)
        };
        let (one, after) = rest.split_at(dimensions + length);
        types.push(one);
        rest = after;
    }
    types
}

/// A field descriptor as Java source writes the type, with binary names.
fn type_text(descriptor: &str) -> String {
    let element = descriptor.trim_start_matches('[');
    let dimensions = descriptor.len() - element.len();
    let mut text = match element {
        "B" => "byte".to_owned(),
        "C" => "char".to_owned(),
        "D" => "double".to_owned(),
        "F" => "float".to_owned(),
        "I" => "int".to_owned(),
        "J" => "long".to_owned(),
        "S" => "short".to_owned(),
        "Z" => "boolean".to_owned(),
        class => class_text(
            class
                .strip_prefix('L')
                .unwrap_or(class)
                .trim_end_matches(';'),
        ),
    };
    for _ in 0..dimensions {
        text.push_str("[]");
    }
    text
}

/// The local variable a load or store instruction names.
fn loaded_slot(instruction: &Instruction) -> Option<u16> {
    use Instruction as I;
    Some(match instruction {
        I::Aload_0 | I::Iload_0 => 0,
        I::Aload_1 | I::Iload_1 => 1,
        I::Aload_2 | I::Iload_2 => 2,
        I::Aload_3 | I::Iload_3 => 3,
        I::Aload(s) | I::Iload(s) => u16::from(*s),
        I::Aload_w(s) | I::Iload_w(s) => *s,
        _ => return None,
    })
}

/// The local variables an instruction stores to: one, or two for a `long` or `double`. HotSpot does
/// not count `iinc` as a write.
fn written_slots(instruction: &Instruction) -> Option<(u16, u16)> {
    use Instruction as I;
    let one = |slot| Some((slot, 1));
    let two = |slot| Some((slot, 2));
    match instruction {
        I::Istore_0 | I::Fstore_0 | I::Astore_0 => one(0),
        I::Istore_1 | I::Fstore_1 | I::Astore_1 => one(1),
        I::Istore_2 | I::Fstore_2 | I::Astore_2 => one(2),
        I::Istore_3 | I::Fstore_3 | I::Astore_3 => one(3),
        I::Lstore_0 | I::Dstore_0 => two(0),
        I::Lstore_1 | I::Dstore_1 => two(1),
        I::Lstore_2 | I::Dstore_2 => two(2),
        I::Lstore_3 | I::Dstore_3 => two(3),
        I::Istore(s) | I::Fstore(s) | I::Astore(s) => one(u16::from(*s)),
        I::Lstore(s) | I::Dstore(s) => two(u16::from(*s)),
        I::Istore_w(s) | I::Fstore_w(s) | I::Astore_w(s) => one(*s),
        I::Lstore_w(s) | I::Dstore_w(s) => two(*s),
        _ => None,
    }
}

/// For each instruction, the parameter slots that may have been written when it runs. HotSpot
/// follows fall-through and forward branches only, so a write reaches neither an earlier
/// instruction through a loop nor a handler through its exception edge, and neither does it here.
/// `successors` gives the branch targets of an instruction.
pub(crate) fn written_parameters(
    instructions: &[Instruction],
    parameter_slots: u16,
    successors: impl Fn(usize, &Instruction) -> Vec<usize>,
) -> Vec<Slots> {
    let parameter_slots = parameter_slots.min(256);
    let writes_one = instructions
        .iter()
        .filter_map(written_slots)
        .any(|(slot, _)| slot < parameter_slots);
    if !writes_one {
        return Vec::new();
    }
    let mut before = vec![Slots::default(); instructions.len()];
    for (pc, instruction) in instructions.iter().enumerate() {
        let mut after = before[pc];
        if let Some((slot, width)) = written_slots(instruction) {
            for written in (slot..slot.saturating_add(width)).filter(|&s| s < parameter_slots) {
                after.insert(written);
            }
        }
        if after.is_empty() {
            continue;
        }
        let falls_through = !matches!(
            instruction,
            Instruction::Goto(_)
                | Instruction::Goto_w(_)
                | Instruction::Tableswitch { .. }
                | Instruction::Lookupswitch { .. }
                | Instruction::Athrow
                | Instruction::Return
                | Instruction::Ireturn
                | Instruction::Lreturn
                | Instruction::Freturn
                | Instruction::Dreturn
                | Instruction::Areturn
        );
        for target in successors(pc, instruction)
            .into_iter()
            .chain(falls_through.then_some(pc + 1))
            .filter(|&target| target > pc)
        {
            if let Some(slots) = before.get_mut(target) {
                slots.add(after);
            }
        }
    }
    before
}

/// What describing a method's values reads.
pub(crate) struct Sources<'a> {
    pub ctx: &'a Context,
    pub cp: &'a ConstantPool<'a>,
    pub instructions: &'a [Instruction],
    /// The index of the instruction that defined each operation's result.
    pub defined_at: &'a dyn Fn(Value) -> Option<usize>,
    /// For each block argument, the values its edges pass to it.
    pub merge_incoming: &'a FxHashMap<Value, Vec<Value>>,
    /// The bytecode offset of an instruction.
    pub byte_offset: &'a dyn Fn(usize) -> u32,
    pub local_names: &'a LocalNames,
    pub is_static: bool,
    /// The 1-based number of the parameter in each parameter slot.
    pub parameters: &'a FxHashMap<u16, usize>,
    /// The parameter slots written before each instruction, empty when none ever is.
    pub written: &'a [Slots],
    /// What [`Sources::resolve`] has answered.
    pub resolved: RefCell<FxHashMap<Value, Option<(Value, usize)>>>,
}

impl Sources<'_> {
    /// Where `value`, which the instruction at `user` dereferences, came from, when the bytecode
    /// says.
    pub fn source(&self, value: Value, user: usize) -> Option<NullSource> {
        let (value, pc) = self.resolve(value)?;
        if let Instruction::Invokevirtual(index)
        | Instruction::Invokespecial(index)
        | Instruction::Invokestatic(index)
        | Instruction::Invokeinterface(index, _) = &self.instructions[pc]
        {
            return Some(NullSource::Result(method_text(self.cp, *index)?.0));
        }
        let mut parts = 0;
        Some(NullSource::Expression(
            self.describe(value, user, MAX_DEPTH, &mut parts)?,
        ))
    }

    /// Follows the block arguments and casts that only pass a value on to the one instruction
    /// behind them. A value that two instructions can give has no source.
    fn resolve(&self, value: Value) -> Option<(Value, usize)> {
        if let Some(&known) = self.resolved.borrow().get(&value) {
            return known;
        }
        let answer = self.walk(value);
        self.resolved.borrow_mut().insert(value, answer);
        answer
    }

    fn walk(&self, value: Value) -> Option<(Value, usize)> {
        let mut found = None;
        let mut seen = FxHashSet::default();
        let mut pending = vec![value];
        while let Some(value) = pending.pop() {
            if !seen.insert(value) {
                continue;
            }
            if seen.len() + pending.len() > MAX_PARTS {
                return None;
            }
            let Some(def) = value.defining_op() else {
                let incoming = self.merge_incoming.get(&value)?;
                if incoming.len() > MAX_PARTS {
                    return None;
                }
                pending.extend(incoming);
                continue;
            };
            // An edge passes some references as an upcast copy, which no instruction made.
            if Operation::is_op::<JavaUpcastOp>(def, self.ctx) {
                pending.extend(def.deref(self.ctx).operands().next());
                continue;
            }
            let pc = (self.defined_at)(value)?;
            if matches!(self.instructions[pc], Instruction::Checkcast(_)) {
                pending.extend(def.deref(self.ctx).operands().next());
            } else if found
                .replace((value, pc))
                .is_some_and(|(other, _)| other != value)
            {
                return None;
            }
        }
        found
    }

    /// The expression behind `value`, an operand of the instruction at `user`.
    fn describe(&self, value: Value, user: usize, depth: u32, parts: &mut usize) -> Option<String> {
        *parts += 1;
        if depth == 0 || *parts > MAX_PARTS {
            return None;
        }
        let (value, pc) = self.resolve(value)?;
        let operand = |i: usize| {
            let def = value.defining_op()?;
            let op = def.deref(self.ctx);
            (i < op.get_num_operands()).then(|| op.get_operand(i))
        };
        use Instruction as I;
        let instruction = &self.instructions[pc];
        if let Some(slot) = loaded_slot(instruction) {
            return Some(self.local(slot, pc, user));
        }
        Some(match instruction {
            I::Aconst_null => "null".to_owned(),
            I::Iconst_m1 => "-1".to_owned(),
            I::Iconst_0 => "0".to_owned(),
            I::Iconst_1 => "1".to_owned(),
            I::Iconst_2 => "2".to_owned(),
            I::Iconst_3 => "3".to_owned(),
            I::Iconst_4 => "4".to_owned(),
            I::Iconst_5 => "5".to_owned(),
            I::Bipush(v) => v.to_string(),
            I::Sipush(v) => v.to_string(),
            I::Getstatic(index) => {
                let (class, name) = field_ref(self.cp, *index)?;
                format!("{class}.{name}")
            }
            I::Getfield(index) => {
                let name = field_name(self.cp, *index)?;
                match operand(0).and_then(|object| self.describe(object, pc, depth - 1, parts)) {
                    Some(object) => format!("{object}.{name}"),
                    None => name,
                }
            }
            I::Aaload | I::Iaload => {
                let array = operand(0)
                    .and_then(|array| self.describe(array, pc, depth - 1, parts))
                    .unwrap_or_else(|| "<array>".to_owned());
                let index = operand(1)
                    .and_then(|index| self.describe(index, pc, depth, parts))
                    .unwrap_or_else(|| "...".to_owned());
                format!("{array}[{index}]")
            }
            I::Invokevirtual(index)
            | I::Invokespecial(index)
            | I::Invokestatic(index)
            | I::Invokeinterface(index, _) => method_text(self.cp, *index)?.0,
            _ => return None,
        })
    }

    /// The name of the local that the instruction at `pc` loads for the one at `user`. As on
    /// HotSpot, the table is read at the load, and whether a parameter was written at its user.
    fn local(&self, slot: u16, pc: usize, user: usize) -> String {
        let at = (self.byte_offset)(pc);
        if let Some(name) = self
            .local_names
            .name_index(slot, at)
            .and_then(|index| self.cp.try_get_utf8(index).ok())
        {
            return name.to_str_lossy().into_owned();
        }
        let written = self.written.get(user).is_some_and(|w| w.contains(slot));
        if !written {
            if slot == 0 && !self.is_static {
                return "this".to_owned();
            }
            if let Some(number) = self.parameters.get(&slot) {
                return format!("<parameter{number}>");
            }
        }
        format!("<local{slot}>")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parameter_types_read_as_source_types() {
        let types: Vec<String> =
            parameter_types("(I[[JLjava/lang/String;[Ljava/util/Map$Entry;Z)V")
                .iter()
                .map(|t| type_text(t))
                .collect();
        assert_eq!(
            types,
            [
                "int",
                "long[][]",
                "String",
                "java.util.Map$Entry[]",
                "boolean"
            ]
        );
    }

    #[test]
    fn the_first_record_covering_an_offset_names_a_slot() {
        let record = |range, name_index| LocalName {
            range,
            slot: 0,
            name_index,
        };
        let names = LocalNames::new(&[record(2..6, 1), record(0..8, 2), record(4..10, 3)]);
        let at: Vec<Option<u16>> = (0..11).map(|at| names.name_index(0, at)).collect();
        let (one, two, three) = (Some(1), Some(2), Some(3));
        assert_eq!(
            at,
            [two, two, one, one, one, one, two, two, three, three, None]
        );
        assert_eq!(names.name_index(1, 3), None);
    }

    /// A class file can have many records and dereferences. A scan per lookup would make 10¹¹
    /// comparisons here.
    #[test]
    fn a_local_name_lookup_does_not_scan_the_table() {
        let records: Vec<LocalName> = (0..200_000)
            .map(|i| LocalName {
                range: 0..i % 100 + 1,
                slot: 0,
                name_index: 1,
            })
            .collect();
        let names = LocalNames::new(&records);
        let missing = (0..1_000_000).filter(|_| names.name_index(0, 100).is_none());
        assert_eq!(missing.count(), 1_000_000);
    }

    #[test]
    fn only_object_and_string_lose_their_package() {
        assert_eq!(class_text("java/lang/Object"), "Object");
        assert_eq!(class_text("java/lang/Integer"), "java.lang.Integer");
        assert_eq!(class_text("[Ljava/lang/String;"), "[Ljava.lang.String;");
    }
}
