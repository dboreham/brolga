//! `MethodHandle.invokeExact`, and the calls that make handles of Java methods. The class file
//! gives each `invokeExact` its type. A handle of a Java method with that type implements the
//! type's invoker interface, so the site calls it through that. Otherwise the site becomes a
//! check that the handle is a downcall handle of that type, the checks of each segment it passes,
//! and one call to C whose signature follows from the site's Java types.
//!
//! The order of the checks is the JVM's: the type, then the function's address, then each
//! argument. Nothing between the checks and the call runs code of the program.

use pliron::{
    basic_block::BasicBlock, builtin::op_interfaces::OneResultInterface, context::Ptr, op::Op,
    r#type::TypeHandle, value::Value,
};

use super::{MethodLifter, ResolvedCallSite, StepOutcome};
use crate::{
    FrontendError,
    descriptor::{JvmType, MethodSignature, parse_field_descriptor, parse_method_descriptor},
    finding::{Finding, FindingKind},
    handles::{
        self, updaters,
        var_handles::{self, Access, Find, ViewAccess},
    },
    java_dialect::{
        ByteOrder, CSignature, CType, ElemKind, JavaBrOp, JavaCCallOp, JavaCondBrOp,
        JavaConstClassOp, JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp,
        JavaConstNullOp, JavaConstStringOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
        JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaNullCheckOp, JavaUpcastOp, JavaViewLoadOp,
        JavaViewStoreOp, ReceiverRule, jvm_type_to_pliron,
    },
};

pub(super) const METHOD_HANDLE: &str = "java/lang/invoke/MethodHandle";
pub(super) const INVOKE_EXACT: &str = "invokeExact";

const DOWNCALL_HANDLE: &str = "java/lang/invoke/DowncallHandle";
const REGION: &str = "brolga/internal/foreign/Region";
const MEMORY_SEGMENT: &str = "java/lang/foreign/MemorySegment";

/// What one `invokeExact` passes to C and gets back.
struct CShape {
    signature: CSignature,
    /// Whether each parameter is a segment, whose address is what C gets.
    segments: Vec<bool>,
    returns_segment: bool,
}

/// What a call to C uses that a lifetime covers.
#[derive(Clone, Copy)]
enum InUse {
    /// The function that the handle, this value, holds.
    Held(Value),
    /// A segment that the call passes.
    Passed(Value),
}

/// The C type that stands for `ty`, and whether it is a segment. `None` for a type no layout
/// carries, which no handle has.
fn carried(ty: &JvmType) -> Option<(CType, bool)> {
    Some(match ty {
        JvmType::Boolean => (CType::Bool, false),
        JvmType::Byte => (CType::I8, false),
        JvmType::Char => (CType::U16, false),
        JvmType::Short => (CType::I16, false),
        JvmType::Int => (CType::I32, false),
        JvmType::Long => (CType::I64, false),
        JvmType::Float => (CType::F32, false),
        JvmType::Double => (CType::F64, false),
        JvmType::Reference(name) if name == MEMORY_SEGMENT => (CType::I64, true),
        JvmType::Reference(_) => return None,
    })
}

fn c_shape(params: &[JvmType], returned: Option<&JvmType>) -> Option<CShape> {
    let params: Vec<_> = params.iter().map(carried).collect::<Option<_>>()?;
    let result = match returned {
        Some(ty) => Some(carried(ty)?),
        None => None,
    };
    Some(CShape {
        segments: params.iter().map(|&(_, segment)| segment).collect(),
        returns_segment: result.is_some_and(|(_, segment)| segment),
        signature: CSignature {
            params: params.iter().map(|&(ty, _)| ty).collect(),
            result: result.map(|(ty, _)| ty),
        },
    })
}

impl<'a> MethodLifter<'a> {
    /// Lifts `handle.invokeExact(...)`, with the handle as the first of the site's arguments.
    pub(super) fn lift_invoke_exact(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let descriptor = parse_method_descriptor(&site.descriptor)?;
        let (&handle, args) = site.args.split_first().expect("invokeExact has a receiver");
        // The interface exists only in a program that looks methods up.
        let invoker = handles::invoker_name(&site.descriptor);
        if self.metadata.get(&invoker).is_none() {
            let value =
                self.lift_downcall(bb, pc, handle, args, &site.descriptor, &descriptor, "enter")?;
            stack.extend(value);
            return Ok(StepOutcome::Continue);
        }

        let result = descriptor
            .return_type
            .as_ref()
            .map(|ty| jvm_type_to_pliron(self.ctx, ty));
        let java_bb = BasicBlock::new(self.ctx, None, vec![]);
        let c_bb = BasicBlock::new(self.ctx, None, vec![]);
        let join_bb = BasicBlock::new(self.ctx, None, result.into_iter().collect());
        for block in [java_bb, c_bb, join_bb] {
            block.insert_at_back(self.func_region, self.ctx);
        }
        let test = JavaInstanceOfOp::new(self.ctx, handle, &invoker);
        test.get_operation().insert_at_back(*bb, self.ctx);
        let test = test.get_result(self.ctx);
        let branch = JavaCondBrOp::new(self.ctx, test, java_bb, vec![], c_bb, vec![]);
        branch.get_operation().insert_at_back(*bb, self.ctx);

        let mut cur = java_bb;
        self.emit_receiver_check(&mut cur, handle, &invoker, ReceiverRule::InterfaceCall, pc)?;
        let passed: Vec<Value> = std::iter::once(handle)
            .chain(args.iter().copied())
            .collect();
        let call = JavaInvokeInterfaceOp::new(
            self.ctx,
            invoker,
            handles::INVOKE,
            site.descriptor.to_string(),
            passed,
            result,
        );
        call.get_operation().insert_at_back(cur, self.ctx);
        let value = result.map(|_| call.get_operation().deref(self.ctx).get_result(0));
        self.emit_exception_check_if_guarded(&mut cur, pc)?;
        let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
        out.get_operation().insert_at_back(cur, self.ctx);

        let mut cur = c_bb;
        let value = self.lift_downcall(
            &mut cur,
            pc,
            handle,
            args,
            &site.descriptor,
            &descriptor,
            "enterAmong",
        )?;
        let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
        out.get_operation().insert_at_back(cur, self.ctx);

        *bb = join_bb;
        if result.is_some() {
            stack.push(join_bb.deref(self.ctx).get_argument(0));
        }
        Ok(StepOutcome::Continue)
    }

    /// The call of `handle` as a downcall handle, entered through the method `enter`.
    #[allow(
        clippy::too_many_arguments,
        reason = "The parts of one call site, taken apart by the one caller."
    )]
    fn lift_downcall(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        handle: Value,
        args: &[Value],
        written: &str,
        descriptor: &MethodSignature,
        enter: &str,
    ) -> Result<Option<Value>, FrontendError> {
        let shape = c_shape(&descriptor.params, descriptor.return_type.as_ref());

        let key = self.emit_text(*bb, written);
        let found = self.written_type(&descriptor.params, descriptor.return_type.as_ref());
        let found = self.emit_text(*bb, &found);
        let call_ty = format!("L{DOWNCALL_HANDLE};");
        let entry = format!("(L{METHOD_HANDLE};Ljava/lang/String;Ljava/lang/String;){call_ty}");
        let call = self
            .emit_static(
                bb,
                pc,
                DOWNCALL_HANDLE,
                enter,
                &entry,
                vec![handle, key, found],
            )?
            .expect("enter returns the handle");

        let Some(shape) = shape else {
            // No downcall handle has this type, so `enter` has thrown. The code that follows
            // still needs a value of the right type to type-check.
            return Ok(descriptor
                .return_type
                .as_ref()
                .map(|ty| self.emit_zero(*bb, ty)));
        };

        // A first segment argument is the function itself for a handle that holds no address.
        let raw = if shape.segments.first() == Some(&true) {
            self.emit_either_call(bb, pc, call, args, &shape)?
        } else {
            self.emit_held_call(bb, pc, call, args, &shape)?
        };

        Ok(match raw {
            Some(raw) if shape.returns_segment => self.emit_virtual(
                bb,
                pc,
                "returned",
                &format!("(J)L{MEMORY_SEGMENT};"),
                vec![call, raw],
            )?,
            raw => raw,
        })
    }

    /// `MethodHandles.lookup()`, which answers for the class that calls it.
    pub(super) fn lift_lookup(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
    ) -> Result<StepOutcome, FrontendError> {
        let class = JavaConstClassOp::new(self.ctx, self.class_name);
        class.get_operation().insert_at_back(*bb, self.ctx);
        let class = class.get_result(self.ctx);
        let lookup = self.emit_static(
            bb,
            pc,
            handles::LOOKUP,
            "__jrtOf",
            &format!("(Ljava/lang/Class;)L{};", handles::LOOKUP),
            vec![class],
        )?;
        stack.extend(lookup);
        Ok(StepOutcome::Continue)
    }

    /// `findStatic` or `findVirtual`, which the generated class of the class it names answers.
    pub(super) fn lift_find(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let at = self.site_at(pc);
        let Some(owner) = self.handle_sites.lookups.get(&at) else {
            return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::DynamicMethodLookup {
                    method: site.name.to_string(),
                },
                self.location_for_pc(pc),
            ))));
        };
        let handle = self.emit_static(
            bb,
            pc,
            owner,
            &site.name,
            handles::GENERATED_FIND_DESCRIPTOR,
            site.args.clone(),
        )?;
        stack.extend(handle);
        Ok(StepOutcome::Continue)
    }

    /// `findVarHandle` or `findStaticVarHandle`, which a generated method answers.
    pub(super) fn lift_find_var(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let find = self.handle_sites.var_finds.get(&self.site_at(pc));
        self.emit_field_find(
            bb,
            stack,
            pc,
            find,
            var_handles::GENERATED_FIND,
            var_handles::GENERATED_FIND_DESCRIPTOR,
            site.args.clone(),
        )
    }

    /// `newUpdater`, which a generated method of the same descriptor answers.
    pub(super) fn lift_new_updater(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let find = self.handle_sites.updater_finds.get(&self.site_at(pc));
        self.emit_field_find(
            bb,
            stack,
            pc,
            find,
            updaters::GENERATED_FIND,
            &site.descriptor,
            site.args.clone(),
        )
    }

    /// The call that a lookup of a field becomes.
    #[allow(clippy::too_many_arguments, reason = "the parts of one call")]
    fn emit_field_find(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        find: Option<&Find>,
        method: &str,
        descriptor: &str,
        args: Vec<Value>,
    ) -> Result<StepOutcome, FrontendError> {
        let owner = match find {
            Some(Find::Call(owner)) => owner,
            Some(Find::Lacking {
                owner,
                name,
                descriptor,
                is_static,
            }) => {
                return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                    FindingKind::UnresolvedField {
                        owner: owner.clone(),
                        name: name.clone(),
                        descriptor: descriptor.clone(),
                        is_static: *is_static,
                        missing_class: None,
                    },
                    self.location_for_pc(pc),
                ))));
            }
            None => panic!("every lookup of a program class is planned"),
        };
        let made = self.emit_static(bb, pc, owner, method, descriptor, args)?;
        stack.extend(made);
        Ok(StepOutcome::Continue)
    }

    /// The access that a placeholder of `ByteViews` stands for, with the array, the index and
    /// for a store the value as its arguments.
    pub(super) fn lift_view_access(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        access: ViewAccess,
        site: &ResolvedCallSite<'a>,
    ) {
        let kind = match access.view.descriptor() {
            "S" => ElemKind::Short,
            "C" => ElemKind::Char,
            "I" => ElemKind::Int,
            "J" => ElemKind::Long,
            "F" => ElemKind::Float,
            "D" => ElemKind::Double,
            other => panic!("no view of {other}"),
        };
        let order = if access.view.big_endian {
            ByteOrder::Big
        } else {
            ByteOrder::Little
        };
        let (array, index) = (site.args[0], site.args[1]);
        if access.store {
            let bound = access.bound;
            let op = JavaViewStoreOp::new(self.ctx, kind, order, bound, array, index, site.args[2]);
            op.get_operation().insert_at_back(bb, self.ctx);
        } else {
            let ty = site.ret_ty.expect("a load returns its value");
            let op = JavaViewLoadOp::new(self.ctx, kind, order, access.bound, array, index, ty);
            op.get_operation().insert_at_back(bb, self.ctx);
            stack.push(op.get_result(self.ctx));
        }
    }

    /// An access of a `VarHandle`, with the handle as the first of the site's arguments.
    pub(super) fn lift_var_access(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let (&handle, args) = site.args.split_first().expect("an access has a receiver");
        let result = self.returned_type(&site.descriptor)?;
        let at = self.site_at(pc);
        let access = self
            .handle_sites
            .var_accesses
            .get(&at)
            .expect("every access of a program class is planned");
        match access {
            Access::Direct { owner, name } => {
                let (owner, name) = (owner.clone(), name.clone());
                self.emit_handle_check(bb, handle, pc)?;
                let call = JavaInvokeStaticOp::new(
                    self.ctx,
                    owner,
                    name,
                    site.descriptor.to_string(),
                    args.to_vec(),
                    result,
                )
                .get_operation();
                call.insert_at_back(*bb, self.ctx);
                if result.is_some() {
                    stack.push(call.deref(self.ctx).get_result(0));
                }
                self.emit_exception_check_if_guarded(bb, pc)?;
            }
            Access::Virtual {
                interface,
                method,
                refusal,
            } => {
                let (interface, method, refusal) =
                    (interface.clone(), method.clone(), refusal.clone());
                self.emit_handle_check(bb, handle, pc)?;
                let served_bb = BasicBlock::new(self.ctx, None, vec![]);
                let refused_bb = BasicBlock::new(self.ctx, None, vec![]);
                let join_bb = BasicBlock::new(self.ctx, None, result.into_iter().collect());
                for block in [served_bb, refused_bb, join_bb] {
                    block.insert_at_back(self.func_region, self.ctx);
                }
                let test = JavaInstanceOfOp::new(self.ctx, handle, &interface);
                test.get_operation().insert_at_back(*bb, self.ctx);
                let test = test.get_result(self.ctx);
                let branch =
                    JavaCondBrOp::new(self.ctx, test, served_bb, vec![], refused_bb, vec![]);
                branch.get_operation().insert_at_back(*bb, self.ctx);

                let mut cur = served_bb;
                self.emit_receiver_check(
                    &mut cur,
                    handle,
                    &interface,
                    ReceiverRule::InterfaceCall,
                    pc,
                )?;
                let call = JavaInvokeInterfaceOp::new(
                    self.ctx,
                    interface,
                    method,
                    site.descriptor.to_string(),
                    site.args.clone(),
                    result,
                );
                call.get_operation().insert_at_back(cur, self.ctx);
                let value = result.map(|_| call.get_operation().deref(self.ctx).get_result(0));
                self.emit_exception_check_if_guarded(&mut cur, pc)?;
                let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
                out.get_operation().insert_at_back(cur, self.ctx);

                let mut cur = refused_bb;
                let taking = format!("(L{};{}", var_handles::VAR_HANDLE, &site.descriptor[1..]);
                let call = JavaInvokeStaticOp::new(
                    self.ctx,
                    refusal,
                    var_handles::REFUSE,
                    taking,
                    site.args.clone(),
                    result,
                );
                call.get_operation().insert_at_back(cur, self.ctx);
                let value = result.map(|_| call.get_operation().deref(self.ctx).get_result(0));
                self.emit_exception_check_if_guarded(&mut cur, pc)?;
                let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
                out.get_operation().insert_at_back(cur, self.ctx);

                *bb = join_bb;
                if result.is_some() {
                    stack.push(join_bb.deref(self.ctx).get_argument(0));
                }
            }
        }
        Ok(StepOutcome::Continue)
    }

    /// Throws here if the handle of an access is null.
    fn emit_handle_check(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        handle: Value,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let check = JavaNullCheckOp::new(self.ctx, handle);
        check.get_operation().insert_at_back(*bb, self.ctx);
        self.emit_exception_check_if_guarded(bb, pc)
    }

    fn site_at(&self, pc: usize) -> handles::Site {
        handles::Site {
            class: self.method_id.class.clone(),
            name: self.method_id.name.clone(),
            descriptor: self.method_id.descriptor.clone(),
            instruction: pc,
        }
    }

    /// The call of a site whose first argument is a segment: the handle may hold its function,
    /// or take it from that argument. Each check is made once for both, so that a loop can reuse
    /// what it loaded, and the two differ only in the call to C itself.
    fn emit_either_call(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        call: Value,
        args: &[Value],
        shape: &CShape,
    ) -> Result<Option<Value>, FrontendError> {
        // A handle that takes its function answers 0.
        let held = self.emit_function(bb, pc, call)?;
        let takes = self
            .emit_virtual(bb, pc, "takesFunction", "()Z", vec![call])?
            .expect("takesFunction answers");

        let symbol_bb = BasicBlock::new(self.ctx, None, vec![]);
        let checked_bb = BasicBlock::new(self.ctx, None, vec![]);
        for block in [symbol_bb, checked_bb] {
            block.insert_at_back(self.func_region, self.ctx);
        }
        let branch = JavaCondBrOp::new(self.ctx, takes, symbol_bb, vec![], checked_bb, vec![]);
        branch.get_operation().insert_at_back(*bb, self.ctx);
        let mut cur = symbol_bb;
        let descriptor = format!("(L{MEMORY_SEGMENT};)V");
        self.emit_static(
            &mut cur,
            pc,
            DOWNCALL_HANDLE,
            "requireSymbol",
            &descriptor,
            vec![args[0]],
        )?;
        let out = JavaBrOp::new(self.ctx, checked_bb, vec![]);
        out.get_operation().insert_at_back(cur, self.ctx);

        *bb = checked_bb;
        let passed = self.emit_arguments(bb, pc, args, shape, 0)?;

        let result = shape.signature.result.map(|c| self.c_value_type(c));
        let passed_bb = BasicBlock::new(self.ctx, None, vec![]);
        let held_bb = BasicBlock::new(self.ctx, None, vec![]);
        let join_bb = BasicBlock::new(self.ctx, None, result.into_iter().collect());
        for block in [passed_bb, held_bb, join_bb] {
            block.insert_at_back(self.func_region, self.ctx);
        }
        let branch = JavaCondBrOp::new(self.ctx, takes, passed_bb, vec![], held_bb, vec![]);
        branch.get_operation().insert_at_back(*bb, self.ctx);

        let mut cur = passed_bb;
        let target = (passed[0], InUse::Passed(args[0]));
        let value = self.emit_c_call(&mut cur, pc, target, args, &passed[1..], shape, 1)?;
        let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
        out.get_operation().insert_at_back(cur, self.ctx);

        let mut cur = held_bb;
        let target = (held, InUse::Held(call));
        let value = self.emit_c_call(&mut cur, pc, target, args, &passed, shape, 0)?;
        let out = JavaBrOp::new(self.ctx, join_bb, value.into_iter().collect());
        out.get_operation().insert_at_back(cur, self.ctx);

        *bb = join_bb;
        Ok(result.map(|_| join_bb.deref(self.ctx).get_argument(0)))
    }

    /// The call of the function the handle holds.
    fn emit_held_call(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        call: Value,
        args: &[Value],
        shape: &CShape,
    ) -> Result<Option<Value>, FrontendError> {
        let function = self.emit_function(bb, pc, call)?;
        let passed = self.emit_arguments(bb, pc, args, shape, 0)?;
        let target = (function, InUse::Held(call));
        self.emit_c_call(bb, pc, target, args, &passed, shape, 0)
    }

    /// The address of the function the handle holds, checked.
    fn emit_function(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        call: Value,
    ) -> Result<Value, FrontendError> {
        Ok(self
            .emit_virtual(bb, pc, "function", "()J", vec![call])?
            .expect("function gives an address"))
    }

    /// What C gets for the site's arguments from `first` on: each segment checked and turned into
    /// its address, in that order.
    fn emit_arguments(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        args: &[Value],
        shape: &CShape,
        first: usize,
    ) -> Result<Vec<Value>, FrontendError> {
        let mut passed = Vec::with_capacity(args.len() - first);
        for (&arg, &segment) in args.iter().zip(&shape.segments).skip(first) {
            passed.push(if segment {
                self.emit_static(
                    bb,
                    pc,
                    REGION,
                    "argument",
                    &format!("(L{MEMORY_SEGMENT};)J"),
                    vec![arg],
                )?
                .expect("argument gives an address")
            } else {
                arg
            });
        }
        Ok(passed)
    }

    /// Calls C at `function` with `passed`, which stands for the site's arguments from `first` on.
    #[allow(
        clippy::too_many_arguments,
        reason = "The parts of one call site, as its two callers have them."
    )]
    fn emit_c_call(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        (function, library): (Value, InUse),
        args: &[Value],
        passed: &[Value],
        shape: &CShape,
        first: usize,
    ) -> Result<Option<Value>, FrontendError> {
        // A callback runs Java during the call, which must not free what C uses. Every check has
        // been made, so nothing here throws.
        let mut held = Vec::new();
        if self.upcalls {
            held.push(library);
            held.extend(
                args.iter()
                    .zip(&shape.segments)
                    .skip(first)
                    .filter(|&(_, &segment)| segment)
                    .map(|(&arg, _)| InUse::Passed(arg)),
            );
        }
        for &what in &held {
            self.emit_lifetime(bb, pc, what, true)?;
        }
        let signature = CSignature {
            params: shape.signature.params[first..].to_vec(),
            result: shape.signature.result,
        };
        let result = signature.result.map(|c| self.c_value_type(c));
        let op = JavaCCallOp::new(self.ctx, &signature, function, passed.to_vec(), result);
        op.get_operation().insert_at_back(*bb, self.ctx);
        let value = result.map(|_| op.get_operation().deref(self.ctx).get_result(0));
        for &what in held.iter().rev() {
            self.emit_lifetime(bb, pc, what, false)?;
        }
        Ok(value)
    }

    /// Acquires or releases the lifetime of what one call to C uses.
    fn emit_lifetime(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        what: InUse,
        acquire: bool,
    ) -> Result<(), FrontendError> {
        match what {
            InUse::Passed(segment) => {
                let name = if acquire { "acquire" } else { "release" };
                let descriptor = format!("(L{MEMORY_SEGMENT};)V");
                self.emit_static(bb, pc, REGION, name, &descriptor, vec![segment])?;
            }
            InUse::Held(call) => {
                let name = if acquire {
                    "acquireFunction"
                } else {
                    "releaseFunction"
                };
                self.emit_virtual(bb, pc, name, "()V", vec![call])?;
            }
        }
        Ok(())
    }

    /// The type of the Java value that stands for `ty`.
    fn c_value_type(&mut self, ty: CType) -> TypeHandle {
        let java = match ty {
            CType::Bool | CType::I8 | CType::U16 | CType::I16 | CType::I32 => JvmType::Int,
            CType::I64 => JvmType::Long,
            CType::F32 => JvmType::Float,
            CType::F64 => JvmType::Double,
        };
        jvm_type_to_pliron(self.ctx, &java)
    }

    fn emit_static(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        owner: &str,
        name: &str,
        descriptor: &str,
        args: Vec<Value>,
    ) -> Result<Option<Value>, FrontendError> {
        let result = self.returned_type(descriptor)?;
        let op = JavaInvokeStaticOp::new(self.ctx, owner, name, descriptor, args, result);
        op.get_operation().insert_at_back(*bb, self.ctx);
        let value = result.map(|_| op.get_operation().deref(self.ctx).get_result(0));
        self.emit_exception_check_if_guarded(bb, pc)?;
        Ok(value)
    }

    /// A call of a method of the downcall handle that is the first of `args`.
    fn emit_virtual(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        name: &str,
        descriptor: &str,
        args: Vec<Value>,
    ) -> Result<Option<Value>, FrontendError> {
        let result = self.returned_type(descriptor)?;
        let op =
            JavaInvokeVirtualOp::new(self.ctx, DOWNCALL_HANDLE, name, descriptor, args, result);
        op.get_operation().insert_at_back(*bb, self.ctx);
        let value = result.map(|_| op.get_operation().deref(self.ctx).get_result(0));
        self.emit_exception_check_if_guarded(bb, pc)?;
        Ok(value)
    }

    fn returned_type(&mut self, descriptor: &str) -> Result<Option<TypeHandle>, FrontendError> {
        let signature = parse_method_descriptor(descriptor)?;
        Ok(signature
            .return_type
            .as_ref()
            .map(|ty| jvm_type_to_pliron(self.ctx, ty)))
    }

    fn emit_text(&mut self, bb: Ptr<BasicBlock>, text: &str) -> Value {
        let op = JavaConstStringOp::new(self.ctx, text.encode_utf16().collect());
        op.get_operation().insert_at_back(bb, self.ctx);
        op.get_result(self.ctx)
    }

    /// The zero of `ty`, or null of that reference type.
    fn emit_zero(&mut self, bb: Ptr<BasicBlock>, ty: &JvmType) -> Value {
        let (op, value) = match ty {
            JvmType::Long => {
                let op = JavaConstLongOp::new(self.ctx, 0);
                (op.get_operation(), op.get_result(self.ctx))
            }
            JvmType::Float => {
                let op = JavaConstFloatOp::new(self.ctx, 0.0);
                (op.get_operation(), op.get_result(self.ctx))
            }
            JvmType::Double => {
                let op = JavaConstDoubleOp::new(self.ctx, 0.0);
                (op.get_operation(), op.get_result(self.ctx))
            }
            JvmType::Reference(_) => {
                let null = JavaConstNullOp::new(self.ctx);
                null.get_operation().insert_at_back(bb, self.ctx);
                let null = null.get_result(self.ctx);
                let ty = jvm_type_to_pliron(self.ctx, ty);
                let op = JavaUpcastOp::new(self.ctx, null, ty);
                (
                    op.get_operation(),
                    op.get_operation().deref(self.ctx).get_result(0),
                )
            }
            _ => {
                let op = JavaConstIntOp::new(self.ctx, 0);
                (op.get_operation(), op.get_result(self.ctx))
            }
        };
        op.insert_at_back(bb, self.ctx);
        value
    }

    /// A method type as `MethodType.toString` writes it: each class by its simple name.
    fn written_type(&self, params: &[JvmType], returned: Option<&JvmType>) -> String {
        let params: Vec<_> = params.iter().map(|ty| self.written(ty)).collect();
        let returned = returned.map_or_else(|| "void".to_owned(), |ty| self.written(ty));
        format!("({}){returned}", params.join(","))
    }

    fn written(&self, ty: &JvmType) -> String {
        let name = match ty {
            JvmType::Boolean => "boolean",
            JvmType::Byte => "byte",
            JvmType::Char => "char",
            JvmType::Short => "short",
            JvmType::Int => "int",
            JvmType::Long => "long",
            JvmType::Float => "float",
            JvmType::Double => "double",
            JvmType::Reference(name) if name.starts_with('[') => {
                let element = parse_field_descriptor(&name[1..])
                    .expect("an array descriptor names its element type");
                return self.written(&element) + "[]";
            }
            JvmType::Reference(name) => {
                return match self.metadata.get(name) {
                    Some(class) => class.declared_names.simple.clone(),
                    None => name
                        .rsplit_once('/')
                        .map_or(name.as_str(), |(_, s)| s)
                        .to_owned(),
                };
            }
        };
        name.to_owned()
    }
}
