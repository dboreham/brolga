//! Puts an object in its function's frame when nothing keeps it past the function, such as a key
//! boxed for one lookup.
//!
//! A call may borrow the object: the callee, and everything it calls, reads it and stores, returns,
//! throws or locks it nowhere. The object's class is exact, so a summary is per function, parameter
//! and class. It runs last, so no later pass moves what it relied on.

use brolga_frontend::{
    ProgramMetadata,
    descriptor::JvmType,
    hierarchy::Visibility,
    java_dialect::{
        JavaBrOp, JavaCastProofCheckOp, JavaCheckCastOp, JavaCheckReceiverOp, JavaCondBrOp,
        JavaDispatchCheckOp, JavaFieldFactCheckOp, JavaFieldValueFactCheckOp, JavaGetFieldOp,
        JavaInstanceOfFoldCheckOp, JavaInstanceOfOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp,
        JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLoadCheckOp, JavaNewOp,
        JavaNonnullFoldCheckOp, JavaNonnullReturnCheckOp, JavaNullCheckOp, JavaParamFactCheckOp,
        JavaPutFieldOp, JavaRefCmpOp, JavaSwitchOp, JavaUpcastOp,
    },
};
use brolga_rt::gc::{GC_HEADER_SIZE, JrtObjectHeader};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            BranchOpInterface, OneRegionInterface, OneResultInterface, SingleBlockRegionInterface,
            SymbolOpInterface,
        },
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
    value::{DefiningEntity, Value},
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    CompilerError,
    lowering::calls::{self, CallTarget, CallableFuncs, SymbolSet},
    opt::decisions::DecisionLog,
    throws::tarjan_sccs,
};

/// The most bytes the objects of one frame take, so that a recursion no call graph shows, such as
/// one through a dispatched call, stays nearly as deep.
const MAX_FRAME_BYTES: usize = 64;
/// The most bytes of fields an object in a frame has.
const MAX_FIELD_BYTES: usize = 48;
/// The most values that may name one object within one function.
const MAX_ALIASES: usize = 32;
/// The most methods a call that passes the object as an argument may reach.
const MAX_TARGETS: usize = 32;
/// The summaries one build walks a function for, beyond one for each function. A later summary is
/// taken to keep the object unwalked, which bounds the pass.
const EXTRA_SUMMARIES: usize = 4096;

/// A parameter of a compiled function that holds an object of exactly one class.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
struct Param {
    func: String,
    index: usize,
    class: String,
}

/// What one function does with a value: the values that name it, and the parameters it is passed
/// as.
struct Uses {
    aliases: Vec<Value>,
    passed: Vec<Param>,
}

/// The compiled functions, by symbol.
#[derive(Default)]
struct Funcs(FxHashMap<String, FuncOp>);

impl SymbolSet for Funcs {
    fn contains(&self, symbol: &str) -> bool {
        self.0.contains_key(symbol)
    }
}

struct Analysis<'a> {
    metadata: &'a ProgramMetadata,
    /// The classes with objects, in metadata order.
    receivers: Vec<&'a str>,
    funcs: Funcs,
    /// Empty: a removed method is in no table, so nothing asks for one.
    removed: FxHashSet<String>,
    /// By parameter, its summary's number.
    ids: FxHashMap<Param, usize>,
    /// By number, whether the function may keep the object.
    kept: Vec<bool>,
    /// By number, the summaries that pass the object on to this one.
    callers: Vec<Vec<usize>>,
    /// The methods a call that passes the object as an argument may reach, by callee.
    targets: FxHashMap<(String, String, String), Option<Vec<String>>>,
    /// By op of the function whose allocations are being judged, its place in layout order.
    order: FxHashMap<Ptr<Operation>, usize>,
    /// The functions on a cycle of direct calls, once something asked.
    cyclic: Option<FxHashSet<String>>,
    /// Wrong facts a test plants: functions whose parameters are taken as not kept.
    assumed: &'a [&'a str],
}

impl<'a> Analysis<'a> {
    fn new(
        ctx: &Context,
        module: ModuleOp,
        metadata: &'a ProgramMetadata,
        instantiated: &FxHashSet<String>,
        assumed: &'a [&'a str],
    ) -> Self {
        let funcs = Funcs(
            functions(ctx, module)
                .into_iter()
                .map(|func| (func.get_symbol_name(ctx).to_string(), func))
                .collect(),
        );
        let receivers = metadata
            .classes
            .iter()
            .filter(|c| !c.is_interface && !c.is_abstract && instantiated.contains(&c.name))
            .map(|c| c.name.as_str())
            .collect();
        Self {
            metadata,
            receivers,
            removed: FxHashSet::default(),
            funcs,
            ids: FxHashMap::default(),
            kept: Vec::new(),
            callers: Vec::new(),
            targets: FxHashMap::default(),
            order: FxHashMap::default(),
            cyclic: None,
            assumed,
        }
    }

    /// The bytes an object of `class` takes in a frame, or `None` when it may not live in one: no
    /// field may hold a reference, so the collector has nothing to follow, and nothing but the
    /// program's own code makes it special.
    fn frame_bytes(&self, class: &str) -> Option<usize> {
        let info = self.metadata.get(class)?;
        if info.is_interface
            || info.is_abstract
            || self.metadata.is_subtype(class, "java/lang/Throwable")
        {
            return None;
        }
        let mut bytes = 0;
        let mut current = Some(class);
        while let Some(name) = current {
            let info = self.metadata.get(name)?;
            for field in &info.instance_fields {
                if matches!(field.jvm_type, JvmType::Reference(_)) {
                    return None;
                }
                bytes += 8;
            }
            current = info.super_name.as_deref();
        }
        (bytes <= MAX_FIELD_BYTES).then_some(GC_HEADER_SIZE + size_of::<JrtObjectHeader>() + bytes)
    }

    /// Whether `func` can call itself through direct calls, which every call with one target is
    /// by now. Each level of such a recursion would grow by the objects in its frame.
    fn on_a_cycle(&mut self, ctx: &Context, module: ModuleOp, func: FuncOp) -> bool {
        if self.cyclic.is_none() {
            self.cyclic = Some(self.cyclic_functions(ctx, module));
        }
        let symbol = func.get_symbol_name(ctx).to_string();
        self.cyclic.as_ref().is_some_and(|c| c.contains(&symbol))
    }

    fn cyclic_functions(&self, ctx: &Context, module: ModuleOp) -> FxHashSet<String> {
        let funcs = functions(ctx, module);
        let symbols: Vec<String> = funcs
            .iter()
            .map(|func| func.get_symbol_name(ctx).to_string())
            .collect();
        let ids: FxHashMap<&str, usize> = symbols
            .iter()
            .enumerate()
            .map(|(id, symbol)| (symbol.as_str(), id))
            .collect();
        let callees: Vec<Vec<usize>> = funcs
            .iter()
            .map(|func| {
                func.get_region(ctx)
                    .deref(ctx)
                    .iter(ctx)
                    .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
                    .filter_map(|op| match self.direct_target(ctx, op)? {
                        CallTarget::Direct(callee) => Some(ids[callee.as_str()]),
                        _ => None,
                    })
                    .collect()
            })
            .collect();
        tarjan_sccs(funcs.len(), &callees)
            .into_iter()
            .filter(|scc| scc.len() > 1 || callees[scc[0]].contains(&scc[0]))
            .flatten()
            .map(|id| symbols[id].clone())
            .collect()
    }

    /// What `op` calls, when it is a static or special invoke.
    fn direct_target(&self, ctx: &Context, op: Ptr<Operation>) -> Option<CallTarget> {
        let funcs = CallableFuncs {
            defined: &self.funcs,
            removed: &self.removed,
        };
        if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
            Some(calls::classify_static(
                self.metadata,
                &funcs,
                &call.owner(ctx),
                &call.name(ctx),
                &call.descriptor(ctx),
            ))
        } else {
            Operation::get_op::<JavaInvokeSpecialOp>(op, ctx).map(|call| {
                calls::classify_special(
                    self.metadata,
                    &funcs,
                    &call.owner(ctx),
                    &call.name(ctx),
                    &call.descriptor(ctx),
                )
            })
        }
    }

    /// The object `java.new` makes, when it can live in the frame.
    fn frame_candidate(&mut self, ctx: &Context, func: FuncOp, new: Ptr<Operation>) -> bool {
        let op = Operation::get_op::<JavaNewOp>(new, ctx).expect("a java.new");
        let class = op.class_name(ctx);
        let Some(uses) = self.walk(ctx, op.get_result(ctx), &class) else {
            return false;
        };
        if !uses.passed.into_iter().all(|param| !self.keeps(ctx, param)) {
            return false;
        }
        if self.order.is_empty() {
            self.order = layout_order(ctx, func);
        }
        !uses
            .aliases
            .iter()
            .any(|&value| live_at(ctx, &self.order, value, new))
    }

    /// Whether the function may keep the object passed as `param`. Explores every summary it
    /// depends on that is new, and then spreads "kept" from callee to caller, so recursion needs
    /// no iteration.
    fn keeps(&mut self, ctx: &Context, param: Param) -> bool {
        let first_new = self.kept.len();
        let mut pending = Vec::new();
        let root = self.summary(param, &mut pending);
        while let Some((id, param)) = pending.pop() {
            if self.assumed.contains(&param.func.as_str()) {
                continue;
            }
            let uses = (id < self.funcs.0.len() + EXTRA_SUMMARIES)
                .then(|| {
                    let entry = self.funcs.0[&param.func]
                        .get_region(ctx)
                        .deref(ctx)
                        .get_head()
                        .expect("a compiled function has an entry block");
                    let value = entry.deref(ctx).get_argument(param.index);
                    self.walk(ctx, value, &param.class)
                })
                .flatten();
            match uses {
                Some(uses) => {
                    for passed in uses.passed {
                        let callee = self.summary(passed, &mut pending);
                        self.callers[callee].push(id);
                        // An older summary is final and will not spread again.
                        self.kept[id] |= callee < first_new && self.kept[callee];
                    }
                }
                _ => self.kept[id] = true,
            }
        }
        let mut spread: Vec<usize> = (first_new..self.kept.len())
            .filter(|&id| self.kept[id])
            .collect();
        while let Some(id) = spread.pop() {
            for &caller in &self.callers[id] {
                if !self.kept[caller] {
                    self.kept[caller] = true;
                    spread.push(caller);
                }
            }
        }
        self.kept[root]
    }

    fn summary(&mut self, param: Param, pending: &mut Vec<(usize, Param)>) -> usize {
        if let Some(&id) = self.ids.get(&param) {
            return id;
        }
        let id = self.kept.len();
        self.ids.insert(param.clone(), id);
        self.kept.push(false);
        self.callers.push(Vec::new());
        pending.push((id, param));
        id
    }

    /// Follows `start`, an object of exactly `class`, through its function. `None` when some use
    /// may keep it.
    fn walk(&mut self, ctx: &Context, start: Value, class: &str) -> Option<Uses> {
        let mut aliases = vec![start];
        let mut seen: FxHashSet<Value> = aliases.iter().copied().collect();
        let mut passed = Vec::new();
        let mut next = 0;
        while let Some(&value) = aliases.get(next) {
            next += 1;
            for u in value.uses(ctx) {
                let user = u.user_op();
                let operand = u.find_index(ctx);
                let mut follow = |alias: Value| {
                    if seen.insert(alias) {
                        aliases.push(alias);
                    }
                };
                if let Some(up) = Operation::get_op::<JavaUpcastOp>(user, ctx) {
                    follow(up.get_result(ctx));
                } else if let Some(cast) = Operation::get_op::<JavaCheckCastOp>(user, ctx) {
                    // A cast the class fails throws, and passes nothing on.
                    if self.metadata.is_subtype(class, &cast.target(ctx)) {
                        follow(cast.get_result(ctx));
                    }
                } else if let Some(br) = Operation::get_op::<JavaBrOp>(user, ctx) {
                    let range = br.successor_operand_range(ctx, 0);
                    let block = user.deref(ctx).get_successor(0);
                    follow(block.deref(ctx).get_argument(operand - range.start));
                } else if let Some(cond) = Operation::get_op::<JavaCondBrOp>(user, ctx) {
                    let (succ, range) = (0..2)
                        .map(|succ| (succ, cond.successor_operand_range(ctx, succ)))
                        .find(|(_, range)| range.contains(&operand))?;
                    let block = user.deref(ctx).get_successor(succ);
                    follow(block.deref(ctx).get_argument(operand - range.start));
                } else if Operation::is_op::<JavaGetFieldOp>(user, ctx)
                    || Operation::is_op::<JavaPutFieldOp>(user, ctx) && operand == 0
                    || Operation::is_op::<JavaInstanceOfOp>(user, ctx)
                    || Operation::is_op::<JavaRefCmpOp>(user, ctx)
                    || Operation::is_op::<JavaCheckReceiverOp>(user, ctx)
                    || Operation::is_op::<JavaDispatchCheckOp>(user, ctx)
                    || Operation::is_op::<JavaNonnullReturnCheckOp>(user, ctx)
                    || Operation::is_op::<JavaNonnullFoldCheckOp>(user, ctx)
                    || Operation::is_op::<JavaParamFactCheckOp>(user, ctx)
                    || Operation::is_op::<JavaFieldValueFactCheckOp>(user, ctx)
                    || Operation::is_op::<JavaFieldFactCheckOp>(user, ctx)
                    || Operation::is_op::<JavaCastProofCheckOp>(user, ctx)
                    || Operation::is_op::<JavaInstanceOfFoldCheckOp>(user, ctx)
                    || Operation::is_op::<JavaLoadCheckOp>(user, ctx)
                    || Operation::is_op::<JavaNullCheckOp>(user, ctx)
                {
                    // Reads the object or its header.
                } else if Operation::is_op::<JavaSwitchOp>(user, ctx) {
                    return None;
                } else {
                    self.call(ctx, user, operand, class, &mut passed)?;
                }
            }
            if aliases.len() > MAX_ALIASES {
                return None;
            }
        }
        Some(Uses { aliases, passed })
    }

    /// Adds the parameters that receive operand `operand` of the call `user`. `None` when `user`
    /// is no call, or one that may keep the object.
    fn call(
        &mut self,
        ctx: &Context,
        user: Ptr<Operation>,
        operand: usize,
        class: &str,
        passed: &mut Vec<Param>,
    ) -> Option<()> {
        let direct = self.direct_target(ctx, user);
        let mut pass = |func: String| {
            passed.push(Param {
                func,
                index: operand,
                class: class.to_owned(),
            });
        };
        if let Some(target) = direct {
            return match target {
                CallTarget::Direct(func) => {
                    pass(func);
                    Some(())
                }
                CallTarget::Erased => Some(()),
                _ => None,
            };
        }
        let (owner, name, descriptor) =
            if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(user, ctx) {
                (call.owner(ctx), call.name(ctx), call.descriptor(ctx))
            } else {
                let call = Operation::get_op::<JavaInvokeInterfaceOp>(user, ctx)?;
                (call.owner(ctx), call.name(ctx), call.descriptor(ctx))
            };
        if name == "getClass" && descriptor == "()Ljava/lang/Class;" {
            return Some(());
        }
        if operand == 0 {
            // The receiver's class picks the one method, and a class that is no `owner` throws.
            if self.metadata.is_subtype(class, &owner) {
                pass(self.selected(class, &owner, &name, &descriptor)?);
            }
            return Some(());
        }
        let key = (owner, name, descriptor);
        if !self.targets.contains_key(&key) {
            let targets = self.all_targets(&key.0, &key.1, &key.2);
            self.targets.insert(key.clone(), targets);
        }
        for func in self.targets[&key].as_ref()? {
            pass(func.clone());
        }
        Some(())
    }

    /// The compiled method a call to `owner.name descriptor` selects on a `class` receiver.
    fn selected(&self, class: &str, owner: &str, name: &str, descriptor: &str) -> Option<String> {
        let resolved = self
            .metadata
            .resolve_method(owner, name, descriptor)
            .filter(|r| !r.method.is_static)?;
        let method = if resolved.method.visibility == Visibility::Private {
            resolved.method
        } else {
            self.metadata
                .select_override(class, &resolved.declarer.name, name, descriptor)?
                .method
        };
        (!method.is_runtime && self.funcs.contains(&method.symbol)).then(|| method.symbol.clone())
    }

    /// Every method a call to `owner.name descriptor` may reach, or `None` when one is not
    /// compiled code or there are too many.
    fn all_targets(&self, owner: &str, name: &str, descriptor: &str) -> Option<Vec<String>> {
        if ProgramMetadata::arrays_are_subtypes_of(owner) {
            return None;
        }
        let mut targets = Vec::new();
        for &class in &self.receivers {
            if self.metadata.is_subtype(class, owner) {
                let target = self.selected(class, owner, name, descriptor)?;
                if !targets.contains(&target) {
                    if targets.len() == MAX_TARGETS {
                        return None;
                    }
                    targets.push(target);
                }
            }
        }
        Some(targets)
    }
}

/// Whether `value`, which names an object `at` made, may still be read when `at` runs again.
fn live_at(
    ctx: &Context,
    order: &FxHashMap<Ptr<Operation>, usize>,
    value: Value,
    at: Ptr<Operation>,
) -> bool {
    let home = at
        .deref(ctx)
        .get_parent_block()
        .expect("an op is in a block");
    let (def_block, def_op) = match value.defining_entity() {
        DefiningEntity::Op(op) => (
            op.deref(ctx)
                .get_parent_block()
                .expect("an op is in a block"),
            Some(op),
        ),
        DefiningEntity::Block(block) => (block, None),
    };
    // The blocks `value` is live on entry to.
    let mut live_in: FxHashSet<Ptr<BasicBlock>> = FxHashSet::default();
    let mut pending: Vec<Ptr<BasicBlock>> = value
        .uses(ctx)
        .into_iter()
        .map(|u| {
            u.user_op()
                .deref(ctx)
                .get_parent_block()
                .expect("a use is in a block")
        })
        .filter(|&block| block != def_block)
        .collect();
    while let Some(block) = pending.pop() {
        if live_in.insert(block) {
            pending.extend(
                block
                    .uses(ctx)
                    .into_iter()
                    .map(|u| {
                        u.user_op()
                            .deref(ctx)
                            .get_parent_block()
                            .expect("a branch is in a block")
                    })
                    .filter(|&pred| pred != def_block),
            );
        }
    }
    if def_block != home {
        return live_in.contains(&home);
    }
    // Defined in the block of `at`: live when it is defined before and read after it.
    let after = |op: Ptr<Operation>| order[&op] > order[&at];
    if def_op.is_some_and(|def| def == at || after(def)) {
        return false;
    }
    let terminator = home
        .deref(ctx)
        .get_tail()
        .expect("a block has a terminator");
    let live_out = (0..terminator.deref(ctx).get_num_successors())
        .any(|succ| live_in.contains(&terminator.deref(ctx).get_successor(succ)));
    live_out
        || value.uses(ctx).iter().any(|u| {
            let user = u.user_op();
            user.deref(ctx).get_parent_block() == Some(home) && after(user)
        })
}

/// Numbers the ops of `func` in layout order, for [`live_at`].
fn layout_order(ctx: &Context, func: FuncOp) -> FxHashMap<Ptr<Operation>, usize> {
    func.get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
        .enumerate()
        .map(|(i, op)| (op, i))
        .collect()
}

fn allocations(ctx: &Context, func: FuncOp) -> Vec<Ptr<Operation>> {
    func.get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
        .filter(|&op| Operation::is_op::<JavaNewOp>(op, ctx))
        .collect()
}

/// The functions of `module`, in module order.
fn functions(ctx: &Context, module: ModuleOp) -> Vec<FuncOp> {
    module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect()
}

/// The `java.new`s of `func` whose objects can live in its frame, in order, within the frame's
/// budget, and the others of those `consider` picks.
fn frame_sites(
    ctx: &Context,
    module: ModuleOp,
    analysis: &mut Analysis<'_>,
    func: FuncOp,
    consider: impl Fn(&JavaNewOp) -> bool,
) -> (Vec<Ptr<Operation>>, Vec<Ptr<Operation>>) {
    analysis.order.clear();
    let (mut fit, mut refused, mut used) = (Vec::new(), Vec::new(), 0);
    for new in allocations(ctx, func) {
        let op = Operation::get_op::<JavaNewOp>(new, ctx).expect("a java.new");
        if !consider(&op) {
            continue;
        }
        match analysis.frame_bytes(&op.class_name(ctx)) {
            Some(bytes)
                if used + bytes <= MAX_FRAME_BYTES
                    && !analysis.on_a_cycle(ctx, module, func)
                    && analysis.frame_candidate(ctx, func, new) =>
            {
                used += bytes;
                fit.push(new);
            }
            _ => refused.push(new),
        }
    }
    (fit, refused)
}

/// Marks every `java.new` whose object can live in the frame. Returns how many.
pub fn run_frame_alloc(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    instantiated: &FxHashSet<String>,
    log: &mut DecisionLog,
    assumed: &[&str],
) -> usize {
    let mut analysis = Analysis::new(ctx, module, metadata, instantiated, assumed);
    let mut marked = Vec::new();
    for func in functions(ctx, module) {
        marked.extend(frame_sites(ctx, module, &mut analysis, func, |_| true).0);
    }
    for &new in &marked {
        Operation::get_op::<JavaNewOp>(new, ctx)
            .expect("a java.new")
            .set_in_frame(ctx);
        log.escape.remove(&new);
    }
    marked.len()
}

/// Checks that every object marked for a frame still may live there, from the module alone, so
/// that a wrong summary or a later pass that keeps one does not go unnoticed.
pub(crate) fn verify(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    instantiated: &FxHashSet<String>,
) -> Result<(), CompilerError> {
    let mut analysis = Analysis::new(ctx, module, metadata, instantiated, &[]);
    for func in functions(ctx, module) {
        let (_, refused) = frame_sites(ctx, module, &mut analysis, func, |op| op.in_frame(ctx));
        if let Some(&new) = refused.first() {
            let op = Operation::get_op::<JavaNewOp>(new, ctx).expect("a java.new");
            return Err(CompilerError::Verification(format!(
                "`{}` puts a `{}` in its frame that may outlive it",
                func.get_symbol_name(ctx),
                op.class_name(ctx)
            )));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use brolga_frontend::{
        ClassInfo, ClassOrigin, DeclaredNames, FieldInfo, Visibility,
        java_dialect::{JavaConstIntOp, JavaICmpOp, JavaRefType, JavaReturnOp},
    };
    use pliron::{
        builtin::types::{FunctionType, IntegerType, Signedness},
        op::{Op, verify_op},
        r#type::TypeHandle,
    };

    use super::*;

    fn metadata_with_holder() -> ProgramMetadata {
        let mut meta =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("TestMain"))
                .unwrap();
        meta.class_index
            .insert("Holder".to_owned(), meta.classes.len());
        meta.classes.push(ClassInfo {
            name: "Holder".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Holder"),
            modifiers: 0,
            instance_fields: vec![FieldInfo {
                name: "x".to_owned(),
                descriptor: "I".to_owned(),
                jvm_type: JvmType::Int,
                visibility: Visibility::Public,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            }],
            static_fields: Vec::new(),
            methods: Vec::new(),
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta
    }

    /// A loop that allocates once per iteration and hands the object to the next one, which reads
    /// it before or after its own allocation. Returns how many allocations went to the frame.
    fn framed_in_a_loop(read_after_new: bool) -> usize {
        let ctx = &mut Context::new();
        let meta = metadata_with_holder();
        let module = ModuleOp::new(ctx, "frames".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let func = FuncOp::new(ctx, "loop_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let header = BasicBlock::new(ctx, Some("header".try_into().unwrap()), vec![holder_ty]);
        let exit = BasicBlock::new(ctx, Some("exit".try_into().unwrap()), vec![]);
        let region = func.get_region(ctx);
        header.insert_at_back(region, ctx);
        exit.insert_at_back(region, ctx);

        let first = JavaNewOp::new(ctx, "Holder");
        let enter = JavaBrOp::new(ctx, header, vec![first.get_result(ctx)]);
        first.get_operation().insert_at_back(entry, ctx);
        enter.get_operation().insert_at_back(entry, ctx);

        let previous = header.deref(ctx).get_argument(0);
        let next = JavaNewOp::new(ctx, "Holder");
        let read = JavaGetFieldOp::new(ctx, previous, "Holder", "x", "I", i32_ty);
        let cond = JavaICmpOp::new(
            ctx,
            brolga_frontend::java_dialect::JavaCmpPred::Ne,
            read.get_result(ctx),
            read.get_result(ctx),
        );
        let again = JavaCondBrOp::new(
            ctx,
            cond.get_result(ctx),
            header,
            vec![next.get_result(ctx)],
            exit,
            vec![],
        );
        let ordered = if read_after_new {
            [next.get_operation(), read.get_operation()]
        } else {
            [read.get_operation(), next.get_operation()]
        };
        for op in ordered {
            op.insert_at_back(header, ctx);
        }
        cond.get_operation().insert_at_back(header, ctx);
        again.get_operation().insert_at_back(header, ctx);

        let zero = JavaConstIntOp::new(ctx, 0);
        let ret = JavaReturnOp::new(ctx, Some(zero.get_result(ctx)));
        zero.get_operation().insert_at_back(exit, ctx);
        ret.get_operation().insert_at_back(exit, ctx);
        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();

        run_frame_alloc(
            ctx,
            module,
            &meta,
            &FxHashSet::default(),
            &mut DecisionLog::off(),
            &[],
        )
    }

    #[test]
    fn a_frame_takes_objects_up_to_its_budget_in_bytes() {
        let ctx = &mut Context::new();
        let meta = metadata_with_holder();
        let module = ModuleOp::new(ctx, "budget".try_into().unwrap());
        let fty = FunctionType::get(ctx, vec![], vec![]);
        let func = FuncOp::new(ctx, "three".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        // Each takes 24 bytes, so two fit.
        for _ in 0..3 {
            let new = JavaNewOp::new(ctx, "Holder");
            new.get_operation().insert_at_back(entry, ctx);
        }
        let ret = JavaReturnOp::new(ctx, None);
        ret.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();

        let framed = run_frame_alloc(
            ctx,
            module,
            &meta,
            &FxHashSet::default(),
            &mut DecisionLog::off(),
            &[],
        );
        assert_eq!(framed, 2);
    }

    #[test]
    fn an_object_read_after_its_site_runs_again_stays_on_the_heap() {
        // Only the first allocation, whose site runs once.
        assert_eq!(framed_in_a_loop(true), 1);
    }

    #[test]
    fn an_object_last_read_before_its_site_runs_again_lives_in_the_frame() {
        assert_eq!(framed_in_a_loop(false), 2);
    }
}
