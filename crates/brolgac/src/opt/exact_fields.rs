//! Fields that hold null or an object of one class whenever code reads them.
//!
//! A reference field holds null or an object of exactly class `C` when every `java.put_field`
//! or `java.put_static` that resolves to it stores a `java.new C` or `null`, and nothing else
//! gives it a value. The other writers of a reference field are these:
//!
//! - The runtime, which writes only the fields `RUNTIME_WRITTEN_FIELDS` and
//!   `SYSTEM_STREAM_FIELDS` name. Tests in `brolga_rt::runtime_writes` hold the runtime to
//!   those lists, and every intrinsic is a runtime function.
//! - The runtime again, which caches an enum's constants in the `enum_constants` slot of its
//!   `java.lang.Class` object, through the struct `JrtClassHeader`. `java/lang/Class` declares
//!   no field, so no `FieldKey` can name that slot and no fact can be about it.
//! - Codegen, which writes a `String` `ConstantValue` into its field at startup.
//! - `Object.clone()`, which copies a field from an object of the same class, so the copy holds
//!   a value that field already held.
//!
//! An object the runtime creates without a constructor holds null in every field the runtime
//! does not write. A class initializer that runs early, or a read before the first store, sees
//! null. A `VarHandle` and an atomic field updater write with the same ops, in a class generated
//! for them. The program has no reflective write.
//!
//! The stores are read once, after local promotion and before the first pass that uses a fact.
//! Later passes copy stores with their values and erase them, and add none of their own, which
//! [`ExactFields::verify`] checks.
//!
//! A fact says nothing about null. The devirtualizer and type check elimination use it, and each
//! use leaves a mark that a binary built with proof checks tests: a `java.dispatch_check` before
//! a direct call, and a proof check for each removed or folded type test.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ProgramMetadata,
    java_dialect::{
        JavaConstNullOp, JavaGetFieldOp, JavaGetStaticOp, JavaNewOp, JavaPutFieldOp,
        JavaPutStaticOp, JavaStaticFieldOp,
    },
    mangle_field_symbol,
};
use brolga_rt::runtime_writes::{RUNTIME_WRITTEN_FIELDS, SYSTEM_STREAM_FIELDS};
use pliron::{
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
    value::Value,
};

use crate::{
    CompilerError,
    lowering::CLS_SYSTEM,
    opt::{field_facts::FieldKey, unwrap_upcast},
};

/// The class each field with a fact holds.
pub struct ExactFields<'m> {
    metadata: &'m ProgramMetadata,
    classes: FxHashMap<FieldKey<'m>, String>,
    /// Fields a test gave a class without proof, which [`Self::verify`] leaves out.
    assumed: FxHashSet<FieldKey<'m>>,
}

/// What one store gives its field.
enum Stored {
    Null,
    New(String),
    Other,
}

impl<'m> ExactFields<'m> {
    /// The facts the stores of `module` support, in one walk over its ops.
    pub(crate) fn of(ctx: &Context, module: ModuleOp, metadata: &'m ProgramMetadata) -> Self {
        // A field maps to `None` once a store gives it something other than one class.
        let mut stored: FxHashMap<FieldKey<'m>, Option<String>> = FxHashMap::default();
        let mut constants: FxHashSet<String> = FxHashSet::default();
        for op in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
            if let Some(global) = Operation::get_op::<JavaStaticFieldOp>(op, ctx)
                && global.init_string(ctx).is_some()
            {
                constants.insert(global.symbol(ctx));
            }
        }
        for_each_store(ctx, module, metadata, |_, field, value| {
            let class = match stored_value(ctx, value) {
                Stored::Null => return,
                Stored::New(class) => Some(class),
                Stored::Other => None,
            };
            stored
                .entry(field)
                .and_modify(|known| {
                    if *known != class {
                        *known = None;
                    }
                })
                .or_insert(class);
        });
        let classes = stored
            .into_iter()
            .filter(|(field, _)| !written_outside_stores(field, &constants))
            .filter_map(|(field, class)| Some((field, class?)))
            .collect();
        Self {
            metadata,
            classes,
            assumed: FxHashSet::default(),
        }
    }

    /// The class of the object `value` refers to when it is not null, if `value` is read from a
    /// field with a fact.
    pub(crate) fn class_of(&self, ctx: &Context, value: Value) -> Option<&str> {
        if self.classes.is_empty() {
            return None;
        }
        let def = unwrap_upcast(ctx, value).defining_op()?;
        let field = if let Some(get) = Operation::get_op::<JavaGetFieldOp>(def, ctx) {
            let (owner, name, desc) = (get.owner(ctx), get.name(ctx), get.descriptor(ctx));
            FieldKey::resolve(self.metadata, &owner, &name, &desc, false)?
        } else {
            let get = Operation::get_op::<JavaGetStaticOp>(def, ctx)?;
            let (owner, name, desc) = (get.owner(ctx), get.name(ctx), get.descriptor(ctx));
            FieldKey::resolve(self.metadata, &owner, &name, &desc, true)?
        };
        self.classes.get(&field).map(String::as_str)
    }

    /// Gives the field `owner.name` the class `class` without proof, as a wrong analysis would.
    pub(crate) fn assume(&mut self, owner: &str, name: &str, descriptor: &str, class: &str) {
        let field = [false, true]
            .into_iter()
            .find_map(|is_static| {
                FieldKey::resolve(self.metadata, owner, name, descriptor, is_static)
            })
            .unwrap_or_else(|| panic!("no field {owner}.{name}:{descriptor} to assume a class of"));
        self.classes.insert(field, class.to_owned());
        self.assumed.insert(field);
    }

    /// How many fields have a fact.
    pub(crate) fn len(&self) -> usize {
        self.classes.len()
    }

    /// Checks that every store of a field with a fact still gives it what the fact says, so a
    /// pass that made a store of its own does not go unnoticed.
    pub(crate) fn verify(&self, ctx: &Context, module: ModuleOp) -> Result<(), CompilerError> {
        let mut broken = None;
        for_each_store(ctx, module, self.metadata, |func, field, value| {
            let Some(class) = self.classes.get(&field) else {
                return;
            };
            let holds = match stored_value(ctx, value) {
                Stored::Null => true,
                Stored::New(stored) => stored == *class,
                Stored::Other => false,
            };
            if !holds && !self.assumed.contains(&field) && broken.is_none() {
                broken = Some(format!(
                    "`{}` stores to `{}` a value that is neither null nor a new `{class}`",
                    func.get_symbol_name(ctx),
                    field.display_name()
                ));
            }
        });
        match broken {
            None => Ok(()),
            Some(message) => Err(CompilerError::Verification(message)),
        }
    }
}

/// Calls `store` for each store op of a reference field in `module`, with the field it resolves
/// to and the value. An access that resolves to no field of its kind throws and stores nothing.
fn for_each_store<'m>(
    ctx: &Context,
    module: ModuleOp,
    metadata: &'m ProgramMetadata,
    mut store: impl FnMut(FuncOp, FieldKey<'m>, Value),
) {
    for top in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(top, ctx) else {
            continue;
        };
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some((field, value)) = stored_field(ctx, metadata, op) {
                    store(func, field, value);
                }
            }
        }
    }
}

fn stored_field<'m>(
    ctx: &Context,
    metadata: &'m ProgramMetadata,
    op: Ptr<Operation>,
) -> Option<(FieldKey<'m>, Value)> {
    let (owner, name, descriptor, is_static, value) =
        if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
            let value = op.deref(ctx).get_operand(1);
            (
                put.owner(ctx),
                put.name(ctx),
                put.descriptor(ctx),
                false,
                value,
            )
        } else {
            let put = Operation::get_op::<JavaPutStaticOp>(op, ctx)?;
            let value = op.deref(ctx).get_operand(0);
            (
                put.owner(ctx),
                put.name(ctx),
                put.descriptor(ctx),
                true,
                value,
            )
        };
    // Only a field of a class or interface type can hold an object `java.new` creates.
    if !descriptor.starts_with('L') {
        return None;
    }
    let field = FieldKey::resolve(metadata, &owner, &name, &descriptor, is_static)?;
    Some((field, value))
}

fn stored_value(ctx: &Context, value: Value) -> Stored {
    let Some(def) = unwrap_upcast(ctx, value).defining_op() else {
        return Stored::Other;
    };
    if let Some(new) = Operation::get_op::<JavaNewOp>(def, ctx) {
        Stored::New(new.class_name(ctx))
    } else if Operation::is_op::<JavaConstNullOp>(def, ctx) {
        Stored::Null
    } else {
        Stored::Other
    }
}

/// Whether something other than a store op gives `field` a value.
fn written_outside_stores(field: &FieldKey<'_>, constants: &FxHashSet<String>) -> bool {
    let (class, name, descriptor) = field.parts();
    RUNTIME_WRITTEN_FIELDS
        .iter()
        .any(|f| f.class == class && f.name == name && f.descriptor == descriptor)
        || (class == CLS_SYSTEM
            && SYSTEM_STREAM_FIELDS
                .iter()
                .any(|&(n, d)| n == name && d == descriptor))
        || constants.contains(&mangle_field_symbol(class, name, descriptor))
}

#[cfg(test)]
mod tests {
    use brolga_frontend::{
        ClassInfo, ClassOrigin, DeclaredNames, FieldInfo, Visibility,
        descriptor::JvmType,
        java_dialect::{JavaRefType, JavaReturnOp},
    };
    use pliron::{
        builtin::{op_interfaces::OneResultInterface, types::FunctionType},
        op::Op,
        r#type::TypeHandle,
    };

    use super::*;

    /// A value a test stores.
    #[derive(Clone, Copy)]
    enum Given {
        New(&'static str),
        Null,
        Parameter,
    }

    fn field(name: &str, descriptor: &str) -> FieldInfo {
        FieldInfo {
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            jvm_type: JvmType::Reference(descriptor.to_owned()),
            visibility: Visibility::Public,
            is_final: false,
            is_volatile: false,
            is_transient: false,
        }
    }

    fn class(
        name: &str,
        super_name: &str,
        instance: Vec<FieldInfo>,
        statics: Vec<FieldInfo>,
    ) -> ClassInfo {
        ClassInfo {
            name: name.to_owned(),
            super_name: Some(super_name.to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: instance,
            static_fields: statics,
            methods: Vec::new(),
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        }
    }

    const OBJECT: &str = "Ljava/lang/Object;";

    fn metadata() -> ProgramMetadata {
        let mut meta =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("Holder"))
                .unwrap();
        for info in [
            class(
                "Holder",
                "java/lang/Object",
                vec![field("kept", OBJECT)],
                vec![field("text", "Ljava/lang/String;")],
            ),
            class("Sub", "Holder", Vec::new(), Vec::new()),
            class(
                CLS_SYSTEM,
                "java/lang/Object",
                Vec::new(),
                vec![field("out", "Ljava/io/PrintStream;")],
            ),
        ] {
            assert!(!meta.class_index.contains_key(&info.name), "{}", info.name);
            meta.class_index
                .insert(info.name.clone(), meta.classes.len());
            meta.classes.push(info);
        }
        meta
    }

    /// A function `name` that stores `value` in the field `owner.field`.
    fn add_store(
        ctx: &mut Context,
        module: ModuleOp,
        name: &str,
        (owner, field, descriptor): (&str, &str, &str),
        is_static: bool,
        value: Given,
    ) {
        let holder: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![holder, holder], vec![]);
        let func = FuncOp::new(ctx, name.try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let this = entry.deref(ctx).get_argument(0);
        let value = match value {
            Given::New(class) => {
                let new = JavaNewOp::new(ctx, class);
                new.get_operation().insert_at_back(entry, ctx);
                new.get_result(ctx)
            }
            Given::Null => {
                let null = JavaConstNullOp::new(ctx);
                null.get_operation().insert_at_back(entry, ctx);
                null.get_result(ctx)
            }
            Given::Parameter => entry.deref(ctx).get_argument(1),
        };
        let put = if is_static {
            JavaPutStaticOp::new(ctx, owner, field, descriptor, value).get_operation()
        } else {
            JavaPutFieldOp::new(ctx, this, value, owner, field, descriptor).get_operation()
        };
        put.insert_at_back(entry, ctx);
        JavaReturnOp::new(ctx, None)
            .get_operation()
            .insert_at_back(entry, ctx);
        module.append_operation(ctx, func.get_operation(), 0);
    }

    /// The class of `owner.field` after the stores `values` make.
    fn class_after(
        (owner, field, descriptor): (&str, &str, &str),
        is_static: bool,
        values: &[Given],
    ) -> Option<String> {
        let ctx = &mut Context::new();
        let meta = metadata();
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        for (i, &value) in values.iter().enumerate() {
            add_store(
                ctx,
                module,
                &format!("f{i}"),
                (owner, field, descriptor),
                is_static,
                value,
            );
        }
        let facts = ExactFields::of(ctx, module, &meta);
        let key = FieldKey::resolve(&meta, owner, field, descriptor, is_static)
            .expect("the test's field resolves");
        facts.classes.get(&key).cloned()
    }

    #[test]
    fn stores_of_one_new_class_and_null_give_a_fact() {
        use Given::{New, Null, Parameter};

        let kept = ("Holder", "kept", OBJECT);
        let holds = |values: &[Given]| class_after(kept, false, values);
        assert_eq!(holds(&[New("Sub")]).as_deref(), Some("Sub"));
        assert_eq!(
            holds(&[Null, New("Sub"), Null, New("Sub")]).as_deref(),
            Some("Sub")
        );
        assert_eq!(holds(&[Null]), None);
        assert_eq!(holds(&[New("Sub"), New("Holder")]), None);
        assert_eq!(holds(&[New("Sub"), Parameter]), None);
        assert_eq!(holds(&[Parameter, New("Sub")]), None);
        assert_eq!(holds(&[New("Sub"), New("Holder"), New("Sub")]), None);
        // A store through a subclass writes the same field.
        assert_eq!(
            class_after(("Sub", "kept", OBJECT), false, &[New("Sub")]).as_deref(),
            Some("Sub")
        );
    }

    #[test]
    fn a_field_the_runtime_writes_gets_no_fact() {
        let cause = ("java/lang/Throwable", "cause", "Ljava/lang/Throwable;");
        assert_eq!(class_after(cause, false, &[Given::New("Sub")]), None);
        let out = (CLS_SYSTEM, "out", "Ljava/io/PrintStream;");
        assert_eq!(class_after(out, true, &[Given::New("Sub")]), None);
    }

    #[test]
    fn a_field_that_starts_as_a_string_literal_gets_no_fact() {
        let ctx = &mut Context::new();
        let meta = metadata();
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        let text = ("Holder", "text", "Ljava/lang/String;");
        let symbol = mangle_field_symbol(text.0, text.1, text.2);
        let string: TypeHandle = JavaRefType::get(ctx, "java/lang/String".to_owned()).into();
        let global = JavaStaticFieldOp::new(ctx, symbol, string, None);
        global.set_init_string(ctx, vec![u16::from(b'x')]);
        module.append_operation(ctx, global.get_operation(), 0);
        add_store(ctx, module, "f", text, true, Given::New("Sub"));
        assert_eq!(ExactFields::of(ctx, module, &meta).len(), 0);
    }

    #[test]
    fn a_store_added_after_the_facts_fails_verification() {
        let ctx = &mut Context::new();
        let meta = metadata();
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        let kept = ("Holder", "kept", OBJECT);
        add_store(ctx, module, "first", kept, false, Given::New("Sub"));
        let facts = ExactFields::of(ctx, module, &meta);
        assert_eq!(facts.len(), 1);
        facts.verify(ctx, module).unwrap();
        add_store(ctx, module, "later", kept, false, Given::Parameter);
        let error = facts.verify(ctx, module).unwrap_err().to_string();
        assert!(error.contains("`later` stores to `Holder.kept`"), "{error}");
    }
}
