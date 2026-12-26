//! Verifies that compiled code neither loads nor stores `Reference.referent`.
//!
//! The collector clears that field, and an allocation can collect. Load elimination counts no
//! allocation as a write, so a load of the field could be forwarded or hoisted across a
//! collection and keep the referent reachable, or hand out its freed address. Only the runtime
//! touches the field, behind calls.

use brolga_frontend::java_dialect::{JavaGetFieldOp, JavaPutFieldOp};
use pliron::{
    builtin::{
        op_interfaces::{OneRegionInterface, SymbolOpInterface},
        ops::FuncOp,
    },
    context::Context,
    linked_list::ContainsLinkedList,
    operation::Operation,
};

use crate::lowering::CLS_REFERENCE;

pub(super) fn verify(ctx: &Context, func: FuncOp) -> Result<(), String> {
    for block in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in block.deref(ctx).iter(ctx) {
            let access = Operation::get_op::<JavaGetFieldOp>(op, ctx)
                .map(|get| ("loads", get.owner(ctx), get.name(ctx)))
                .or_else(|| {
                    Operation::get_op::<JavaPutFieldOp>(op, ctx)
                        .map(|put| ("stores", put.owner(ctx), put.name(ctx)))
                });
            if let Some((verb, owner, name)) = access
                && owner == CLS_REFERENCE
                && name == "referent"
            {
                return Err(format!(
                    "`{}` {verb} Reference.referent, which only the runtime may touch",
                    func.get_symbol_name(ctx)
                ));
            }
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use brolga_frontend::java_dialect::{JavaGetFieldOp, JavaRefType, JavaReturnOp};
    use pliron::{
        builtin::{
            op_interfaces::{OneResultInterface, SingleBlockRegionInterface},
            ops::{FuncOp, ModuleOp},
            types::FunctionType,
        },
        context::Context,
        op::Op,
        r#type::TypeHandle,
    };

    use crate::opt::check_exception::{Pass, verify_after};

    /// Verifies a module with one function that loads `name` of `owner` from its argument.
    fn load(owner: &str, name: &str) -> Result<(), String> {
        let ctx = &mut Context::new();
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        let object: TypeHandle = JavaRefType::get(ctx, "Ljava/lang/Object;".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![object], vec![object]);
        let func = FuncOp::new(ctx, "f".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let this = entry.deref(ctx).get_argument(0);
        let get = JavaGetFieldOp::new(ctx, this, owner, name, "Ljava/lang/Object;", object);
        get.get_operation().insert_at_back(entry, ctx);
        JavaReturnOp::new(ctx, Some(get.get_result(ctx)))
            .get_operation()
            .insert_at_back(entry, ctx);
        module.append_operation(ctx, func.get_operation(), 0);
        verify_after(ctx, module, Pass::LoadElim).map_err(|e| e.to_string())
    }

    #[test]
    fn a_load_of_the_referent_fails_verification() {
        let err = load("java/lang/ref/Reference", "referent").unwrap_err();
        assert!(err.contains("loads Reference.referent"), "{err}");
    }

    #[test]
    fn other_fields_named_referent_and_other_reference_fields_load() {
        load("Holder", "referent").unwrap();
        load("java/lang/ref/Reference", "queue").unwrap();
    }
}
