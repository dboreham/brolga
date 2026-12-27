//! Bytecode-to-SSA lifter translating multi-class JVM programs into the `java` dialect.

use rustc_hash::{FxHashMap, FxHashSet};
use std::{
    borrow::Cow,
    cell::OnceCell,
    collections::{BTreeSet, VecDeque},
};

use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            OneRegionInterface, OneResultInterface, SingleBlockRegionInterface, SymbolOpInterface,
        },
        ops::{FuncOp, ModuleOp},
        types::{FP32Type, FP64Type, FunctionType, IntegerType, Signedness},
    },
    context::{Context, Ptr},
    identifier::Identifier,
    linked_list::{ContainsLinkedList, LinkedList},
    op::{Op, verify_op},
    operation::Operation,
    region::Region,
    r#type::{TypeHandle, Typed},
    value::{DefiningEntity, Value},
};
use ristretto_classfile::{
    ClassFile, Constant, ConstantPool, Method, MethodAccessFlags, ReferenceKind,
    attributes::{ArrayType, Attribute, Instruction},
};

use crate::{
    FrontendError,
    access::Access,
    bundles,
    descriptor::{
        JvmType, MethodSignature, element_class, parse_field_descriptor, parse_method_descriptor,
    },
    facts::{ClassFacts, StaticValue, is_package_info},
    finding::{
        BytecodeSite, CallKind, CheckedClassInfo, CheckedMethodInfo, CodeOffsets, ConstantKind,
        EnumLabelDefect, Finding, FindingKind, FindingLocation, MethodId, extract_line_table,
        lookup_source_line,
    },
    format_calls,
    frames::{Frame, OpFrames},
    handles,
    handles::{updaters, var_handles},
    hierarchy::{ClassOrigin, ProgramMetadata, Visibility, build_metadata_without},
    index::{IndexedLibrary, LibraryClasses},
    indy::{
        ConcatConstArg, IndySite, LAMBDA_INSTANCE_FIELD, LambdaSiteMap, RECIPE_TAG_ARG,
        RECIPE_TAG_CONST, RecordField, RecordMethodKind, ResolvedIndy, SwitchKind, SwitchLabel,
        SynthesizedLambda, emit_lambda_clinit, emit_lambda_init, emit_lambda_sam, emit_unbox,
        handle_names_interface, jvm_type_descriptor, name_lambdas, resolve_dynamic_bootstrap,
        resolve_indy,
    },
    is_jdk_class, is_library_class,
    java_dialect::{
        ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBinOpKind,
        JavaBrOp, JavaCatchExceptionOp, JavaCheckCastOp, JavaCheckExceptionOp, JavaCheckReceiverOp,
        JavaClassDeclOp, JavaClearExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstClassOp,
        JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp, JavaConstNullOp,
        JavaConstPrimitiveClassOp, JavaConstStringOp, JavaEnumLabelOp, JavaGetFieldOp,
        JavaGetStaticOp, JavaICmpOp, JavaInitClassOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp,
        JavaLocalStoreOp, JavaMonitorEnterOp, JavaMonitorExitOp, JavaMultiNewArrayOp,
        JavaNativeLoadOp, JavaNativeStoreOp, JavaNewArrayOp, JavaNewOp, JavaPutFieldOp,
        JavaPutStaticOp, JavaRefCmpOp, JavaRefType, JavaReturnOp, JavaStaticFieldOp, JavaSwitchOp,
        JavaThrowOp, JavaUnaryOp, JavaUnaryOpKind, JavaUnwindReturnOp, JavaUpcastOp, NativeAccess,
        ReceiverRule, jvm_type_to_pliron, request_inline,
    },
    launch::Launch,
    linkage::{EmptySlot, Invoke, Mismatch, emit_empty_slot_stub},
    locking, logging_format, mangle_field_symbol, mangle_method_symbol,
    message_format::{self, MESSAGE_FORMAT, Needs},
    null_messages::{self, LocalName, LocalNames, NullAction, NullMessage, Sources},
    regex_calls,
    resolve::package_of,
    services, spliterator_streams,
};

mod method_handle;

/// The library's classes whose `COMPOSED_NAME` works with file names in Normalization Form C and
/// whose `STORED_NAME` does the same with the names as they are.
const COMPOSES_NAMES: [&str; 2] = [
    "brolga/internal/NativeFiles",
    "java/nio/file/UnixPathMatcher",
];
const COMPOSED_NAME: &str = "composed";
const STORED_NAME: &str = "asStored";

const CLASS_CHANGE_ERROR: &str = "java/lang/IncompatibleClassChangeError";
const ABSTRACT_METHOD_ERROR: &str = "java/lang/AbstractMethodError";

/// The frame of an overpass method, which `ops` run in: the ones that create the error and so
/// record its stack trace.
struct OverpassFrame {
    method: MethodId,
    ops: Vec<Ptr<Operation>>,
}

/// Result of lifting a multi-class JVM program into the `java` dialect. Its parsed class files
/// borrow from the class file bytes, `'c`.
pub struct LiftedProgram<'c> {
    pub module: ModuleOp,
    pub metadata: ProgramMetadata,
    /// Maps each lifted `FuncOp` symbol to its originating `MethodId` (synthesized lambda
    /// methods map to their host method).
    pub func_methods: FxHashMap<String, MethodId>,
    /// Maps each lifted `java` dialect operation to its originating bytecode offset and source
    /// line.
    pub op_locations: FxHashMap<Ptr<Operation>, BytecodeSite>,
    /// Methods of ops the optimizer moved into another function, such as inlined callee ops.
    /// An op not listed here belongs to the method of the function that contains it.
    pub op_methods: FxHashMap<Ptr<Operation>, MethodId>,
    /// Frame chains of inlined ops, synthesized functions and source files, for stack traces.
    pub op_frames: OpFrames,
    /// Findings of lifted methods, in class file order. A method whose lifting stopped at one
    /// has no `FuncOp`. A finding blocks compilation only if the program can reach its method.
    pub lift_failures: Vec<LiftFailure>,
    /// Catalog of input classes and their concrete methods examined by the frontend. Empty when
    /// bodies are lifted on demand.
    pub checked_classes: Vec<CheckedClassInfo>,
    /// Each class synthesized for a lambda, with the number of values it captures.
    pub lambda_captures: FxHashMap<String, usize>,
    /// The symbol of each stub lifted for an empty table entry (see [`crate::linkage`]).
    pub empty_slot_stubs: BTreeSet<String>,
    /// Every concrete method, where its body comes from, and the class file order of methods
    /// and static fields.
    bodies: MethodBodies<'c>,
    /// The input classes, in class path order.
    class_names: Vec<String>,
    /// How many of the first `class_names` were passed as the standard library.
    pub(crate) passed_library: usize,
}

/// One typed `catch` handler declared in a method's JVM `Code` exception table.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeclaredCatchHandler {
    pub catch_class: String,
    /// Logical instruction index matching the lifter's `pc_<index>` basic block label.
    pub handler_idx: usize,
    pub handler_pc: u32,
    pub line: Option<u32>,
}

/// A concrete method whose lifting stopped at a finding.
#[derive(Debug, Clone)]
pub struct LiftFailure {
    pub symbol: String,
    pub finding: Finding,
}

/// Where the body of a concrete method comes from.
#[derive(Debug, Clone, Copy)]
enum BodySource {
    /// Method `method` of class `class`, in class path order.
    Method { class: usize, method: usize },
    /// The method that calls a `main` which startup code cannot call itself.
    Launcher,
    /// The `<init>` of synthesized lambda class `lambda`.
    LambdaInit(usize),
    /// The `<clinit>` of synthesized lambda class `lambda`, which captures nothing.
    LambdaClinit(usize),
    /// The functional interface method of synthesized lambda class `lambda`, or with
    /// `bridge`, that bridge's descriptor of it.
    LambdaSam {
        lambda: usize,
        bridge: Option<usize>,
    },
}

/// A program's concrete methods by symbol, lifted or not. Abstract and native methods have no
/// body and are not concrete.
pub struct ConcreteMethods(FxHashMap<String, BodySource>);

impl ConcreteMethods {
    pub fn contains(&self, symbol: &str) -> bool {
        self.0.contains_key(symbol)
    }
}

/// A class whose method bodies can be lifted.
enum ClassSlot<'c> {
    /// A program class, parsed when the program is loaded.
    Parsed(ClassFile<'c>),
    /// Class `class` of an indexed library, parsed when one of its bodies is first lifted.
    Library {
        class: usize,
        parsed: OnceCell<ClassFile<'c>>,
    },
}

/// The class files and synthesized lambda classes that method bodies are lifted from.
struct MethodBodies<'c> {
    /// Library classes first, then program classes, in class path order.
    class_files: Option<Vec<ClassSlot<'c>>>,
    /// The original method table length of each input class, excluding appended helpers.
    input_method_counts: Vec<usize>,
    library: Option<&'c LibraryClasses>,
    lambdas: Vec<SynthesizedLambda>,
    lambda_sites: LambdaSiteMap,
    /// The generated class that each call of `findStatic` or `findVirtual` goes to.
    handle_sites: handles::Sites,
    /// Whether the program makes stubs through which C calls Java.
    upcalls: bool,
    /// How the entry class is launched, when the program has one.
    launch: Option<Launch>,
    sources: ConcreteMethods,
    /// The position of each concrete method and static field in the module, by symbol: class
    /// file order, each class's static fields before its methods, then lambda methods.
    order: FxHashMap<String, usize>,
}

impl<'c> MethodBodies<'c> {
    /// The class file of class `class`. A library class's file is read, checked against the
    /// index and parsed on first use.
    fn class_file(&self, class: usize) -> Result<&ClassFile<'c>, FrontendError> {
        match &self
            .class_files
            .as_ref()
            .expect("class files remain available while lifting")[class]
        {
            ClassSlot::Parsed(cf) => Ok(cf),
            ClassSlot::Library { class, parsed } => {
                if let Some(cf) = parsed.get() {
                    return Ok(cf);
                }
                let library = self.library.expect("a library class has a library");
                let bytes = library.bytes(*class)?;
                // The bytes match the record of a file the library build parsed.
                let cf = ClassFile::from_slice(bytes).unwrap_or_else(|e| {
                    panic!("checked library class {class} does not parse: {e}")
                });
                Ok(parsed.get_or_init(|| cf))
            }
        }
    }

    /// The class file of class `class`, which a lifted body has already loaded.
    fn loaded_class_file(&self, class: usize) -> &ClassFile<'c> {
        match &self
            .class_files
            .as_ref()
            .expect("class files remain available while lifting")[class]
        {
            ClassSlot::Parsed(cf) => cf,
            ClassSlot::Library { parsed, .. } => parsed
                .get()
                .unwrap_or_else(|| panic!("library class {class} has no lifted body")),
        }
    }
}

impl<'c> LiftedProgram<'c> {
    /// Releases parsed input and generated class files after lifting and bytecode inspection are
    /// complete. Metadata, cataloguing, concrete method membership and lifted IR stay available.
    pub fn release_class_files(&mut self) {
        drop(
            self.bodies
                .class_files
                .take()
                .expect("class files are released once"),
        );
    }

    /// The classes synthesized for lambda and method reference sites.
    pub fn lambdas(&self) -> &[SynthesizedLambda] {
        &self.bodies.lambdas
    }

    /// The program's metadata, and a lifter for its method bodies.
    pub fn body_lifter(&mut self) -> (&ProgramMetadata, BodyLifter<'_, 'c>) {
        (
            &self.metadata,
            BodyLifter {
                metadata: &self.metadata,
                module: self.module,
                bodies: &self.bodies,
                func_methods: &mut self.func_methods,
                op_locations: &mut self.op_locations,
                lift_failures: &mut self.lift_failures,
                op_methods: &mut self.op_methods,
                op_frames: &mut self.op_frames,
                empty_slot_stubs: &mut self.empty_slot_stubs,
            },
        )
    }

    /// Every concrete method, lifted or not.
    pub fn concrete_methods(&self) -> &ConcreteMethods {
        &self.bodies.sources
    }

    /// Which classes the reports list with the library's issues. These are the classes passed
    /// as the standard library, and those with a name that only the library or the JDK has.
    pub fn library_classes(&self) -> impl Fn(&str) -> bool + '_ {
        let passed: FxHashSet<&str> = self.class_names[..self.passed_library]
            .iter()
            .map(String::as_str)
            .collect();
        move |class| passed.contains(class) || is_library_class(class) || is_jdk_class(class)
    }

    /// Finalizers declared by classes that can have instances. An inherited finalizer is
    /// reported at its declaring class, once, when an instantiated subclass uses it.
    pub fn finalizer_warnings(&self, instantiated: &FxHashSet<String>) -> Vec<Finding> {
        let mut declarations = BTreeSet::new();
        let mut walked = FxHashSet::default();
        for class in instantiated {
            let mut current = Some(class.as_str());
            while let Some(name) = current {
                if !walked.insert(name.to_owned()) {
                    break;
                }
                let Some(info) = self.metadata.get(name) else {
                    break;
                };
                let finalizer = info.methods.iter().find(|method| {
                    method.name == "finalize"
                        && method.descriptor == "()V"
                        && !method.is_static
                        && method.visibility != crate::hierarchy::Visibility::Private
                        && !method.is_abstract
                });
                if let Some(method) = finalizer {
                    if !is_library_class(name) {
                        declarations.insert((
                            name.to_owned(),
                            method.symbol.clone(),
                            method.is_native,
                        ));
                    }
                    break;
                }
                current = info.super_name.as_deref();
            }
        }
        declarations
            .into_iter()
            .filter(|(_, symbol, is_native)| {
                if *is_native {
                    return true;
                }
                let source = self.bodies.sources.0.get(symbol)
                    .expect("a concrete non-native finalizer has a body source");
                let BodySource::Method { class: slot, method } = *source else {
                    panic!("a concrete non-native finalizer has a class-file method body");
                };
                let cf = self.bodies.class_file(slot)
                    .expect("a non-library finalizer's class file was parsed at input");
                !cf.methods[method].attributes.iter().any(|attribute| {
                    matches!(attribute, Attribute::Code { code, .. } if code.as_slice() == [Instruction::Return])
                })
            })
            .map(|(class, _, _)| {
                Finding::ignored(
                    FindingKind::FinalizerNeverRuns { class: class.clone() },
                    FindingLocation::from_method_site(&MethodId {
                        class,
                        name: "finalize".to_owned(),
                        descriptor: "()V".to_owned(),
                    }, None),
                )
            })
            .collect()
    }

    /// Each input class with those of its concrete methods that `keep` selects, in class file
    /// order. Every method kept must have been lifted. One whose lifting stopped at a finding is
    /// partially analyzed.
    pub fn catalog(
        &self,
        keep: impl Fn(&str) -> bool,
    ) -> Result<Vec<CheckedClassInfo>, FrontendError> {
        let failed: FxHashSet<&str> = self
            .lift_failures
            .iter()
            .map(|f| f.symbol.as_str())
            .collect();
        let mut classes = Vec::with_capacity(self.class_names.len());
        for (class_idx, name) in self.class_names.iter().enumerate() {
            if is_package_info(name) {
                continue;
            }
            let info = self
                .metadata
                .get(name)
                .expect("an input class has metadata");
            let mut methods = Vec::new();
            for method in &info.methods[..self.bodies.input_method_counts[class_idx]] {
                if method.is_native || method.is_abstract {
                    continue;
                }
                // Runtime binding may rename the metadata symbol; the input declaration keeps
                // its Java symbol.
                let symbol = mangle_method_symbol(name, &method.name, &method.descriptor);
                if !keep(&symbol) {
                    continue;
                }
                let lifted = self.func_methods.contains_key(&symbol);
                assert!(
                    lifted || failed.contains(symbol.as_str()),
                    "`{symbol}` is catalogued but was never lifted"
                );
                methods.push(CheckedMethodInfo {
                    name: method.name.clone(),
                    descriptor: method.descriptor.clone(),
                    symbol,
                    partially_analyzed: !lifted,
                });
            }
            classes.push(CheckedClassInfo {
                name: name.clone(),
                methods,
            });
        }
        Ok(classes)
    }

    /// Typed `catch` handlers declared in `symbol`'s JVM `Code` exception table, including
    /// handlers whose `try` region has no throwing bytecode and therefore no dispatch block in the
    /// lifted IR. Computed on demand so normal builds pay nothing. `symbol` must be lifted.
    pub fn declared_catch_handlers(&self, symbol: &str) -> Vec<DeclaredCatchHandler> {
        let Some(&BodySource::Method { class, method }) = self.bodies.sources.0.get(symbol) else {
            return Vec::new();
        };
        let cf = self.bodies.loaded_class_file(class);
        let m = &cf.methods[method];
        let cp = &cf.constant_pool;
        let Some((code, exception_table, code_attrs)) = m.attributes.iter().find_map(|a| match a {
            Attribute::Code {
                code,
                exception_table,
                attributes,
                ..
            } => Some((
                code.as_slice(),
                exception_table.as_slice(),
                attributes.as_slice(),
            )),
            _ => None,
        }) else {
            return Vec::new();
        };
        if exception_table.is_empty() {
            return Vec::new();
        }
        let offsets = CodeOffsets::new(code);
        let line_table = extract_line_table(code_attrs, &m.attributes, &offsets).ok();
        let mut seen: FxHashSet<(u32, String)> = FxHashSet::default();
        let mut out = Vec::new();
        for entry in exception_table {
            if entry.catch_type == 0 {
                continue;
            }
            let Ok(cls) = cp.try_get_class(entry.catch_type) else {
                continue;
            };
            let catch_class = cls.to_rust_string();
            let handler_pc = u32::from(entry.handler_pc);
            if !seen.insert((handler_pc, catch_class.clone())) {
                continue;
            }
            let Ok(handler_idx) = offsets.index_at(i64::from(entry.handler_pc)) else {
                continue;
            };
            let line = line_table
                .as_ref()
                .and_then(|lt| lookup_source_line(lt, handler_idx));
            out.push(DeclaredCatchHandler {
                catch_class,
                handler_idx,
                handler_pc,
                line,
            });
        }
        out
    }

    /// Puts the module's functions and static fields in class file order, whatever order the
    /// bodies were lifted in, with the stubs of empty table entries last in symbol order, sorts
    /// `lift_failures` the same way, and verifies the module.
    pub fn finish_lifting(&mut self, ctx: &mut Context) -> Result<(), FrontendError> {
        let order = &self.bodies.order;
        let stub_position = |symbol: &str| {
            let rank = self
                .empty_slot_stubs
                .range::<str, _>((
                    std::ops::Bound::Unbounded,
                    std::ops::Bound::Excluded(symbol),
                ))
                .count();
            assert!(
                self.empty_slot_stubs.contains(symbol),
                "`{symbol}` is neither a class file member nor a stub"
            );
            order.len() + rank
        };
        let body = self.module.get_body(ctx, 0);
        let mut placed: Vec<(usize, Ptr<Operation>)> = Vec::new();
        for op in body.deref(ctx).iter(ctx) {
            let symbol = if let Some(func) = Operation::get_op::<FuncOp>(op, ctx) {
                func.get_symbol_name(ctx).to_string()
            } else if let Some(field) = Operation::get_op::<JavaStaticFieldOp>(op, ctx) {
                field.symbol(ctx)
            } else {
                continue;
            };
            let position = order
                .get(&symbol)
                .copied()
                .unwrap_or_else(|| stub_position(&symbol));
            placed.push((position, op));
        }
        if !placed.is_sorted_by_key(|(position, _)| *position) {
            placed.sort_by_key(|(position, _)| *position);
            for (_, op) in &placed {
                op.unlink(ctx);
                op.insert_at_back(body, ctx);
            }
        }
        self.lift_failures.sort_by_key(|f| order[&f.symbol]);
        verify_op(&self.module, ctx).map_err(|e| FrontendError::Verification(e.to_string()))
    }
}

/// Lifts method bodies into a `LiftedProgram`'s module on demand.
pub struct BodyLifter<'a, 'c> {
    metadata: &'a ProgramMetadata,
    module: ModuleOp,
    bodies: &'a MethodBodies<'c>,
    func_methods: &'a mut FxHashMap<String, MethodId>,
    op_locations: &'a mut FxHashMap<Ptr<Operation>, BytecodeSite>,
    lift_failures: &'a mut Vec<LiftFailure>,
    op_methods: &'a mut FxHashMap<Ptr<Operation>, MethodId>,
    op_frames: &'a mut OpFrames,
    empty_slot_stubs: &'a mut BTreeSet<String>,
}

impl<'a> BodyLifter<'a, '_> {
    /// Builds the stub that `slot`'s table entry calls and appends it to the module. A stub
    /// with no frame of its own is synthesized, so a trace shows the caller's frame on top.
    pub fn lift_empty_slot(&mut self, ctx: &mut Context, slot: &EmptySlot) -> FuncOp {
        assert!(
            self.empty_slot_stubs.insert(slot.symbol.clone()),
            "stub `{}` is lifted twice",
            slot.symbol
        );
        let func = emit_empty_slot_stub(ctx, slot, self.metadata, self.op_locations);
        self.module.append_operation(ctx, func.get_operation(), 0);
        self.func_methods.insert(
            slot.symbol.clone(),
            MethodId {
                class: slot.class.clone(),
                name: slot.name.clone(),
                descriptor: slot.descriptor.clone(),
            },
        );
        if !slot.has_frame {
            self.op_frames.synthesized.insert(slot.symbol.clone());
        }
        func
    }

    /// Every concrete method, lifted or not.
    pub fn concrete_methods(&self) -> &'a ConcreteMethods {
        &self.bodies.sources
    }

    /// Lifts the body of the concrete method `symbol`, which must not be lifted yet, and
    /// appends it to the module. Its findings are recorded in `lift_failures`. A method whose
    /// lifting stops at one gives `None`.
    pub fn lift(
        &mut self,
        ctx: &mut Context,
        symbol: &str,
    ) -> Result<Option<FuncOp>, FrontendError> {
        let bodies = self.bodies;
        let source = *bodies
            .sources
            .0
            .get(symbol)
            .unwrap_or_else(|| panic!("`{symbol}` is not a concrete method"));
        // A closure's methods allocate it, cast to the classes it names and call its
        // implementation, so one of them that cannot be loaded refuses all of them.
        let refused_closure = match source {
            BodySource::Method { .. } | BodySource::Launcher => None,
            BodySource::LambdaInit(lambda)
            | BodySource::LambdaClinit(lambda)
            | BodySource::LambdaSam { lambda, .. } => {
                let lambda = &bodies.lambdas[lambda];
                lambda
                    .classes_named()
                    .find_map(|class| self.metadata.load_failure_of(class))
                    .map(|failure| (lambda, failure.clone()))
            }
        };
        let mut findings = Vec::new();
        let (lifted, method_id) = match source {
            _ if let Some((lambda, failure)) = refused_closure => (
                Err(lambda.refusal(failure.into())),
                lambda.host_method.clone(),
            ),
            BodySource::Method { class, method } => {
                let method_idx = method;
                let cf = bodies.class_file(class)?;
                let method = &cf.methods[method_idx];
                let cp = &cf.constant_pool;
                let method_id = MethodId {
                    class: cf.class_name()?.to_rust_string(),
                    name: cp.try_get_utf8(method.name_index)?.to_rust_string(),
                    descriptor: cp.try_get_utf8(method.descriptor_index)?.to_rust_string(),
                };

                // The metadata records methods in class file order, so its method at the same
                // index must be this one, whatever class file the body is read from.
                let info = &self.metadata.classes[self.metadata.class_index[&method_id.class]]
                    .methods[method_idx];
                assert!(
                    info.name == method_id.name && info.descriptor == method_id.descriptor,
                    "{}: metadata method {method_idx} is {}{}, its class file has {}{}",
                    method_id.class,
                    info.name,
                    info.descriptor,
                    method_id.name,
                    method_id.descriptor
                );
                let is_static = method.access_flags.contains(MethodAccessFlags::STATIC);
                let lifted = lift_method(
                    ctx,
                    cf,
                    cp,
                    &method_id,
                    method,
                    is_static,
                    symbol,
                    &bodies.lambda_sites,
                    &bodies.handle_sites,
                    bodies.upcalls,
                    self.metadata,
                    self.op_locations,
                    self.op_methods,
                    self.op_frames,
                    &mut findings,
                );
                (lifted, method_id)
            }
            BodySource::Launcher => {
                let launch = bodies.launch.as_ref().expect("a launcher has its launch");
                let func = launch.emit_launcher(ctx, self.metadata, self.op_locations);
                (Ok(func), launch.launcher_id())
            }
            BodySource::LambdaInit(lambda) => {
                let lambda = &bodies.lambdas[lambda];
                let func = emit_lambda_init(ctx, lambda, self.op_locations);
                (Ok(func), lambda.host_method.clone())
            }
            BodySource::LambdaClinit(lambda) => {
                let lambda = &bodies.lambdas[lambda];
                let func = emit_lambda_clinit(ctx, lambda, self.op_locations);
                (Ok(func), lambda.host_method.clone())
            }
            BodySource::LambdaSam { lambda, bridge } => {
                let lambda = &bodies.lambdas[lambda];
                let sig = match bridge {
                    Some(bridge) => &lambda.bridges[bridge].1,
                    None => &lambda.sam_sig,
                };
                let lifted =
                    emit_lambda_sam(ctx, lambda, sig, symbol, self.metadata, self.op_locations);
                if let Ok(func) = &lifted {
                    findings.extend(absent_cast_findings(ctx, *func, lambda, self.metadata));
                }
                (lifted, lambda.host_method.clone())
            }
        };
        self.lift_failures
            .extend(findings.into_iter().map(|finding| LiftFailure {
                symbol: symbol.to_owned(),
                finding,
            }));
        match lifted {
            Ok(func) => {
                self.module.append_operation(ctx, func.get_operation(), 0);
                self.func_methods.insert(symbol.to_owned(), method_id);
                Ok(Some(func))
            }
            Err(FrontendError::Unsupported(finding)) => {
                self.lift_failures.push(LiftFailure {
                    symbol: symbol.to_owned(),
                    finding: *finding,
                });
                Ok(None)
            }
            Err(err) => Err(err),
        }
    }
}

/// The casts of a lambda's interface method to types the program does not contain. A lambda
/// over a JDK type the library lacks passes the site check.
fn absent_cast_findings(
    ctx: &Context,
    func: FuncOp,
    lambda: &SynthesizedLambda,
    metadata: &ProgramMetadata,
) -> Vec<Finding> {
    let mut findings = Vec::new();
    for block in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in block.deref(ctx).iter(ctx) {
            let Some(cast) = Operation::get_op::<JavaCheckCastOp>(op, ctx) else {
                continue;
            };
            if let Some(class) = metadata.absent_class(&cast.target(ctx)) {
                let kind = FindingKind::UnresolvedClass {
                    class: class.to_owned(),
                };
                findings.push(Finding::unsupported(kind, lambda.site_location()));
            }
        }
    }
    findings
}

/// Lifts a set of parsed `ClassFile`s into a single verified `pliron` `ModuleOp` in the `java`
/// dialect alongside the topologically sorted `ProgramMetadata`, lifting every concrete method.
/// A method whose lifting stops at a finding is recorded in `lift_failures` and lifting
/// continues.
pub fn lift_program<'c>(
    ctx: &mut Context,
    class_files: Vec<ClassFile<'c>>,
    entry_class: &str,
) -> Result<LiftedProgram<'c>, FrontendError> {
    let mut program = load_program(
        ctx,
        None,
        class_files,
        KnownFacts::default(),
        Some(entry_class),
    )?;
    lift_every_body(ctx, &mut program)?;
    program.finish_lifting(ctx)?;
    Ok(program)
}

/// Lifts every concrete method of `class_files` in check mode, with no entry class.
pub fn lift_program_for_check<'c>(
    ctx: &mut Context,
    class_files: Vec<ClassFile<'c>>,
    known: KnownFacts,
) -> Result<LiftedProgram<'c>, FrontendError> {
    let mut program = load_program(ctx, None, class_files, known, None)?;
    lift_every_body(ctx, &mut program)?;
    program.finish_lifting(ctx)?;
    Ok(program)
}

/// Builds the metadata, class declarations and static fields of `library`'s classes followed
/// by `class_files`, and lifts no method body. Bodies are lifted on demand through
/// [`LiftedProgram::body_lifter`], and [`LiftedProgram::finish_lifting`] completes the module.
pub fn lift_program_lazily<'c>(
    ctx: &mut Context,
    library: Option<IndexedLibrary<'c>>,
    class_files: Vec<ClassFile<'c>>,
    known: KnownFacts,
    entry_class: &str,
) -> Result<LiftedProgram<'c>, FrontendError> {
    load_program(ctx, library, class_files, known, Some(entry_class))
}

/// Refuses the first class file compiled with `--enable-preview`, before anything reads its
/// bytecode. The standard library is never preview, which its build in brolgac asserts, so an
/// indexed library's classes are not passed here.
fn refuse_preview_classes(class_files: &[ClassFile]) -> Result<(), FrontendError> {
    let Some(cf) = class_files.iter().find(|cf| cf.version.is_preview()) else {
        return Ok(());
    };
    let class = cf.class_name()?.to_rust_string();
    Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
        FindingKind::PreviewClassFile {
            class: class.clone(),
            major: cf.version.major(),
            minor: cf.version.minor(),
        },
        FindingLocation {
            class,
            method_name: String::new(),
            method_descriptor: String::new(),
            bytecode_offset: None,
            line: None,
        },
    ))))
}

/// The library classes that a generated class of the same name replaces.
pub(crate) const REPLACEABLE: [&str; 2] = [services::CLASS_PATH_PROVIDERS, bundles::BUNDLE_FACTORY];

/// Facts already extracted from a run of the class files a lift is given, so that a class
/// looked at before the lift is not worked through again.
#[derive(Default)]
pub struct KnownFacts {
    first: usize,
    facts: Vec<ClassFacts>,
    set_aside: FxHashSet<String>,
}

/// A class file with its facts, when they are known.
type ProgramClass<'c> = (ClassFile<'c>, Option<ClassFacts>);

impl KnownFacts {
    /// `facts` are those of the class files from index `first` on, in their order.
    pub fn new(first: usize, facts: Vec<ClassFacts>) -> Self {
        Self {
            first,
            facts,
            set_aside: FxHashSet::default(),
        }
    }

    /// With the names of the classes whose files were left out of the program.
    pub fn without(mut self, set_aside: impl IntoIterator<Item = String>) -> Self {
        self.set_aside = set_aside.into_iter().collect();
        self
    }

    /// The same facts for a list that has `count` more class files ahead.
    pub(crate) fn after(mut self, count: usize) -> Self {
        self.first += count;
        self
    }

    fn pair_with<'c>(
        self,
        class_files: Vec<ClassFile<'c>>,
    ) -> Result<Vec<ProgramClass<'c>>, FrontendError> {
        let mut facts = self.facts.into_iter();
        let mut out = Vec::with_capacity(class_files.len());
        for (index, cf) in class_files.into_iter().enumerate() {
            let known = (index >= self.first).then(|| facts.next()).flatten();
            if let Some(known) = &known {
                debug_assert_eq!(known.info.name, cf.class_name()?.to_rust_string());
            }
            out.push((cf, known));
        }
        assert!(
            facts.next().is_none(),
            "facts for a class file that is not there"
        );
        Ok(out)
    }
}

fn facts_of(cf: &ClassFile, known: Option<ClassFacts>) -> Result<ClassFacts, FrontendError> {
    match known {
        Some(facts) => Ok(facts),
        None => ClassFacts::from_class_file(cf),
    }
}

/// Splits the generated classes that replace an indexed library class from `class_files`: each
/// such class with the library slot it takes. Only the [`REPLACEABLE`] classes are replaced.
#[allow(
    clippy::type_complexity,
    reason = "One caller takes both lists apart at once."
)]
fn take_library_replacements<'c>(
    library: &[ClassFacts],
    class_files: Vec<ProgramClass<'c>>,
) -> Result<(Vec<(usize, ProgramClass<'c>)>, Vec<ProgramClass<'c>>), FrontendError> {
    let mut replacements = Vec::new();
    let mut rest: Vec<ProgramClass<'c>> = Vec::with_capacity(class_files.len());
    for class in class_files {
        let name = class.0.class_name()?.to_rust_string();
        let slot = if REPLACEABLE.contains(&name.as_str()) {
            library.iter().position(|class| class.info.name == name)
        } else {
            None
        };
        match slot {
            Some(slot) => replacements.push((slot, class)),
            // With the library among the input class files, the later, generated class wins.
            None => {
                if REPLACEABLE.contains(&name.as_str()) {
                    let mut kept = Vec::with_capacity(rest.len() + 1);
                    for earlier in rest {
                        if earlier.0.class_name()?.to_rust_string() != name {
                            kept.push(earlier);
                        }
                    }
                    rest = kept;
                }
                rest.push(class);
            }
        }
    }
    Ok((replacements, rest))
}

/// Lifts every concrete method in class file order, cataloguing each class's methods in
/// `checked_classes`.
fn lift_every_body(ctx: &mut Context, program: &mut LiftedProgram) -> Result<(), FrontendError> {
    let classes = input_methods(&program.bodies)?;
    let (_, mut lifter) = program.body_lifter();
    for method in classes.iter().flat_map(|(_, methods)| methods) {
        lifter.lift(ctx, &method.symbol)?;
    }
    let bodies = lifter.bodies;
    for lambda in &bodies.lambdas {
        let init = mangle_method_symbol(&lambda.class_name, "<init>", &lambda.init_descriptor);
        lifter.lift(ctx, &init)?;
        if lambda.is_singleton() {
            lifter.lift(ctx, &lambda.clinit_symbol())?;
        }
        let sam_descriptors = std::iter::once(&lambda.sam_descriptor)
            .chain(lambda.bridges.iter().map(|(descriptor, _)| descriptor));
        for descriptor in sam_descriptors {
            let sam = mangle_method_symbol(&lambda.class_name, &lambda.sam_name, descriptor);
            lifter.lift(ctx, &sam)?;
        }
    }
    program.checked_classes = program.catalog(|_| true)?;
    Ok(())
}

/// A method of an input class file, as check mode lists it.
struct InputMethod {
    symbol: String,
}

/// Each input class but `package-info`, with its concrete methods, in class file order.
fn input_methods(bodies: &MethodBodies) -> Result<Vec<(String, Vec<InputMethod>)>, FrontendError> {
    let files = bodies
        .class_files
        .as_ref()
        .expect("class files remain available while cataloguing");
    let mut classes = Vec::with_capacity(files.len());
    for class in 0..files.len() {
        let cf = bodies.class_file(class)?;
        let cp = &cf.constant_pool;
        let class_name = cf.class_name()?.to_rust_string();
        if is_package_info(&class_name) {
            continue;
        }
        let mut methods = Vec::new();
        for method in &cf.methods {
            if method.access_flags.contains(MethodAccessFlags::ABSTRACT)
                || method.access_flags.contains(MethodAccessFlags::NATIVE)
            {
                continue;
            }
            let name = cp.try_get_utf8(method.name_index)?.to_rust_string();
            let descriptor = cp.try_get_utf8(method.descriptor_index)?.to_rust_string();
            let symbol = mangle_method_symbol(&class_name, &name, &descriptor);
            methods.push(InputMethod { symbol });
        }
        classes.push((class_name, methods));
    }
    Ok(classes)
}

/// Builds the class-level parts of a program from `library`'s classes followed by
/// `class_files`: the metadata, a class declaration per user class, every static field, and
/// where each concrete method's body comes from. Everything but the bodies comes from each
/// class's [`ClassFacts`]: the index's for a library class, the `known` ones, and extracted here
/// for the others.
fn load_program<'c>(
    ctx: &mut Context,
    library: Option<IndexedLibrary<'c>>,
    class_files: Vec<ClassFile<'c>>,
    known: KnownFacts,
    entry_class: Option<&str>,
) -> Result<LiftedProgram<'c>, FrontendError> {
    refuse_preview_classes(&class_files)?;
    let (library, mut facts) = match library {
        Some(IndexedLibrary { classes, facts }) => {
            assert_eq!(
                classes.len(),
                facts.len(),
                "one fact record per library class"
            );
            (Some(classes), facts)
        }
        None => (None, Vec::new()),
    };
    let library_len = facts.len();
    let mut known = known;
    let set_aside = std::mem::take(&mut known.set_aside);
    let class_files = known.pair_with(class_files)?;
    let (replacements, class_files) = take_library_replacements(&facts, class_files)?;
    let mut replaced = Vec::with_capacity(replacements.len());
    for (slot, (cf, known)) in replacements {
        facts[slot] = facts_of(&cf, known)?;
        replaced.push((slot, cf));
    }
    let replacements = replaced;
    facts.reserve(class_files.len());
    let mut program = Vec::with_capacity(class_files.len());
    for (cf, known) in class_files {
        facts.push(facts_of(&cf, known)?);
        program.push(cf);
    }
    let class_files = program;
    // The classes of the program's method handles follow every class of its own.
    let handles = handles::plan(&class_files, &facts)?;
    let vars = var_handles::plan(&class_files, &facts, &handles.classes)?;
    let updaters = updaters::plan(&class_files, &facts)?;
    let mut class_files = class_files;
    for cf in handles
        .classes
        .into_iter()
        .chain(vars.classes)
        .chain(updaters.classes)
    {
        facts.push(ClassFacts::from_class_file(&cf)?);
        class_files.push(cf);
    }
    let class_names: Vec<String> = facts.iter().map(|class| class.info.name.clone()).collect();
    let input_method_counts = facts.iter().map(|class| class.info.methods.len()).collect();
    let (lambdas, lambda_sites) = name_lambdas(&mut facts);
    let mut static_values = Vec::with_capacity(facts.len());
    let mut source_files = FxHashMap::default();
    let mut signatures = FxHashMap::default();
    let mut declaring_classes = FxHashMap::default();
    let mut enclosing_classes = FxHashMap::default();
    let mut generic_methods = FxHashMap::default();
    // `Class` is built in, so it has no class file to say this.
    signatures.insert(
        "java/lang/Class".to_owned(),
        crate::hierarchy::CLASS_SIGNATURE.to_owned(),
    );
    for class in &mut facts {
        if let Some(signature) = class.signature.take() {
            signatures.insert(class.info.name.clone(), signature);
        }
        if let Some(outer) = class.declaring_class.take() {
            declaring_classes.insert(class.info.name.clone(), outer);
        }
        if let Some(enclosing) = class.enclosing.take() {
            enclosing_classes.insert(class.info.name.clone(), enclosing);
        }
        for (method, signature) in class.generic_methods.drain(..) {
            generic_methods.insert((class.info.name.clone(), method), signature);
        }
        static_values.push(std::mem::take(&mut class.static_values));
        if let Some(file) = class.source_file.take() {
            source_files.insert(class.info.name.clone(), file);
        }
    }
    let mut metadata = build_metadata_without(facts, &lambdas, entry_class, &set_aside)?;
    metadata.signatures = signatures;
    metadata.declaring_classes = declaring_classes;
    metadata.enclosing_classes = enclosing_classes;
    metadata.generic_methods = generic_methods;
    let module = ModuleOp::new(ctx, make_ident(entry_class.unwrap_or("check")));

    let mut sources: FxHashMap<String, BodySource> = FxHashMap::default();
    let mut order: FxHashMap<String, usize> = FxHashMap::default();

    for info in &metadata.classes {
        if info.origin == ClassOrigin::User {
            let decl = JavaClassDeclOp::new(ctx, &info.name, info.super_name.as_deref());
            module.append_operation(ctx, decl.get_operation(), 0);
        }
    }

    for (class_idx, (class_name, values)) in class_names.iter().zip(static_values).enumerate() {
        let class_name = class_name.as_str();
        if is_package_info(class_name) {
            continue;
        }
        let info = &metadata.classes[metadata.class_index[class_name]];

        for (field, value) in info.static_fields.iter().zip(values) {
            let pliron_ty = jvm_type_to_pliron(ctx, &field.jvm_type);
            let symbol = mangle_field_symbol(class_name, &field.name, &field.descriptor);
            order.insert(symbol.clone(), order.len());
            let field_op = match value {
                None => JavaStaticFieldOp::new(ctx, symbol, pliron_ty, None),
                Some(StaticValue::Bits(bits)) => {
                    JavaStaticFieldOp::new(ctx, symbol, pliron_ty, Some(bits))
                }
                Some(StaticValue::String(units)) => {
                    let op = JavaStaticFieldOp::new(ctx, symbol, pliron_ty, None);
                    op.set_init_string(ctx, units);
                    op
                }
            };
            module.append_operation(ctx, field_op.get_operation(), 0);
        }

        // `BodySource::Method` indexes the class file's methods, which the metadata lists in
        // class file order.
        for (method_idx, method) in info.methods.iter().enumerate() {
            if method.is_abstract || method.is_native {
                continue;
            }
            order.insert(method.symbol.clone(), order.len());
            sources.insert(
                method.symbol.clone(),
                BodySource::Method {
                    class: class_idx,
                    method: method_idx,
                },
            );
        }
    }

    let mut synthesized = FxHashSet::default();
    let mut adapters = FxHashMap::default();
    for (idx, lambda) in lambdas.iter().enumerate() {
        let init = mangle_method_symbol(&lambda.class_name, "<init>", &lambda.init_descriptor);
        let sam =
            mangle_method_symbol(&lambda.class_name, &lambda.sam_name, &lambda.sam_descriptor);
        synthesized.insert(init.clone());
        synthesized.insert(sam.clone());
        adapters.insert(sam.clone(), lambda.site);
        order.insert(init.clone(), order.len());
        sources.insert(init, BodySource::LambdaInit(idx));
        order.insert(sam.clone(), order.len());
        sources.insert(
            sam,
            BodySource::LambdaSam {
                lambda: idx,
                bridge: None,
            },
        );
        for (bridge, (descriptor, _)) in lambda.bridges.iter().enumerate() {
            let symbol = mangle_method_symbol(&lambda.class_name, &lambda.sam_name, descriptor);
            synthesized.insert(symbol.clone());
            adapters.insert(symbol.clone(), lambda.site);
            order.insert(symbol.clone(), order.len());
            sources.insert(
                symbol,
                BodySource::LambdaSam {
                    lambda: idx,
                    bridge: Some(bridge),
                },
            );
        }
        if lambda.is_singleton() {
            let descriptor = lambda.instance_descriptor();
            let field = mangle_field_symbol(&lambda.class_name, LAMBDA_INSTANCE_FIELD, &descriptor);
            order.insert(field.clone(), order.len());
            let ty = jvm_type_to_pliron(ctx, &JvmType::Reference(lambda.class_name.clone()));
            let field_op = JavaStaticFieldOp::new(ctx, field, ty, None);
            module.append_operation(ctx, field_op.get_operation(), 0);
            let clinit = lambda.clinit_symbol();
            synthesized.insert(clinit.clone());
            order.insert(clinit.clone(), order.len());
            sources.insert(clinit, BodySource::LambdaClinit(idx));
        }
    }

    let launch = entry_class
        .map(|class| Launch::of(&metadata, class))
        .transpose()?;
    if let Some(launch) = &launch {
        metadata.entry_symbol = launch.entry_symbol();
        if launch.needs_launcher() {
            launch.declare_launcher(&mut metadata);
            let symbol = launch.entry_symbol();
            synthesized.insert(symbol.clone());
            order.insert(symbol.clone(), order.len());
            sources.insert(symbol, BodySource::Launcher);
        }
    }

    // After the bodies are listed, which follow each class file's own methods.
    spliterator_streams::route(&mut metadata)?;

    let lambda_captures = lambdas
        .iter()
        .map(|l| (l.class_name.clone(), l.captured_types.len()))
        .collect();
    Ok(LiftedProgram {
        module,
        metadata,
        func_methods: FxHashMap::default(),
        op_locations: FxHashMap::default(),
        op_methods: FxHashMap::default(),
        op_frames: OpFrames {
            source_files,
            synthesized,
            adapters,
            ..OpFrames::default()
        },
        lift_failures: Vec::new(),
        checked_classes: Vec::new(),
        lambda_captures,
        empty_slot_stubs: BTreeSet::new(),
        bodies: MethodBodies {
            class_files: Some({
                let mut replacements: FxHashMap<usize, ClassFile<'c>> =
                    replacements.into_iter().collect();
                (0..library_len)
                    .map(|class| match replacements.remove(&class) {
                        Some(cf) => ClassSlot::Parsed(cf),
                        None => ClassSlot::Library {
                            class,
                            parsed: OnceCell::new(),
                        },
                    })
                    .chain(class_files.into_iter().map(ClassSlot::Parsed))
                    .collect()
            }),
            input_method_counts,
            library,
            lambdas,
            lambda_sites,
            handle_sites: handles::Sites {
                lookups: handles.sites,
                var_finds: vars.finds,
                var_accesses: vars.accesses,
                updater_finds: updaters.finds,
                view_factory: vars.view_factory,
                array_factory: vars.array_factory,
                buffer_factory: vars.buffer_factory,
            },
            upcalls: handles.upcalls,
            launch,
            sources: ConcreteMethods(sources),
            order,
        },
        class_names,
        passed_library: library_len,
    })
}

#[derive(Debug, Clone)]
struct ResolvedHandler {
    start_pc: usize,
    end_pc: usize,
    handler_pc: usize,
    catch_class: Option<String>,
}

/// Whether any instruction stores to local `slot`.
fn stores_local(instructions: &[Instruction], slot: u16) -> bool {
    use Instruction as I;
    let byte = u8::try_from(slot).ok();
    instructions.iter().any(|instruction| match instruction {
        I::Istore_0 | I::Lstore_0 | I::Fstore_0 | I::Dstore_0 | I::Astore_0 => slot == 0,
        I::Istore_1 | I::Lstore_1 | I::Fstore_1 | I::Dstore_1 | I::Astore_1 => slot == 1,
        I::Istore_2 | I::Lstore_2 | I::Fstore_2 | I::Dstore_2 | I::Astore_2 => slot == 2,
        I::Istore_3 | I::Lstore_3 | I::Fstore_3 | I::Dstore_3 | I::Astore_3 => slot == 3,
        I::Istore(s) | I::Lstore(s) | I::Fstore(s) | I::Dstore(s) | I::Astore(s) => {
            Some(*s) == byte
        }
        I::Istore_w(s) | I::Lstore_w(s) | I::Fstore_w(s) | I::Dstore_w(s) | I::Astore_w(s) => {
            *s == slot
        }
        _ => false,
    })
}

/// The static arguments of the call site that constant `index` names, as constant pool indices.
fn bootstrap_arguments<'c>(cf: &'c ClassFile<'_>, index: u16) -> &'c [u16] {
    let Some(Constant::InvokeDynamic {
        bootstrap_method_attr_index,
        ..
    }) = cf.constant_pool.get(index)
    else {
        return &[];
    };
    cf.attributes
        .iter()
        .find_map(|attribute| match attribute {
            Attribute::BootstrapMethods { methods, .. } => {
                methods.get(usize::from(*bootstrap_method_attr_index))
            }
            _ => None,
        })
        .map_or(&[], |method| method.arguments.as_slice())
}

/// The member that an instruction uses on an object of this class only, and how many operands
/// lie above that object.
struct ReceiverNeed {
    above: usize,
    owner: String,
    name: String,
    descriptor: String,
}

/// The annotation by which a library method asks its callers to take it in.
pub(crate) const INLINE_ANNOTATION: &str = "Lbrolga/internal/Inline;";

fn asks_to_be_inlined(cp: &ConstantPool, method: &Method) -> Result<bool, FrontendError> {
    for attribute in &method.attributes {
        if let Attribute::RuntimeInvisibleAnnotations { annotations, .. } = attribute {
            for annotation in annotations {
                if cp.try_get_utf8(annotation.type_index)? == INLINE_ANNOTATION {
                    return Ok(true);
                }
            }
        }
    }
    Ok(false)
}

/// Moves the lines of a regex variant to those of the method it stands in for, so a trace
/// reads the same through either. A variant that keeps a pattern is written line for line like
/// its method. One that searches for text is not, so all of it takes the method's first line.
fn take_written_lines(
    lines: &mut [(usize, u32)],
    cf: &ClassFile<'_>,
    variant: &MethodId,
) -> Result<(), FrontendError> {
    let written = regex_calls::written_name(&variant.class, &variant.name);
    if written == variant.name || regex_calls::is_helper(&variant.class, &variant.name) {
        return Ok(());
    }
    let cp = &cf.constant_pool;
    let mut found = None;
    for method in &cf.methods {
        if cp.try_get_utf8(method.name_index)?.to_rust_string() != written
            || cp.try_get_utf8(method.descriptor_index)?.to_rust_string() != variant.descriptor
        {
            continue;
        }
        found = method.attributes.iter().find_map(|a| match a {
            Attribute::Code {
                code, attributes, ..
            } => Some((code, attributes, &method.attributes)),
            _ => None,
        });
    }
    let (code, code_attrs, method_attrs) = found.expect("a regex variant has its written method");
    let written_lines = extract_line_table(code_attrs, method_attrs, &CodeOffsets::new(code))?;
    let first = |table: &[(usize, u32)]| table.iter().map(|&(_, line)| line).min();
    if let (Some(from), Some(to)) = (first(lines), first(&written_lines)) {
        for (_, line) in lines {
            *line = if regex_calls::is_plain(&variant.name) {
                to
            } else {
                *line - from + to
            };
        }
    }
    Ok(())
}

#[allow(
    clippy::too_many_arguments,
    reason = "A method is lifted from its class, the program's tables and the lists lifting appends to."
)]
fn lift_method(
    ctx: &mut Context,
    cf: &ClassFile,
    cp: &ConstantPool,
    method_id: &MethodId,
    method: &Method,
    is_static: bool,
    mangled_sym: &str,
    lambda_sites: &LambdaSiteMap,
    handle_sites: &handles::Sites,
    upcalls: bool,
    metadata: &ProgramMetadata,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
    op_methods: &mut FxHashMap<Ptr<Operation>, MethodId>,
    op_frames: &mut OpFrames,
    findings: &mut Vec<Finding>,
) -> Result<FuncOp, FrontendError> {
    let class_name = method_id.class.as_str();
    let method_name = method_id.name.as_str();
    let method_desc = method_id.descriptor.as_str();
    let sig = parse_method_descriptor(method_desc)?;
    let (instructions, raw_handlers, code_attrs) = method
        .attributes
        .iter()
        .find_map(|a| match a {
            Attribute::Code {
                code,
                exception_table,
                attributes,
                ..
            } => Some((
                code.as_slice(),
                exception_table.as_slice(),
                attributes.as_slice(),
            )),
            _ => None,
        })
        .ok_or_else(|| FrontendError::MissingCode(format!("{class_name}.{method_name}")))?;

    let offsets = CodeOffsets::new(instructions);
    let mut line_table = extract_line_table(code_attrs, &method.attributes, &offsets)?;
    take_written_lines(&mut line_table, cf, method_id)?;

    let mut handlers = Vec::with_capacity(raw_handlers.len());
    for entry in raw_handlers {
        let catch_class = if entry.catch_type == 0 {
            None
        } else {
            Some(cp.try_get_class(entry.catch_type)?.to_rust_string())
        };
        handlers.push(ResolvedHandler {
            start_pc: offsets.index_at(i64::from(entry.range_pc.start))?,
            end_pc: offsets.index_at(i64::from(entry.range_pc.end))?,
            handler_pc: offsets.index_at(i64::from(entry.handler_pc))?,
            catch_class,
        });
    }

    let mut full_jvm_params = Vec::with_capacity(sig.params.len() + usize::from(!is_static));
    if !is_static {
        full_jvm_params.push(JvmType::Reference(class_name.to_owned()));
    }
    full_jvm_params.extend(sig.params.iter().cloned());

    let param_tys: Vec<TypeHandle> = full_jvm_params
        .iter()
        .map(|ty| jvm_type_to_pliron(ctx, ty))
        .collect();
    let ret_tys: Vec<TypeHandle> = sig
        .return_type
        .as_ref()
        .map(|ty| jvm_type_to_pliron(ctx, ty))
        .into_iter()
        .collect();

    let func_ty = FunctionType::get(ctx, param_tys, ret_tys);
    let func = FuncOp::new(ctx, make_ident(mangled_sym), func_ty);
    if is_library_class(class_name) && asks_to_be_inlined(cp, method)? {
        request_inline(ctx, func);
    }
    let func_region = func.get_region(ctx);
    let prologue_bb = func.get_entry_block(ctx);

    let leaders = collect_block_leaders(instructions, &handlers, &offsets)?;
    check_locking(
        instructions,
        &handlers,
        &offsets,
        &leaders,
        &line_table,
        method_id,
    )?;
    let mut bb_by_pc: FxHashMap<usize, Ptr<BasicBlock>> = FxHashMap::default();
    for &pc in &leaders {
        let label = make_ident(&format!("pc_{pc}"));
        let bb = BasicBlock::new(ctx, Some(label), vec![]);
        bb.insert_at_back(func_region, ctx);
        bb_by_pc.insert(pc, bb);
    }

    // Store function parameters into JVM local variable slots in a dedicated prologue block so
    // loops jumping back to pc 0 never collide with parameter block arguments.
    let param_vals: Vec<Value> = prologue_bb.deref(ctx).arguments().collect();
    let mut next_slot: u16 = 0;
    for (param_val, jvm_ty) in param_vals.into_iter().zip(&full_jvm_params) {
        let store = JavaLocalStoreOp::new(ctx, next_slot, param_val);
        store.get_operation().insert_at_back(prologue_bb, ctx);
        next_slot += jvm_ty.slot_width();
    }
    let start_bb = bb_by_pc[&0];
    let entry_br = JavaBrOp::new(ctx, start_bb, vec![]);
    entry_br.get_operation().insert_at_back(prologue_bb, ctx);

    let mut lifter = MethodLifter {
        ctx,
        cf,
        cp,
        class_name,
        metadata,
        method_id,
        offsets,
        line_table,
        op_locations,
        op_methods,
        op_frames,
        overpass: None,
        lambda_sites,
        handle_sites,
        upcalls,
        func_region,
        instructions,
        handlers,
        leaders_set: leaders.iter().copied().collect(),
        bb_by_pc,
        entry_stacks: FxHashMap::default(),
        dispatch_cache: FxHashMap::default(),
        worklist: VecDeque::new(),
        sig: &sig,
        uninit_strings: FxHashMap::default(),
        merge_incoming: FxHashMap::default(),
        receiver_needs: FxHashMap::default(),
        receivers: Vec::new(),
        uninit_objects: FxHashMap::default(),
        this_is_local_zero: !is_static && !stores_local(instructions, 0),
        entry_origins: FxHashMap::default(),
        pending_init: None,
        describes: !is_library_class(class_name),
        dereferences: Vec::new(),
        defined_at: FxHashMap::default(),
        findings,
    };

    lifter.entry_stacks.insert(0, Vec::new());
    lifter.entry_origins.insert(0, Vec::new());
    lifter.worklist.push_back(0);

    let lift_res: Result<(), FrontendError> = (|| {
        if !metadata.unloadable.is_empty() {
            lifter.check_loadable()?;
        }
        if !is_library_class(lifter.class_name) {
            lifter.check_access()?;
        }
        while let Some(block_pc) = lifter.worklist.pop_front() {
            lifter.lift_block(block_pc)?;
        }
        lifter.check_receivers(&full_jvm_params)?;
        lifter.report_absent_catch_types();
        lifter.describe_dereferences(code_attrs, is_static, next_slot, &full_jvm_params)?;
        Ok(())
    })();
    if let Err(err) = lift_res {
        Operation::erase(func.get_operation(), lifter.ctx);
        return Err(err);
    }
    let unreachable_bbs: Vec<Ptr<BasicBlock>> = leaders
        .iter()
        .filter(|pc| !lifter.entry_stacks.contains_key(pc))
        .map(|pc| lifter.bb_by_pc[pc])
        .collect();
    for dead_bb in unreachable_bbs {
        BasicBlock::erase(dead_bb, lifter.ctx);
    }

    Ok(func)
}

fn collect_block_leaders(
    instructions: &[Instruction],
    handlers: &[ResolvedHandler],
    offsets: &CodeOffsets,
) -> Result<Vec<usize>, FrontendError> {
    let mut leaders = BTreeSet::new();
    if !instructions.is_empty() {
        leaders.insert(0);
    }
    leaders.extend(handlers.iter().map(|handler| handler.handler_pc));

    for (idx, instr) in instructions.iter().enumerate() {
        let mut ends_block = matches!(
            instr,
            Instruction::Return
                | Instruction::Ireturn
                | Instruction::Lreturn
                | Instruction::Freturn
                | Instruction::Dreturn
                | Instruction::Areturn
                | Instruction::Athrow
        );
        for displacement in instr.branch_offsets() {
            leaders.insert(offsets.branch_target(idx, displacement)?);
            ends_block = true;
        }
        if ends_block && idx + 1 < instructions.len() {
            leaders.insert(idx + 1);
        }
    }

    Ok(leaders.into_iter().collect())
}

/// Refuses a method whose `monitorenter` and `monitorexit` are not structured as
/// `locking::check` describes.
fn check_locking(
    instructions: &[Instruction],
    handlers: &[ResolvedHandler],
    offsets: &CodeOffsets,
    leaders: &[usize],
    line_table: &[(usize, u32)],
    method_id: &MethodId,
) -> Result<(), FrontendError> {
    if !instructions
        .iter()
        .any(|i| matches!(i, Instruction::Monitorenter | Instruction::Monitorexit))
    {
        return Ok(());
    }
    let targets = instructions
        .iter()
        .enumerate()
        .map(|(idx, instr)| {
            instr
                .branch_offsets()
                .map(|displacement| offsets.branch_target(idx, displacement))
                .collect::<Result<Vec<_>, _>>()
        })
        .collect::<Result<Vec<_>, _>>()?;
    let handlers: Vec<locking::Handler> = handlers
        .iter()
        .map(|h| locking::Handler {
            start: h.start_pc,
            end: h.end_pc,
            target: h.handler_pc,
            catch_all: h.catch_class.is_none(),
        })
        .collect();
    let leaders = leaders.iter().copied().collect();
    locking::check(instructions, &handlers, &targets, &leaders).map_err(|(pc, fault)| {
        let site = BytecodeSite {
            bytecode_offset: offsets.byte_offset(pc),
            line: lookup_source_line(line_table, pc),
        };
        FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::UnstructuredLocking { fault },
            FindingLocation::from_method_site(method_id, Some(site)),
        )))
    })
}

struct MethodLifter<'a> {
    ctx: &'a mut Context,
    cf: &'a ClassFile<'a>,
    cp: &'a ConstantPool<'a>,
    class_name: &'a str,
    metadata: &'a ProgramMetadata,
    method_id: &'a MethodId,
    offsets: CodeOffsets,
    line_table: Vec<(usize, u32)>,
    op_locations: &'a mut FxHashMap<Ptr<Operation>, BytecodeSite>,
    op_methods: &'a mut FxHashMap<Ptr<Operation>, MethodId>,
    op_frames: &'a mut OpFrames,
    /// The overpass frame of the current instruction, applied once its sites are recorded.
    overpass: Option<OverpassFrame>,
    lambda_sites: &'a LambdaSiteMap,
    handle_sites: &'a handles::Sites,
    upcalls: bool,
    func_region: Ptr<Region>,
    instructions: &'a [Instruction],
    handlers: Vec<ResolvedHandler>,
    leaders_set: BTreeSet<usize>,
    bb_by_pc: FxHashMap<usize, Ptr<BasicBlock>>,
    entry_stacks: FxHashMap<usize, Vec<Value>>,
    dispatch_cache: FxHashMap<Vec<(Option<String>, usize)>, Ptr<BasicBlock>>,
    worklist: VecDeque<usize>,
    sig: &'a MethodSignature,
    /// Placeholders for uninitialized strings, each with the pc of the `new String` it stands
    /// for. JVMS stack maps type such a value `Uninitialized(pc)`; copies that cross an edge
    /// become block arguments with the same pc.
    uninit_strings: FxHashMap<Value, usize>,
    /// For each block argument, the values the edges lifted so far pass to it, in lifting order.
    /// A later edge can still add one, so only an answer that is safe on part of them may use it.
    merge_incoming: FxHashMap<Value, Vec<Value>>,
    /// The instructions that may use their member only on an object of this class, by
    /// instruction index (`Access::OwnReceiver`).
    receiver_needs: FxHashMap<usize, ReceiverNeed>,
    /// The receiver each of those instructions was lifted with.
    receivers: Vec<(usize, Value)>,
    /// Objects a `new` created whose constructor has not run yet, each with the pc of its `new`
    /// and its class. As for strings, copies that cross an edge become block arguments with the
    /// same origin. JVMS 4.10.1.9 lets such a value reach only its constructor call, the
    /// operand stack and edges; `check_uninit_uses` holds every lifted op to that.
    uninit_objects: FxHashMap<Value, (usize, String)>,
    /// Whether local 0 holds `this` for the whole method: an instance method that never stores
    /// to local 0.
    this_is_local_zero: bool,
    /// The `new` pc and receiver of the constructor call the current instruction made, applied
    /// once that instruction's ops have been checked.
    pending_init: Option<(usize, Value)>,
    /// For each block, the uninitialized origin of each entry stack slot as the first edge set
    /// it. Later edges compare against this, because lifting the block may already have run the
    /// constructor and cleared its arguments' state.
    entry_origins: FxHashMap<usize, Vec<UninitOrigin>>,
    /// Findings that leave the body liftable, so that a check also reports what follows them.
    findings: &'a mut Vec<Finding>,
    /// Whether the method's `NullPointerException`s take messages: it is program code.
    describes: bool,
    /// Each instruction that dereferences a reference, with what it does and the reference.
    dereferences: Vec<(usize, NullAction, Value)>,
    /// The instruction that first pushed each value, which describes it.
    defined_at: FxHashMap<Value, usize>,
}

enum StepOutcome {
    Continue,
    MayThrow,
    Terminated,
}

pub const STRING_CLASS: &str = "java/lang/String";

/// The most pieces of a concatenation that go to the runtime in one call. More go through a
/// builder.
pub const MAX_CONCAT_PIECES: usize = 32;

/// The operands of a branch that only forward values to its successors' arguments.
/// Where an uninitialized value came from: the pc of its `new`, as an object and as a string.
#[derive(Clone)]
struct UninitOrigin {
    origin: (Option<usize>, Option<usize>),
    class: Option<String>,
}

fn forwarded_operand_range(ctx: &Context, op: Ptr<Operation>) -> Option<std::ops::Range<usize>> {
    let n = op.deref(ctx).get_num_operands();
    let regular = if Operation::is_op::<JavaBrOp>(op, ctx) {
        0
    } else if Operation::is_op::<JavaCondBrOp>(op, ctx) || Operation::is_op::<JavaSwitchOp>(op, ctx)
    {
        1
    } else {
        return None;
    };
    Some(regular..n)
}

/// The static factories in `String` that `new String(args)` calls, one per constructor.
pub const STRING_FACTORY: &str = "__jrtNew";

/// The descriptor of the `String` factory that stands in for the constructor
/// `init_descriptor`: the same parameters, returning the new string.
pub fn string_factory_descriptor(init_descriptor: &str) -> String {
    let params = init_descriptor
        .strip_suffix('V')
        .expect("a constructor returns void");
    format!("{params}L{STRING_CLASS};")
}

struct ResolvedCallSite<'a> {
    owner: Cow<'a, str>,
    name: Cow<'a, str>,
    descriptor: Cow<'a, str>,
    args: Vec<Value>,
    ret_ty: Option<TypeHandle>,
}

impl<'a> MethodLifter<'a> {
    fn site_for_pc(&self, pc: usize) -> BytecodeSite {
        BytecodeSite {
            bytecode_offset: self.offsets.byte_offset(pc),
            line: lookup_source_line(&self.line_table, pc),
        }
    }

    fn location_for_pc(&self, pc: usize) -> FindingLocation {
        FindingLocation::from_method_site(self.method_id, Some(self.site_for_pc(pc)))
    }

    fn record_new_ops(
        &mut self,
        start_bb: Ptr<BasicBlock>,
        prev_tail_op: Option<Ptr<Operation>>,
        prev_last_bb: Option<Ptr<BasicBlock>>,
        site: BytecodeSite,
    ) {
        let mut cur_op = match prev_tail_op {
            Some(op) => op.deref(self.ctx).get_next(),
            None => start_bb.deref(self.ctx).get_head(),
        };
        while let Some(op) = cur_op {
            self.op_locations.insert(op, site);
            cur_op = op.deref(self.ctx).get_next();
        }

        let mut cur_bb = match prev_last_bb {
            Some(bb) => bb.deref(self.ctx).get_next(),
            None => self.func_region.deref(self.ctx).get_head(),
        };
        while let Some(new_bb) = cur_bb {
            for op in new_bb.deref(self.ctx).iter(self.ctx) {
                self.op_locations.insert(op, site);
            }
            cur_bb = new_bb.deref(self.ctx).get_next();
        }
    }

    /// Puts the overpass's frame, which has no line, on top of the calling instruction's, as
    /// the optimizer records a call it inlines.
    fn record_overpass(&mut self, overpass: OverpassFrame, site: BytecodeSite) {
        let method = self.op_frames.chains.method_index(self.method_id);
        let caller = self.op_frames.chains.intern(Frame {
            method,
            line: site.line,
            caller: None,
            message: None,
        });
        let no_line = BytecodeSite {
            bytecode_offset: 0,
            line: None,
        };
        for op in overpass.ops {
            self.op_locations.insert(op, no_line);
            self.op_methods.insert(op, overpass.method.clone());
            self.op_frames.callers.insert(op, caller);
        }
    }

    /// Refuses an op the last instruction lifted that uses an uninitialized object or string
    /// other than as its constructor's receiver or as a value an edge forwards. Later stages
    /// rely on this: the null-check pass assumes no object is seen before its constructor runs.
    /// Gives `copy` the uninitialized state of `v`, if any.
    fn uninit_origin(&self, v: Value) -> UninitOrigin {
        let object = self.uninit_objects.get(&v);
        UninitOrigin {
            origin: (
                object.map(|&(pc, _)| pc),
                self.uninit_strings.get(&v).copied(),
            ),
            class: object.map(|(_, c)| c.clone()),
        }
    }

    fn copy_uninit_state(&mut self, v: Value, copy: Value) {
        if let Some(&origin) = self.uninit_strings.get(&v) {
            self.uninit_strings.insert(copy, origin);
        }
        if let Some(origin) = self.uninit_objects.get(&v).cloned() {
            self.uninit_objects.insert(copy, origin);
        }
    }

    fn check_uninit_uses(
        &mut self,
        start_bb: Ptr<BasicBlock>,
        prev_tail_op: Option<Ptr<Operation>>,
        prev_last_bb: Option<Ptr<BasicBlock>>,
        pc: usize,
    ) -> Result<(), FrontendError> {
        if self.uninit_objects.is_empty() && self.uninit_strings.is_empty() {
            return Ok(());
        }
        let mut ops: Vec<Ptr<Operation>> = Vec::new();
        let mut cur_op = match prev_tail_op {
            Some(op) => op.deref(self.ctx).get_next(),
            None => start_bb.deref(self.ctx).get_head(),
        };
        while let Some(op) = cur_op {
            ops.push(op);
            cur_op = op.deref(self.ctx).get_next();
        }
        let mut cur_bb = match prev_last_bb {
            Some(bb) => bb.deref(self.ctx).get_next(),
            None => self.func_region.deref(self.ctx).get_head(),
        };
        while let Some(new_bb) = cur_bb {
            ops.extend(new_bb.deref(self.ctx).iter(self.ctx));
            cur_bb = new_bb.deref(self.ctx).get_next();
        }
        for op in ops {
            let operands: Vec<Value> = op.deref(self.ctx).operands().collect();
            let allowed_from = if let Some(call) =
                Operation::get_op::<JavaInvokeSpecialOp>(op, self.ctx)
                    .filter(|c| c.name(self.ctx) == "<init>")
            {
                // Only the receiver, and only by a constructor of the class its `new` named
                // (JVMS 4.10.1.9); an argument is a use. A `new String` is constructed by
                // `lift_string_construction`, never by this op.
                let owner = call.owner(self.ctx);
                let own_class = self
                    .uninit_objects
                    .get(&operands[0])
                    .is_none_or(|(_, class)| *class == owner);
                (own_class && !self.uninit_strings.contains_key(&operands[0])).then_some(0..1)
            } else if Operation::is_op::<JavaUpcastOp>(op, self.ctx) {
                // A copy: its result carries the state on to its own uses.
                let result = op.deref(self.ctx).get_result(0);
                self.copy_uninit_state(operands[0], result);
                Some(0..1)
            } else {
                forwarded_operand_range(self.ctx, op)
            };
            for (i, v) in operands.iter().enumerate() {
                if allowed_from.as_ref().is_some_and(|r| r.contains(&i)) {
                    continue;
                }
                let class = match (self.uninit_objects.get(v), self.uninit_strings.get(v)) {
                    (Some((_, class)), _) => class.clone(),
                    (None, Some(_)) => STRING_CLASS.to_owned(),
                    (None, None) => continue,
                };
                return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                    FindingKind::ObjectUsedBeforeConstructor { class },
                    self.location_for_pc(pc),
                ))));
            }
        }
        Ok(())
    }

    fn lift_block(&mut self, start_pc: usize) -> Result<(), FrontendError> {
        let mut bb = self.bb_by_pc[&start_pc];
        let mut stack = self.entry_stacks[&start_pc].clone();
        let mut pc = start_pc;

        while pc < self.instructions.len() {
            if pc != start_pc && self.leaders_set.contains(&pc) {
                let (target_bb, edge_args) = self.prepare_edge(bb, pc, &stack)?;
                let br = JavaBrOp::new(self.ctx, target_bb, edge_args);
                br.get_operation().insert_at_back(bb, self.ctx);
                return Ok(());
            }

            let site = self.site_for_pc(pc);
            let start_bb = bb;
            let prev_tail_op = bb.deref(self.ctx).get_tail();
            let prev_last_bb = self.func_region.deref(self.ctx).get_tail();
            let instr = &self.instructions[pc];
            if self.describes
                && let Some((action, below)) = null_messages::dereference(self.cp, instr)
                && let Some(&reference) = stack.iter().rev().nth(below)
            {
                self.dereferences.push((pc, action, reference));
            }
            if !self.receiver_needs.is_empty()
                && let Some(need) = self.receiver_needs.get(&pc)
                && let Some(&receiver) = stack.iter().rev().nth(need.above)
            {
                self.receivers.push((pc, receiver));
            }
            let outcome = self.lift_instruction(&mut bb, &mut stack, pc, instr)?;
            if self.describes
                && let Some(&top) = stack.last()
            {
                self.defined_at.entry(top).or_insert(pc);
            }
            if matches!(outcome, StepOutcome::MayThrow) {
                self.emit_exception_check_if_guarded(&mut bb, pc)?;
            }
            self.check_uninit_uses(start_bb, prev_tail_op, prev_last_bb, pc)?;
            if let Some((origin, receiver)) = self.pending_init.take() {
                // The constructor initialized the object, so every copy left on the stack is
                // initialized too.
                self.uninit_objects.remove(&receiver);
                for v in &stack {
                    if self
                        .uninit_objects
                        .get(v)
                        .is_some_and(|&(o, _)| o == origin)
                    {
                        self.uninit_objects.remove(v);
                    }
                }
            }
            self.record_new_ops(start_bb, prev_tail_op, prev_last_bb, site);
            if let Some(overpass) = self.overpass.take() {
                self.record_overpass(overpass, site);
            }
            if matches!(outcome, StepOutcome::Terminated) {
                return Ok(());
            }

            pc += 1;
        }

        Err(FrontendError::Verification(format!(
            "basic block at pc {start_pc} fell off end of bytecode without terminator"
        )))
    }

    /// Records the message of each dereference in `op_frames`.
    fn describe_dereferences(
        &mut self,
        code_attrs: &[Attribute],
        is_static: bool,
        parameter_slots: u16,
        params: &[JvmType],
    ) -> Result<(), FrontendError> {
        if self.dereferences.is_empty() {
            return Ok(());
        }
        let mut local_names = Vec::new();
        for attribute in code_attrs {
            let Attribute::LocalVariableTable { variables, .. } = attribute else {
                continue;
            };
            for local in variables {
                let start = u32::from(local.start_pc);
                local_names.push(LocalName {
                    range: start..start + u32::from(local.length),
                    slot: local.index,
                    name_index: local.name_index,
                });
                self.cp.try_get_utf8(local.name_index)?;
            }
        }
        let mut parameters = FxHashMap::default();
        let mut slot = 0;
        for (i, ty) in params.iter().enumerate() {
            // `this` is not numbered.
            if is_static || i > 0 {
                parameters.insert(slot, i + usize::from(is_static));
            }
            slot += ty.slot_width();
        }
        let offsets = &self.offsets;
        let written = null_messages::written_parameters(
            self.instructions,
            parameter_slots,
            |pc, instruction| {
                instruction
                    .branch_offsets()
                    .filter_map(|d| offsets.branch_target(pc, d).ok())
                    .collect()
            },
        );
        // Many edges can pass one value.
        for incoming in self.merge_incoming.values_mut() {
            let mut seen = FxHashSet::default();
            incoming.retain(|value| seen.insert(*value));
        }
        let defined_at = &self.defined_at;
        let sources = Sources {
            ctx: self.ctx,
            cp: self.cp,
            instructions: self.instructions,
            defined_at: &|v| defined_at.get(&v).copied(),
            merge_incoming: &self.merge_incoming,
            byte_offset: &|pc| offsets.byte_offset(pc),
            local_names: &LocalNames::new(&local_names),
            is_static,
            parameters: &parameters,
            written: &written,
            resolved: Default::default(),
        };
        let method = self.op_frames.chains.method_index(self.method_id);
        for (pc, action, reference) in std::mem::take(&mut self.dereferences) {
            let source = sources.source(reference, pc);
            let message = self
                .op_frames
                .chains
                .message_index(NullMessage { action, source });
            self.op_frames
                .null_messages
                .insert((method, offsets.byte_offset(pc)), message);
        }
        Ok(())
    }

    fn lift_instruction(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        instr: &Instruction,
    ) -> Result<StepOutcome, FrontendError> {
        if matches!(instr, Instruction::Nop) {
            return Ok(StepOutcome::Continue);
        }
        if let Some(res) = self.try_lift_const_or_local(*bb, stack, pc, instr) {
            return res;
        }
        if let Some(res) = self.try_lift_stack_op(stack, instr) {
            return res;
        }
        if let Some(res) = self.try_lift_arith_or_conv(*bb, stack, instr) {
            return res;
        }
        if let Some(res) = self.try_lift_object_field_or_array(bb, stack, pc, instr) {
            return res;
        }
        if let Some(res) = self.try_lift_invoke(bb, stack, pc, instr) {
            return res;
        }
        if let Some(res) = self.try_lift_control_flow(*bb, stack, pc, instr) {
            return res;
        }
        Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::unsupported_instruction(instr),
            self.location_for_pc(pc),
        ))))
    }

    fn try_lift_const_or_local(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        match instr {
            // Constants
            Instruction::Aconst_null => {
                let op = JavaConstNullOp::new(self.ctx);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
            }
            Instruction::Iconst_m1 => self.push_i32(bb, stack, -1),
            Instruction::Iconst_0 => self.push_i32(bb, stack, 0),
            Instruction::Iconst_1 => self.push_i32(bb, stack, 1),
            Instruction::Iconst_2 => self.push_i32(bb, stack, 2),
            Instruction::Iconst_3 => self.push_i32(bb, stack, 3),
            Instruction::Iconst_4 => self.push_i32(bb, stack, 4),
            Instruction::Iconst_5 => self.push_i32(bb, stack, 5),
            Instruction::Bipush(v) => self.push_i32(bb, stack, i32::from(*v)),
            Instruction::Sipush(v) => self.push_i32(bb, stack, i32::from(*v)),
            Instruction::Lconst_0 => self.push_i64(bb, stack, 0),
            Instruction::Lconst_1 => self.push_i64(bb, stack, 1),
            Instruction::Fconst_0 => self.push_f32(bb, stack, 0.0),
            Instruction::Fconst_1 => self.push_f32(bb, stack, 1.0),
            Instruction::Fconst_2 => self.push_f32(bb, stack, 2.0),
            Instruction::Dconst_0 => self.push_f64(bb, stack, 0.0),
            Instruction::Dconst_1 => self.push_f64(bb, stack, 1.0),
            Instruction::Ldc(idx) => {
                return Some(
                    self.lift_ldc(bb, stack, pc, u16::from(*idx))
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Ldc_w(idx) | Instruction::Ldc2_w(idx) => {
                return Some(
                    self.lift_ldc(bb, stack, pc, *idx)
                        .map(|()| StepOutcome::Continue),
                );
            }

            // Local variable loads
            Instruction::Iload_0 => self.load_local(bb, stack, 0, self.i32_ty()),
            Instruction::Iload_1 => self.load_local(bb, stack, 1, self.i32_ty()),
            Instruction::Iload_2 => self.load_local(bb, stack, 2, self.i32_ty()),
            Instruction::Iload_3 => self.load_local(bb, stack, 3, self.i32_ty()),
            Instruction::Iload(s) => self.load_local(bb, stack, u16::from(*s), self.i32_ty()),
            Instruction::Iload_w(s) => self.load_local(bb, stack, *s, self.i32_ty()),

            Instruction::Lload_0 => self.load_local(bb, stack, 0, self.i64_ty()),
            Instruction::Lload_1 => self.load_local(bb, stack, 1, self.i64_ty()),
            Instruction::Lload_2 => self.load_local(bb, stack, 2, self.i64_ty()),
            Instruction::Lload_3 => self.load_local(bb, stack, 3, self.i64_ty()),
            Instruction::Lload(s) => self.load_local(bb, stack, u16::from(*s), self.i64_ty()),
            Instruction::Lload_w(s) => self.load_local(bb, stack, *s, self.i64_ty()),

            Instruction::Fload_0 => self.load_local(bb, stack, 0, self.f32_ty()),
            Instruction::Fload_1 => self.load_local(bb, stack, 1, self.f32_ty()),
            Instruction::Fload_2 => self.load_local(bb, stack, 2, self.f32_ty()),
            Instruction::Fload_3 => self.load_local(bb, stack, 3, self.f32_ty()),
            Instruction::Fload(s) => self.load_local(bb, stack, u16::from(*s), self.f32_ty()),
            Instruction::Fload_w(s) => self.load_local(bb, stack, *s, self.f32_ty()),

            Instruction::Dload_0 => self.load_local(bb, stack, 0, self.f64_ty()),
            Instruction::Dload_1 => self.load_local(bb, stack, 1, self.f64_ty()),
            Instruction::Dload_2 => self.load_local(bb, stack, 2, self.f64_ty()),
            Instruction::Dload_3 => self.load_local(bb, stack, 3, self.f64_ty()),
            Instruction::Dload(s) => self.load_local(bb, stack, u16::from(*s), self.f64_ty()),
            Instruction::Dload_w(s) => self.load_local(bb, stack, *s, self.f64_ty()),

            Instruction::Aload_0 => self.load_local(bb, stack, 0, self.obj_ref_ty()),
            Instruction::Aload_1 => self.load_local(bb, stack, 1, self.obj_ref_ty()),
            Instruction::Aload_2 => self.load_local(bb, stack, 2, self.obj_ref_ty()),
            Instruction::Aload_3 => self.load_local(bb, stack, 3, self.obj_ref_ty()),
            Instruction::Aload(s) => self.load_local(bb, stack, u16::from(*s), self.obj_ref_ty()),
            Instruction::Aload_w(s) => self.load_local(bb, stack, *s, self.obj_ref_ty()),

            // Local variable stores
            Instruction::Istore_0
            | Instruction::Lstore_0
            | Instruction::Fstore_0
            | Instruction::Dstore_0
            | Instruction::Astore_0 => {
                return Some(
                    self.store_local(bb, stack, pc, 0)
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Istore_1
            | Instruction::Lstore_1
            | Instruction::Fstore_1
            | Instruction::Dstore_1
            | Instruction::Astore_1 => {
                return Some(
                    self.store_local(bb, stack, pc, 1)
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Istore_2
            | Instruction::Lstore_2
            | Instruction::Fstore_2
            | Instruction::Dstore_2
            | Instruction::Astore_2 => {
                return Some(
                    self.store_local(bb, stack, pc, 2)
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Istore_3
            | Instruction::Lstore_3
            | Instruction::Fstore_3
            | Instruction::Dstore_3
            | Instruction::Astore_3 => {
                return Some(
                    self.store_local(bb, stack, pc, 3)
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Istore(s)
            | Instruction::Lstore(s)
            | Instruction::Fstore(s)
            | Instruction::Dstore(s)
            | Instruction::Astore(s) => {
                return Some(
                    self.store_local(bb, stack, pc, u16::from(*s))
                        .map(|()| StepOutcome::Continue),
                );
            }
            Instruction::Istore_w(s)
            | Instruction::Lstore_w(s)
            | Instruction::Fstore_w(s)
            | Instruction::Dstore_w(s)
            | Instruction::Astore_w(s) => {
                return Some(
                    self.store_local(bb, stack, pc, *s)
                        .map(|()| StepOutcome::Continue),
                );
            }

            Instruction::Iinc(slot, delta) => {
                self.emit_iinc(bb, u16::from(*slot), i32::from(*delta));
            }
            Instruction::Iinc_w(slot, delta) => {
                self.emit_iinc(bb, *slot, i32::from(*delta));
            }
            _ => return None,
        }
        Some(Ok(StepOutcome::Continue))
    }

    fn try_lift_stack_op(
        &self,
        stack: &mut Vec<Value>,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        let res = match instr {
            Instruction::Pop => pop(stack, "pop").map(|_| StepOutcome::Continue),
            Instruction::Pop2 => (|| {
                let top = pop(stack, "pop2")?;
                if !self.is_cat2(top) {
                    pop(stack, "pop2")?;
                }
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Dup => stack
                .last()
                .copied()
                .ok_or_else(|| FrontendError::StackUnderflow("dup".into()))
                .map(|v| {
                    stack.push(v);
                    StepOutcome::Continue
                }),
            Instruction::Dup_x1 => (|| {
                let v1 = pop(stack, "dup_x1")?;
                let v2 = pop(stack, "dup_x1")?;
                stack.extend([v1, v2, v1]);
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Dup_x2 => (|| {
                let v1 = pop(stack, "dup_x2")?;
                let v2 = pop(stack, "dup_x2")?;
                if self.is_cat2(v2) {
                    stack.extend([v1, v2, v1]);
                } else {
                    let v3 = pop(stack, "dup_x2")?;
                    stack.extend([v1, v3, v2, v1]);
                }
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Dup2 => (|| {
                let v1 = pop(stack, "dup2")?;
                if self.is_cat2(v1) {
                    stack.extend([v1, v1]);
                } else {
                    let v2 = pop(stack, "dup2")?;
                    stack.extend([v2, v1, v2, v1]);
                }
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Dup2_x1 => (|| {
                let v1 = pop(stack, "dup2_x1")?;
                if self.is_cat2(v1) {
                    let v2 = pop(stack, "dup2_x1")?;
                    stack.extend([v1, v2, v1]);
                } else {
                    let v2 = pop(stack, "dup2_x1")?;
                    let v3 = pop(stack, "dup2_x1")?;
                    stack.extend([v2, v1, v3, v2, v1]);
                }
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Dup2_x2 => (|| {
                let v1 = pop(stack, "dup2_x2")?;
                if self.is_cat2(v1) {
                    let v2 = pop(stack, "dup2_x2")?;
                    if self.is_cat2(v2) {
                        stack.extend([v1, v2, v1]);
                    } else {
                        let v3 = pop(stack, "dup2_x2")?;
                        stack.extend([v1, v3, v2, v1]);
                    }
                } else {
                    let v2 = pop(stack, "dup2_x2")?;
                    let v3 = pop(stack, "dup2_x2")?;
                    if self.is_cat2(v3) {
                        stack.extend([v2, v1, v3, v2, v1]);
                    } else {
                        let v4 = pop(stack, "dup2_x2")?;
                        stack.extend([v2, v1, v4, v3, v2, v1]);
                    }
                }
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Swap => (|| {
                let v1 = pop(stack, "swap")?;
                let v2 = pop(stack, "swap")?;
                stack.extend([v1, v2]);
                Ok(StepOutcome::Continue)
            })(),
            _ => return None,
        };
        Some(res)
    }

    fn try_lift_arith_or_conv(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        let res = match instr {
            Instruction::Iadd | Instruction::Ladd | Instruction::Fadd | Instruction::Dadd => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Add)
                .map(|()| StepOutcome::Continue),
            Instruction::Isub | Instruction::Lsub | Instruction::Fsub | Instruction::Dsub => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Sub)
                .map(|()| StepOutcome::Continue),
            Instruction::Imul | Instruction::Lmul | Instruction::Fmul | Instruction::Dmul => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Mul)
                .map(|()| StepOutcome::Continue),
            Instruction::Idiv | Instruction::Ldiv => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Div)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Fdiv | Instruction::Ddiv => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Div)
                .map(|()| StepOutcome::Continue),
            Instruction::Irem | Instruction::Lrem => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Rem)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Frem | Instruction::Drem => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Rem)
                .map(|()| StepOutcome::Continue),
            Instruction::Iand | Instruction::Land => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::And)
                .map(|()| StepOutcome::Continue),
            Instruction::Ior | Instruction::Lor => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Or)
                .map(|()| StepOutcome::Continue),
            Instruction::Ixor | Instruction::Lxor => self
                .emit_same_type_binop(bb, stack, JavaBinOpKind::Xor)
                .map(|()| StepOutcome::Continue),
            Instruction::Ishl | Instruction::Lshl => self
                .emit_shift_binop(bb, stack, JavaBinOpKind::Shl)
                .map(|()| StepOutcome::Continue),
            Instruction::Ishr | Instruction::Lshr => self
                .emit_shift_binop(bb, stack, JavaBinOpKind::Shr)
                .map(|()| StepOutcome::Continue),
            Instruction::Iushr | Instruction::Lushr => self
                .emit_shift_binop(bb, stack, JavaBinOpKind::Ushr)
                .map(|()| StepOutcome::Continue),
            Instruction::Lcmp => self
                .emit_i32_binop(bb, stack, JavaBinOpKind::Lcmp)
                .map(|()| StepOutcome::Continue),
            Instruction::Fcmpl => self
                .emit_i32_binop(bb, stack, JavaBinOpKind::Fcmpl)
                .map(|()| StepOutcome::Continue),
            Instruction::Fcmpg => self
                .emit_i32_binop(bb, stack, JavaBinOpKind::Fcmpg)
                .map(|()| StepOutcome::Continue),
            Instruction::Dcmpl => self
                .emit_i32_binop(bb, stack, JavaBinOpKind::Dcmpl)
                .map(|()| StepOutcome::Continue),
            Instruction::Dcmpg => self
                .emit_i32_binop(bb, stack, JavaBinOpKind::Dcmpg)
                .map(|()| StepOutcome::Continue),

            Instruction::Ineg | Instruction::Lneg | Instruction::Fneg | Instruction::Dneg => {
                pop(stack, "neg").map(|val| {
                    let ty = val.get_type(self.ctx);
                    let op = JavaUnaryOp::new(self.ctx, JavaUnaryOpKind::Neg, val, ty);
                    op.get_operation().insert_at_back(bb, self.ctx);
                    stack.push(op.get_result(self.ctx));
                    StepOutcome::Continue
                })
            }
            Instruction::I2l => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2l, self.i64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::I2f => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2f, self.f32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::I2d => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2d, self.f64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::L2i => self
                .emit_unary(bb, stack, JavaUnaryOpKind::L2i, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::L2f => self
                .emit_unary(bb, stack, JavaUnaryOpKind::L2f, self.f32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::L2d => self
                .emit_unary(bb, stack, JavaUnaryOpKind::L2d, self.f64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::F2i => self
                .emit_unary(bb, stack, JavaUnaryOpKind::F2i, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::F2l => self
                .emit_unary(bb, stack, JavaUnaryOpKind::F2l, self.i64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::F2d => self
                .emit_unary(bb, stack, JavaUnaryOpKind::F2d, self.f64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::D2i => self
                .emit_unary(bb, stack, JavaUnaryOpKind::D2i, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::D2l => self
                .emit_unary(bb, stack, JavaUnaryOpKind::D2l, self.i64_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::D2f => self
                .emit_unary(bb, stack, JavaUnaryOpKind::D2f, self.f32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::I2b => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2b, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::I2c => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2c, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            Instruction::I2s => self
                .emit_unary(bb, stack, JavaUnaryOpKind::I2s, self.i32_ty())
                .map(|()| StepOutcome::Continue),
            _ => return None,
        };
        Some(res)
    }

    #[allow(
        clippy::type_complexity,
        reason = "Owner, name and descriptor, which every caller takes apart at once."
    )]
    fn resolve_field_ref(
        &self,
        idx: u16,
    ) -> Result<(Cow<'a, str>, Cow<'a, str>, Cow<'a, str>), FrontendError> {
        let (class_idx, nat_idx) = self.cp.try_get_field_ref(idx)?;
        let owner = self.cp.try_get_class(*class_idx)?.to_str_lossy();
        let (name_idx, desc_idx) = self.cp.try_get_name_and_type(*nat_idx)?;
        let name = self.cp.try_get_utf8(*name_idx)?.to_str_lossy();
        let descriptor = self.cp.try_get_utf8(*desc_idx)?.to_str_lossy();
        Ok((owner, name, descriptor))
    }

    fn try_lift_object_field_or_array(
        &mut self,
        bb_mut: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        let bb = *bb_mut;
        let res = match instr {
            // Object allocation & instance fields
            Instruction::New(idx) => (|| {
                let cls = &*self.cp.try_get_class(*idx)?.to_str_lossy();
                if self.metadata.get(cls).is_some_and(|c| c.is_abstract) {
                    return self.lift_new_of_abstract(bb_mut, cls, pc);
                }
                self.emit_init_guard(bb_mut, cls, pc)?;
                let bb = *bb_mut;
                if cls == STRING_CLASS {
                    // The factory call at the constructor allocates the string, so the
                    // uninitialized reference is a null that nothing reads.
                    let op = JavaConstNullOp::new(self.ctx);
                    op.get_operation().insert_at_back(bb, self.ctx);
                    let placeholder = op.get_result(self.ctx);
                    self.uninit_strings.insert(placeholder, pc);
                    stack.push(placeholder);
                    Ok(StepOutcome::Continue)
                } else {
                    let op = JavaNewOp::new(self.ctx, cls);
                    op.get_operation().insert_at_back(bb, self.ctx);
                    let obj = op.get_result(self.ctx);
                    self.uninit_objects.insert(obj, (pc, cls.to_owned()));
                    stack.push(obj);
                    // Allocation throws `OutOfMemoryError` when the heap is exhausted.
                    Ok(StepOutcome::MayThrow)
                }
            })(),
            Instruction::Getfield(idx) => (|| {
                let (owner, name, descriptor) = self.resolve_field_ref(*idx)?;
                if let Some(thrown) =
                    self.lift_mismatched_field(bb_mut, false, &owner, &name, &descriptor, pc)?
                {
                    return Ok(thrown);
                }
                let jvm_ty = parse_field_descriptor(&descriptor)?;
                let result_ty = jvm_type_to_pliron(self.ctx, &jvm_ty);
                let obj = pop(stack, "getfield")?;
                let op = JavaGetFieldOp::new(self.ctx, obj, owner, name, descriptor, result_ty);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Putfield(idx) => (|| {
                let (owner, name, descriptor) = self.resolve_field_ref(*idx)?;
                if let Some(thrown) =
                    self.lift_mismatched_field(bb_mut, false, &owner, &name, &descriptor, pc)?
                {
                    return Ok(thrown);
                }
                let val = pop(stack, "putfield")?;
                let obj = pop(stack, "putfield")?;
                let op = JavaPutFieldOp::new(self.ctx, obj, val, owner, name, descriptor);
                op.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::MayThrow)
            })(),

            // Static fields
            Instruction::Getstatic(idx) => (|| {
                let (owner, name, descriptor) = self.resolve_field_ref(*idx)?;
                if name == "TYPE"
                    && descriptor == "Ljava/lang/Class;"
                    && let Some(prim) = primitive_type_of_wrapper(&owner)
                {
                    let op = JavaConstPrimitiveClassOp::new(self.ctx, prim);
                    op.get_operation().insert_at_back(bb, self.ctx);
                    stack.push(op.get_result(self.ctx));
                    return Ok(StepOutcome::Continue);
                }
                if let Some(thrown) =
                    self.lift_mismatched_field(bb_mut, true, &owner, &name, &descriptor, pc)?
                {
                    return Ok(thrown);
                }
                self.emit_static_field_guard(bb_mut, &owner, &name, &descriptor, pc)?;
                let bb = *bb_mut;
                let jvm_ty = parse_field_descriptor(&descriptor)?;
                let result_ty = jvm_type_to_pliron(self.ctx, &jvm_ty);
                let op = JavaGetStaticOp::new(self.ctx, owner, name, descriptor, result_ty);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Putstatic(idx) => (|| {
                let (owner, name, descriptor) = self.resolve_field_ref(*idx)?;
                if let Some(thrown) =
                    self.lift_mismatched_field(bb_mut, true, &owner, &name, &descriptor, pc)?
                {
                    return Ok(thrown);
                }
                let value = pop(stack, "putstatic")?;
                self.emit_static_field_guard(bb_mut, &owner, &name, &descriptor, pc)?;
                let bb = *bb_mut;
                let value = self.narrowed_to(bb, value, &parse_field_descriptor(&descriptor)?);
                let op = JavaPutStaticOp::new(self.ctx, owner, name, descriptor, value);
                op.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Continue)
            })(),

            // Type checks
            Instruction::Instanceof(idx) => (|| {
                let target = &*self.cp.try_get_class(*idx)?.to_str_lossy();
                let obj = pop(stack, "instanceof")?;
                self.report_absent_type(target, pc);
                let op = JavaInstanceOfOp::new(self.ctx, obj, target);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::Continue)
            })(),
            Instruction::Checkcast(idx) => (|| {
                let target = &*self.cp.try_get_class(*idx)?.to_str_lossy();
                let obj = pop(stack, "checkcast")?;
                self.report_absent_type(target, pc);
                let op = JavaCheckCastOp::new(self.ctx, obj, target);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),

            // Arrays
            Instruction::Newarray(atype) => (|| {
                let len = pop(stack, "newarray")?;
                let (kind, desc) = match atype {
                    ArrayType::Boolean => (ElemKind::Boolean, "[Z"),
                    ArrayType::Byte => (ElemKind::Byte, "[B"),
                    ArrayType::Char => (ElemKind::Char, "[C"),
                    ArrayType::Short => (ElemKind::Short, "[S"),
                    ArrayType::Int => (ElemKind::Int, "[I"),
                    ArrayType::Long => (ElemKind::Long, "[J"),
                    ArrayType::Float => (ElemKind::Float, "[F"),
                    ArrayType::Double => (ElemKind::Double, "[D"),
                };
                let op = JavaNewArrayOp::new(self.ctx, kind, len, desc.to_owned());
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Anewarray(idx) => (|| {
                let len = pop(stack, "anewarray")?;
                let elem_class = &*self.cp.try_get_class(*idx)?.to_str_lossy();
                let desc = if elem_class.starts_with('[') {
                    format!("[{elem_class}")
                } else {
                    format!("[L{elem_class};")
                };
                let op = JavaNewArrayOp::new(self.ctx, ElemKind::Ref, len, desc);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Multianewarray(idx, dims) => (|| {
                let array_desc = &*self.cp.try_get_class(*idx)?.to_str_lossy();
                let dims = usize::from(*dims);
                let depth = array_desc.bytes().take_while(|&b| b == b'[').count();
                if dims == 0 || dims > depth {
                    return Err(FrontendError::Verification(format!(
                        "multianewarray of {dims} dimensions on {array_desc}"
                    )));
                }
                if stack.len() < dims {
                    return Err(FrontendError::StackUnderflow(format!(
                        "multianewarray {array_desc}"
                    )));
                }
                let counts = stack.split_off(stack.len() - dims);
                let op = JavaMultiNewArrayOp::new(self.ctx, counts, array_desc.to_owned());
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Monitorenter => (|| {
                let obj = pop(stack, "monitorenter")?;
                let op = JavaMonitorEnterOp::new(self.ctx, obj);
                op.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Monitorexit => (|| {
                let obj = pop(stack, "monitorexit")?;
                let op = JavaMonitorExitOp::new(self.ctx, obj);
                op.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Arraylength => (|| {
                let arr = pop(stack, "arraylength")?;
                let op = JavaArrayLengthOp::new(self.ctx, arr);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Iaload => self
                .emit_array_get(bb, stack, ElemKind::Int, self.i32_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Laload => self
                .emit_array_get(bb, stack, ElemKind::Long, self.i64_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Faload => self
                .emit_array_get(bb, stack, ElemKind::Float, self.f32_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Daload => self
                .emit_array_get(bb, stack, ElemKind::Double, self.f64_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Aaload => self
                .emit_array_get(bb, stack, ElemKind::Ref, self.obj_ref_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Baload => self
                .emit_array_get(bb, stack, ElemKind::Byte, self.i32_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Caload => self
                .emit_array_get(bb, stack, ElemKind::Char, self.i32_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Saload => self
                .emit_array_get(bb, stack, ElemKind::Short, self.i32_ty())
                .map(|()| StepOutcome::MayThrow),
            Instruction::Iastore => self
                .emit_array_set(bb, stack, ElemKind::Int)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Lastore => self
                .emit_array_set(bb, stack, ElemKind::Long)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Fastore => self
                .emit_array_set(bb, stack, ElemKind::Float)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Dastore => self
                .emit_array_set(bb, stack, ElemKind::Double)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Aastore => self
                .emit_array_set(bb, stack, ElemKind::Ref)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Bastore => {
                let kind = self.bastore_kind(stack);
                self.emit_array_set(bb, stack, kind)
                    .map(|()| StepOutcome::MayThrow)
            }
            Instruction::Castore => self
                .emit_array_set(bb, stack, ElemKind::Char)
                .map(|()| StepOutcome::MayThrow),
            Instruction::Sastore => self
                .emit_array_set(bb, stack, ElemKind::Short)
                .map(|()| StepOutcome::MayThrow),
            _ => return None,
        };
        Some(res)
    }

    /// The class and name-and-type of a method constant that may be either kind, and whether
    /// it is an `InterfaceMethodref`.
    fn either_method_ref(&self, index: u16) -> Result<(u16, u16, bool), FrontendError> {
        if let Ok((class, name_and_type)) = self.cp.try_get_method_ref(index) {
            return Ok((*class, *name_and_type, false));
        }
        let (class, name_and_type) = self.cp.try_get_interface_method_ref(index)?;
        Ok((*class, *name_and_type, true))
    }

    fn resolve_call_site(
        &mut self,
        class_idx: u16,
        nat_idx: u16,
        has_receiver: bool,
        op_name: &str,
        stack: &mut Vec<Value>,
    ) -> Result<ResolvedCallSite<'a>, FrontendError> {
        let owner = self.cp.try_get_class(class_idx)?.to_str_lossy();
        let (name_idx, desc_idx) = self.cp.try_get_name_and_type(nat_idx)?;
        let name = self.cp.try_get_utf8(*name_idx)?.to_str_lossy();
        let descriptor = self.cp.try_get_utf8(*desc_idx)?.to_str_lossy();
        let callee_sig = parse_method_descriptor(&descriptor)?;

        let total_args = callee_sig.params.len() + usize::from(has_receiver);
        if stack.len() < total_args {
            return Err(FrontendError::StackUnderflow(format!(
                "{op_name} {owner}.{name}{descriptor}"
            )));
        }
        let args = stack.split_off(stack.len() - total_args);
        let ret_ty = callee_sig
            .return_type
            .as_ref()
            .map(|t| jvm_type_to_pliron(self.ctx, t));
        Ok(ResolvedCallSite {
            owner,
            name,
            descriptor,
            args,
            ret_ty,
        })
    }

    /// What `pattern` may build when it is a constant `MessageFormat` pattern
    /// (`message_format::needs`), or None for any other value.
    fn pattern_needs(&self, pattern: Value) -> Option<message_format::Needs> {
        self.constant_text(pattern)
            .map(|text| message_format::needs(&text))
    }

    /// Renames a format call whose constant format has no date conversion to its twin
    /// (`format_calls`), unless a class overrides a method the twin would go past.
    fn keep_dates_out(&self, site: &mut ResolvedCallSite<'_>, receiver: bool) {
        if let Some(twin) = format_calls::twin(&site.owner, &site.name, &site.descriptor, receiver)
            && self
                .constant_text(site.args[twin.format])
                .is_some_and(|format| !format_calls::may_format_dates(&format))
            && self.metadata.get(&site.owner).is_some_and(|class| {
                class
                    .methods
                    .iter()
                    .any(|m| m.name == twin.name && m.descriptor == site.descriptor)
            })
            && !twin.skips.iter().any(|&(name, parameters)| {
                let returns = &site.descriptor[site.descriptor.find(')').map_or(0, |at| at + 1)..];
                self.overridden_below(&site.owner, name, &format!("{parameters}{returns}"))
            })
        {
            site.name = Cow::Borrowed(twin.name);
        }
    }

    /// Renames a call that compiles a constant regular expression to the variant that searches
    /// for its text, or else to the one that keeps the compiled pattern. What the call does stays
    /// the same. A search takes the text in place of the expression.
    fn choose_regex_variant(&mut self, bb: Ptr<BasicBlock>, site: &mut ResolvedCallSite<'_>) {
        let Some(call) = regex_calls::regex_call(&site.owner, &site.name, &site.descriptor) else {
            return;
        };
        let Some(expression) = self.constant_text(site.args[call.expression]) else {
            return;
        };
        let text = regex_calls::literal_text(&expression).filter(|_| {
            call.replacement.is_none_or(|operand| {
                self.constant_text(site.args[operand])
                    .is_some_and(|with| regex_calls::is_literal_replacement(&with))
            })
        });
        let variant = if text.is_some() {
            call.plain
        } else {
            call.kept
        };
        let declared = self.metadata.get(&site.owner).is_some_and(|class| {
            class
                .methods
                .iter()
                .any(|m| m.name == variant && m.descriptor == site.descriptor)
        });
        if !declared {
            return;
        }
        site.name = Cow::Borrowed(variant);
        if let Some(text) = text.filter(|text| *text != expression) {
            let constant = JavaConstStringOp::new(self.ctx, text);
            constant.get_operation().insert_at_back(bb, self.ctx);
            site.args[call.expression] = constant.get_result(self.ctx);
        }
    }

    /// The text of `value` when a `java.const_string` op defines it.
    fn constant_text(&self, value: Value) -> Option<Vec<u16>> {
        let DefiningEntity::Op(def) = value.defining_entity() else {
            return None;
        };
        Operation::get_op::<JavaConstStringOp>(def, self.ctx).map(|text| text.units(self.ctx))
    }

    /// The text of `value` when a `java.const_string` op defines it, or when it is a block
    /// argument and every value the edges lifted so far pass to it has that same text, as for the
    /// key of `setProperty(KEY, c ? a : b)`, which javac pushes before it branches. An edge lifted
    /// later can pass another value, so a caller may use the answer only where a wrong one costs
    /// size and never behaviour.
    fn merged_constant_text(&self, value: Value) -> Option<Vec<u16>> {
        let mut seen = FxHashSet::default();
        let mut pending = vec![value];
        let mut text: Option<Vec<u16>> = None;
        while let Some(value) = pending.pop() {
            if !seen.insert(value) {
                continue;
            }
            if let Some(incoming) = self.merge_incoming.get(&value) {
                pending.extend(incoming.iter().copied());
                continue;
            }
            // An edge passes a `String` as an upcast copy (`normalize_edge_refs`).
            if let DefiningEntity::Op(def) = value.defining_entity()
                && Operation::is_op::<JavaUpcastOp>(def, self.ctx)
            {
                pending.push(def.deref(self.ctx).get_operand(0));
                continue;
            }
            let units = self.constant_text(value)?;
            if text.as_ref().is_some_and(|text| *text != units) {
                return None;
            }
            text = Some(units);
        }
        text
    }

    /// Whether `System.setProperty(key, value)` may set a logging format that needs the time
    /// zone (`logging_format::may_need_zone`): yes when the key is the format property as a
    /// constant on every path into the call (`merged_constant_text`) and the value is not a
    /// constant format that does not need it. A key the compiler cannot read counts as no, and
    /// such a format falls back to the default one at run time.
    fn may_set_zoned_log_format(&self, key: Value, value: Value) -> bool {
        self.merged_constant_text(key).is_some_and(|key| {
            key.iter()
                .copied()
                .eq(logging_format::FORMAT_PROPERTY.encode_utf16())
        }) && self
            .constant_text(value)
            .is_none_or(|format| logging_format::may_need_zone(&format))
    }

    /// Whether a class below `base` declares the instance method `name` `descriptor`, which a
    /// virtual call to `base`'s method may then select.
    fn overridden_below(&self, base: &str, name: &str, descriptor: &str) -> bool {
        self.metadata.classes.iter().any(|class| {
            class.name != base
                && class
                    .methods
                    .iter()
                    .any(|m| !m.is_static && m.name == name && m.descriptor == descriptor)
                && {
                    let mut above = class.super_name.as_deref();
                    while let Some(name) = above
                        && name != base
                    {
                        above = self
                            .metadata
                            .get(name)
                            .and_then(|c| c.super_name.as_deref());
                    }
                    above.is_some()
                }
        })
    }

    /// A string's length is part of its allocation, so `new String(args)` cannot allocate
    /// before its constructor runs. The constructor call becomes a call to the static factory
    /// `String.__jrtNew` with the same parameters, and its result replaces every copy of the
    /// uninitialized reference on the operand stack.
    fn lift_string_construction(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut [Value],
        pc: usize,
        site: ResolvedCallSite<'a>,
    ) -> Result<StepOutcome, FrontendError> {
        let Some(&origin) = self.uninit_strings.get(&site.args[0]) else {
            return Err(FrontendError::Verification(format!(
                "String.<init> at pc {pc} on a receiver that no `new String` created"
            )));
        };
        let string_ty = jvm_type_to_pliron(self.ctx, &JvmType::Reference(STRING_CLASS.to_owned()));
        let call = JavaInvokeStaticOp::new(
            self.ctx,
            STRING_CLASS,
            STRING_FACTORY,
            string_factory_descriptor(&site.descriptor),
            site.args[1..].to_vec(),
            Some(string_ty),
        );
        call.get_operation().insert_at_back(bb, self.ctx);
        let string = call.get_operation().deref(self.ctx).get_result(0);
        for slot in stack.iter_mut() {
            if self.uninit_strings.get(slot) == Some(&origin) {
                *slot = string;
            }
        }
        Ok(StepOutcome::MayThrow)
    }

    fn try_lift_invoke(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        let res = match instr {
            Instruction::Invokestatic(idx) => (|| {
                let (class_idx, nat_idx, interface_ref) = self.either_method_ref(*idx)?;
                let mut site =
                    self.resolve_call_site(class_idx, nat_idx, false, "invokestatic", stack)?;
                if let Some(thrown) =
                    self.lift_mismatched_call(bb, Invoke::Static, interface_ref, &site, pc)?
                {
                    return Ok(thrown);
                }
                if site.name == updaters::NEW_UPDATER
                    && let Some(factory) =
                        self.metadata
                            .static_call_target(&site.owner, &site.name, &site.descriptor)
                    && matches!(
                        factory.declarer.name.as_str(),
                        updaters::INTEGER | updaters::LONG | updaters::REFERENCE
                    )
                {
                    return self.lift_new_updater(bb, stack, pc, site);
                }
                if let Some(access) =
                    NativeAccess::for_call(&site.owner, &site.name, &site.descriptor)
                {
                    match access {
                        NativeAccess::Load(kind) => {
                            let ty = site.ret_ty.expect("a native load returns its value");
                            let op = JavaNativeLoadOp::new(self.ctx, kind, site.args[0], ty);
                            op.get_operation().insert_at_back(*bb, self.ctx);
                            stack.push(op.get_result(self.ctx));
                        }
                        NativeAccess::Store(kind) => {
                            let op =
                                JavaNativeStoreOp::new(self.ctx, kind, site.args[0], site.args[1]);
                            op.get_operation().insert_at_back(*bb, self.ctx);
                        }
                    }
                    return Ok(StepOutcome::Continue);
                }
                let is_instruction =
                    JavaUnaryOpKind::for_static_call(&site.owner, &site.name, &site.descriptor)
                        .is_some()
                        || JavaBinOpKind::for_math_call(&site.owner, &site.name, &site.descriptor)
                            .is_some();
                if is_instruction {
                    self.emit_static_method_guard(
                        bb,
                        &site.owner,
                        &site.name,
                        &site.descriptor,
                        pc,
                    )?;
                }
                if let Some(kind) =
                    JavaUnaryOpKind::for_static_call(&site.owner, &site.name, &site.descriptor)
                {
                    let ty = site
                        .ret_ty
                        .expect("an instruction's method returns a value");
                    let op = JavaUnaryOp::new(self.ctx, kind, site.args[0], ty);
                    op.get_operation().insert_at_back(*bb, self.ctx);
                    stack.push(op.get_result(self.ctx));
                    return Ok(StepOutcome::Continue);
                }
                if let Some(kind) =
                    JavaBinOpKind::for_math_call(&site.owner, &site.name, &site.descriptor)
                {
                    let ty = site
                        .ret_ty
                        .expect("a Math instruction returns its operand type");
                    let op = JavaBinOp::new(self.ctx, kind, site.args[0], site.args[1], ty);
                    op.get_operation().insert_at_back(*bb, self.ctx);
                    stack.push(op.get_result(self.ctx));
                    return Ok(StepOutcome::Continue);
                }
                if self.class_name == site.owner
                    && let Some(access) = var_handles::placeholder(&site.owner, &site.name)
                {
                    self.lift_view_access(*bb, stack, access, &site);
                    return Ok(StepOutcome::Continue);
                }
                let factory = match (&*site.owner, &*site.name) {
                    (var_handles::BYTE_VIEWS, var_handles::MAKE) => &self.handle_sites.view_factory,
                    (var_handles::BYTE_VIEWS, var_handles::MAKE_OVER_BUFFER) => {
                        &self.handle_sites.buffer_factory
                    }
                    (var_handles::ARRAY_HANDLES, var_handles::MAKE) => {
                        &self.handle_sites.array_factory
                    }
                    _ => &None,
                };
                if let Some(factory) = factory {
                    site.owner = Cow::Owned(factory.clone());
                    site.name = Cow::Borrowed(var_handles::MAKE);
                }
                if site.owner == handles::METHOD_HANDLES && site.name == "lookup" {
                    return self.lift_lookup(bb, stack, pc);
                }
                if site.owner == services::SERVICE_LOADER
                    && site.name == "load"
                    && services::LOAD_DESCRIPTORS.contains(&&*site.descriptor)
                {
                    let service = match site.args[0].defining_entity() {
                        DefiningEntity::Op(def) => {
                            Operation::get_op::<JavaConstClassOp>(def, self.ctx)
                                .map(|c| c.class_name(self.ctx))
                        }
                        _ => None,
                    };
                    let Some(service) = service else {
                        return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                            FindingKind::DynamicServiceLoad {
                                descriptor: site.descriptor.into_owned(),
                            },
                            self.location_for_pc(pc),
                        ))));
                    };
                    site.owner = Cow::Borrowed(services::SERVICE_TABLE);
                    site.name = Cow::Owned(services::table_method(&service));
                }
                if site.owner == bundles::RESOURCE_BUNDLE
                    && site.name == "getBundle"
                    && bundles::GET_BUNDLE_DESCRIPTORS.contains(&&*site.descriptor)
                    && let DefiningEntity::Op(def) = site.args[0].defining_entity()
                    && let Some(name) = Operation::get_op::<JavaConstStringOp>(def, self.ctx)
                    && let Ok(base) = String::from_utf16(&name.units(self.ctx))
                {
                    let method = bundles::table_method(&base);
                    if self
                        .metadata
                        .resolve_method(bundles::BUNDLE_TABLE, &method, &site.descriptor)
                        .is_some()
                    {
                        site.owner = Cow::Borrowed(bundles::BUNDLE_TABLE);
                        site.name = Cow::Owned(method);
                    }
                }
                if !self.metadata.composes_file_names
                    && COMPOSES_NAMES.contains(&site.owner.as_ref())
                    && site.name == COMPOSED_NAME
                {
                    site.name = Cow::Borrowed(STORED_NAME);
                }
                if site.owner == MESSAGE_FORMAT
                    && site.name == message_format::FORMAT
                    && site.descriptor == message_format::FORMAT_DESCRIPTOR
                    && let Some(needs) = self.pattern_needs(site.args[0])
                {
                    site.name = match needs {
                        Needs::Nothing => Cow::Borrowed(message_format::DATE_FREE_FORMAT),
                        Needs::Dates => Cow::Borrowed(message_format::DATES_FORMAT),
                        Needs::Newer => site.name,
                    };
                }
                if site.owner == logging_format::SYSTEM
                    && self.class_name != logging_format::LOG_ZONE
                    && site.name == logging_format::SET_PROPERTY
                    && site.descriptor == logging_format::SET_PROPERTY_DESCRIPTOR
                    && self.may_set_zoned_log_format(site.args[0], site.args[1])
                {
                    site.owner = Cow::Borrowed(logging_format::LOG_ZONE);
                }
                self.choose_regex_variant(*bb, &mut site);
                self.keep_dates_out(&mut site, false);
                if services::needs_logger_finder(self.metadata, &site.owner, &site.name) {
                    return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                        FindingKind::ListedLoggerFinder,
                        self.location_for_pc(pc),
                    ))));
                }
                self.emit_static_method_guard(bb, &site.owner, &site.name, &site.descriptor, pc)?;
                let call = JavaInvokeStaticOp::new(
                    self.ctx,
                    site.owner,
                    site.name,
                    site.descriptor,
                    site.args,
                    site.ret_ty,
                );
                call.get_operation().insert_at_back(*bb, self.ctx);
                if site.ret_ty.is_some() {
                    stack.push(call.get_operation().deref(self.ctx).get_result(0));
                }
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Invokespecial(idx) => (|| {
                let (class_idx, nat_idx, interface_ref) = self.either_method_ref(*idx)?;
                let mut site =
                    self.resolve_call_site(class_idx, nat_idx, true, "invokespecial", stack)?;
                if let Some(thrown) =
                    self.lift_mismatched_call(bb, Invoke::Special, interface_ref, &site, pc)?
                {
                    return Ok(thrown);
                }
                if site.owner == STRING_CLASS && site.name == "<init>" {
                    return self.lift_string_construction(*bb, stack, pc, site);
                }
                if site.owner == MESSAGE_FORMAT
                    && site.name == "<init>"
                    && let Some(&(_, date_free, dates)) = message_format::CONSTRUCTORS
                        .iter()
                        .find(|(descriptor, ..)| site.descriptor == *descriptor)
                    && let Some(needs @ (Needs::Nothing | Needs::Dates)) =
                        self.pattern_needs(site.args[1])
                {
                    let null = JavaConstNullOp::new(self.ctx);
                    null.get_operation().insert_at_back(*bb, self.ctx);
                    site.args
                        .push(null.get_operation().deref(self.ctx).get_result(0));
                    site.descriptor = Cow::Borrowed(match needs {
                        Needs::Nothing => date_free,
                        _ => dates,
                    });
                }
                if site.name == "<init>"
                    && let Some(&(origin, _)) =
                        site.args.first().and_then(|r| self.uninit_objects.get(r))
                {
                    self.pending_init = Some((origin, site.args[0]));
                }
                let checks_receiver = site
                    .args
                    .first()
                    .is_some_and(|&receiver| !self.receiver_needs_no_check(receiver));
                // The verifier lets any object through here, so the JVM checks it when it runs.
                let interface = (site.name != "<init>" && self.is_interface(&self.method_id.class))
                    .then(|| self.method_id.class.clone());
                // The JVM selects the method when it resolves the instruction, so the error
                // comes before any null check of the receiver.
                let abstract_call = self.metadata.abstract_special(
                    self.class_name,
                    &site.owner,
                    &site.name,
                    &site.descriptor,
                );
                if let Some(interface) = &interface {
                    let receiver = *site.args.first().expect("invokespecial has a receiver");
                    self.emit_receiver_check(
                        bb,
                        receiver,
                        interface,
                        ReceiverRule::InterfaceSpecial,
                        pc,
                    )?;
                }
                if let Some(abstract_call) = abstract_call {
                    self.overpass = abstract_call.overpass.map(|class| OverpassFrame {
                        method: MethodId {
                            class,
                            name: site.name.to_string(),
                            descriptor: site.descriptor.to_string(),
                        },
                        ops: Vec::new(),
                    });
                    return self.lift_new_error(
                        bb,
                        ABSTRACT_METHOD_ERROR,
                        &abstract_call.message,
                        pc,
                    );
                }
                let call = if is_final_object_method(&site.name, &site.descriptor) {
                    // No class overrides it, so `super.getClass()` and its like select what
                    // `this.getClass()` does, and every later stage sees one form. An interface
                    // is not the owner: `wait` and `notify` are found only through `Object`.
                    JavaInvokeVirtualOp::new(
                        self.ctx,
                        "java/lang/Object",
                        site.name,
                        site.descriptor,
                        site.args,
                        site.ret_ty,
                    )
                    .get_operation()
                } else {
                    let owner = self
                        .metadata
                        .super_call_owner(
                            self.class_name,
                            &site.owner,
                            &site.name,
                            &site.descriptor,
                        )
                        .to_owned();
                    let call = JavaInvokeSpecialOp::new(
                        self.ctx,
                        owner,
                        site.name,
                        site.descriptor,
                        site.args,
                        site.ret_ty,
                    );
                    if checks_receiver {
                        call.set_check_receiver_null(self.ctx, true);
                    }
                    if let Some(interface) = interface {
                        call.set_receiver_interface(self.ctx, interface);
                    }
                    call.get_operation()
                };
                call.insert_at_back(*bb, self.ctx);
                if site.ret_ty.is_some() {
                    stack.push(call.deref(self.ctx).get_result(0));
                }
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Invokevirtual(idx) => (|| {
                let (class_idx, nat_idx) = self.cp.try_get_method_ref(*idx)?;
                let mut site =
                    self.resolve_call_site(*class_idx, *nat_idx, true, "invokevirtual", stack)?;
                if site.owner == method_handle::METHOD_HANDLE
                    && site.name == method_handle::INVOKE_EXACT
                {
                    return self.lift_invoke_exact(bb, stack, pc, site);
                }
                if site.owner == handles::LOOKUP
                    && (site.name == handles::FIND_STATIC || site.name == handles::FIND_VIRTUAL)
                {
                    return self.lift_find(bb, stack, pc, site);
                }
                if site.owner == handles::LOOKUP
                    && (site.name == var_handles::FIND_VAR
                        || site.name == var_handles::FIND_STATIC_VAR)
                {
                    return self.lift_find_var(bb, stack, pc, site);
                }
                if site.owner == var_handles::VAR_HANDLE && var_handles::is_access_mode(&site.name)
                {
                    return self.lift_var_access(bb, stack, pc, site);
                }
                if let Some(thrown) =
                    self.lift_mismatched_call(bb, Invoke::Virtual, false, &site, pc)?
                {
                    return Ok(thrown);
                }
                if site.owner == MESSAGE_FORMAT
                    && site.name == message_format::APPLY_PATTERN
                    && site.descriptor == message_format::APPLY_PATTERN_DESCRIPTOR
                    && let Some(needs @ (Needs::Nothing | Needs::Dates)) =
                        self.pattern_needs(site.args[1])
                    && !self.overridden_below(
                        MESSAGE_FORMAT,
                        message_format::APPLY_PATTERN,
                        message_format::APPLY_PATTERN_DESCRIPTOR,
                    )
                {
                    site.name = Cow::Borrowed(match needs {
                        Needs::Nothing => message_format::DATE_FREE_APPLY_PATTERN,
                        _ => message_format::DATES_APPLY_PATTERN,
                    });
                }
                if site.owner == logging_format::LOG_RECORD
                    && let Some(&(_, through_instant)) = logging_format::RECORD_TIME
                        .iter()
                        .find(|(name, _)| site.name == *name)
                    && self.overridden_below(
                        logging_format::LOG_RECORD,
                        logging_format::GET_INSTANT,
                        logging_format::GET_INSTANT_DESCRIPTOR,
                    )
                {
                    site.name = Cow::Borrowed(through_instant);
                }
                self.choose_regex_variant(*bb, &mut site);
                self.keep_dates_out(&mut site, true);
                let call = JavaInvokeVirtualOp::new(
                    self.ctx,
                    site.owner,
                    site.name,
                    site.descriptor,
                    site.args,
                    site.ret_ty,
                );
                call.get_operation().insert_at_back(*bb, self.ctx);
                if site.ret_ty.is_some() {
                    stack.push(call.get_operation().deref(self.ctx).get_result(0));
                }
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Invokeinterface(idx, _) => (|| {
                let (class_idx, nat_idx) = self.cp.try_get_interface_method_ref(*idx)?;
                let site =
                    self.resolve_call_site(*class_idx, *nat_idx, true, "invokeinterface", stack)?;
                // The runtime has the code that C enters for x86-64 only.
                if !cfg!(target_arch = "x86_64")
                    && site.owner == "java/lang/foreign/Linker"
                    && site.name == "upcallStub"
                {
                    return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                        FindingKind::MissingImplementation {
                            class: site.owner.to_string(),
                            owner: site.owner.to_string(),
                            name: site.name.to_string(),
                            descriptor: site.descriptor.to_string(),
                        },
                        self.location_for_pc(pc),
                    ))));
                }
                if let Some(thrown) =
                    self.lift_mismatched_call(bb, Invoke::Interface, true, &site, pc)?
                {
                    return Ok(thrown);
                }
                // An owner the program lacks is checked too, since no class is known to be one.
                if self
                    .metadata
                    .get(&site.owner)
                    .is_none_or(|c| c.is_interface)
                {
                    let receiver = *site.args.first().expect("invokeinterface has a receiver");
                    self.emit_receiver_check(
                        bb,
                        receiver,
                        &site.owner,
                        ReceiverRule::InterfaceCall,
                        pc,
                    )?;
                }
                let call = JavaInvokeInterfaceOp::new(
                    self.ctx,
                    site.owner,
                    site.name,
                    site.descriptor,
                    site.args,
                    site.ret_ty,
                );
                call.get_operation().insert_at_back(*bb, self.ctx);
                if site.ret_ty.is_some() {
                    stack.push(call.get_operation().deref(self.ctx).get_result(0));
                }
                Ok(StepOutcome::MayThrow)
            })(),
            Instruction::Invokedynamic(idx) => self.lift_invokedynamic(bb, stack, pc, *idx),
            _ => return None,
        };
        Some(res)
    }

    fn try_lift_control_flow(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        instr: &Instruction,
    ) -> Option<Result<StepOutcome, FrontendError>> {
        let res = match instr {
            Instruction::Athrow => (|| {
                let exc = pop(stack, "athrow")?;
                self.emit_throw(bb, exc, pc)
            })(),
            Instruction::Goto(target) => (|| {
                let target_pc = self.offsets.branch_target(pc, i32::from(*target))?;
                let (target_bb, edge_args) = self.prepare_edge(bb, target_pc, stack)?;
                let br = JavaBrOp::new(self.ctx, target_bb, edge_args);
                br.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            })(),
            Instruction::Goto_w(target) => (|| {
                let target_pc = self.offsets.branch_target(pc, *target)?;
                let (target_bb, edge_args) = self.prepare_edge(bb, target_pc, stack)?;
                let br = JavaBrOp::new(self.ctx, target_bb, edge_args);
                br.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            })(),

            Instruction::Ifeq(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Eq, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifne(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Ne, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Iflt(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Lt, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifge(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Ge, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifgt(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Gt, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifle(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_zero(bb, stack, JavaCmpPred::Le, target, pc + 1))
                .map(|()| StepOutcome::Terminated),

            Instruction::If_icmpeq(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Eq, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_icmpne(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Ne, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_icmplt(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Lt, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_icmpge(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Ge, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_icmpgt(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Gt, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_icmple(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_icmp(bb, stack, JavaCmpPred::Le, target, pc + 1))
                .map(|()| StepOutcome::Terminated),

            Instruction::If_acmpeq(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_acmp(bb, stack, JavaCmpPred::Eq, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::If_acmpne(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_acmp(bb, stack, JavaCmpPred::Ne, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifnull(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_null(bb, stack, JavaCmpPred::Eq, target, pc + 1))
                .map(|()| StepOutcome::Terminated),
            Instruction::Ifnonnull(t) => self
                .offsets
                .branch_target(pc, i32::from(*t))
                .and_then(|target| self.emit_if_null(bb, stack, JavaCmpPred::Ne, target, pc + 1))
                .map(|()| StepOutcome::Terminated),

            Instruction::Tableswitch(ts) => (|| {
                let key = pop(stack, "tableswitch")?;
                let norm_stack = self.normalize_edge_refs(bb, stack);
                let def_pc = self.offsets.branch_target(pc, ts.default)?;
                let (def_bb, edge_args) = self.prepare_edge(bb, def_pc, &norm_stack)?;
                let mut cases = Vec::with_capacity(ts.offsets.len());
                for (offset_idx, &rel) in ts.offsets.iter().enumerate() {
                    let case_key =
                        ts.low + i32::try_from(offset_idx).expect("switch case fits in i32");
                    let target_pc = self.offsets.branch_target(pc, rel)?;
                    let (target_bb, _) = self.prepare_edge(bb, target_pc, &norm_stack)?;
                    cases.push((case_key, target_bb));
                }
                let sw = JavaSwitchOp::new(self.ctx, key, def_bb, cases, edge_args);
                sw.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            })(),
            Instruction::Lookupswitch(ls) => (|| {
                let key = pop(stack, "lookupswitch")?;
                let norm_stack = self.normalize_edge_refs(bb, stack);
                let def_pc = self.offsets.branch_target(pc, ls.default)?;
                let (def_bb, edge_args) = self.prepare_edge(bb, def_pc, &norm_stack)?;
                let mut cases = Vec::with_capacity(ls.pairs.len());
                for (&case_key, &rel) in &ls.pairs {
                    let target_pc = self.offsets.branch_target(pc, rel)?;
                    let (target_bb, _) = self.prepare_edge(bb, target_pc, &norm_stack)?;
                    cases.push((case_key, target_bb));
                }
                let sw = JavaSwitchOp::new(self.ctx, key, def_bb, cases, edge_args);
                sw.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            })(),

            Instruction::Return => {
                let ret = JavaReturnOp::new(self.ctx, None);
                ret.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            }
            Instruction::Ireturn
            | Instruction::Lreturn
            | Instruction::Freturn
            | Instruction::Dreturn
            | Instruction::Areturn => (|| {
                let val = pop(stack, "return")?;
                let val = match self.sig.return_type.clone() {
                    Some(return_type) => self.narrowed_to(bb, val, &return_type),
                    None => val,
                };
                let ret = JavaReturnOp::new(self.ctx, Some(val));
                ret.get_operation().insert_at_back(bb, self.ctx);
                Ok(StepOutcome::Terminated)
            })(),
            _ => return None,
        };
        Some(res)
    }

    /// Emits `java.init_class` for `class` before a `new`, static field access or static call at
    /// `pc`, unless initializing `class` runs no code. Inside a try region the guard gets an
    /// exception edge to the handler.
    /// Throws `exc` at `pc`: to the handlers active there, or out of the method.
    fn emit_throw(
        &mut self,
        bb: Ptr<BasicBlock>,
        exc: Value,
        pc: usize,
    ) -> Result<StepOutcome, FrontendError> {
        let throw_op = JavaThrowOp::new(self.ctx, exc);
        throw_op.get_operation().insert_at_back(bb, self.ctx);

        let active = self.active_handlers_at(pc);
        if active.is_empty() {
            let unwind = JavaUnwindReturnOp::new(self.ctx);
            unwind.get_operation().insert_at_back(bb, self.ctx);
        } else {
            let dispatch_bb = self.get_or_build_dispatch(active)?;
            let br = JavaBrOp::new(self.ctx, dispatch_bb, vec![]);
            br.get_operation().insert_at_back(bb, self.ctx);
        }
        Ok(StepOutcome::Terminated)
    }

    /// A `new` of an abstract class or an interface throws `InstantiationError` naming it,
    /// before any class is initialized (JVMS §6.5 `new`). The rest of the block is never lifted.
    /// A library type is a finding, because the JDK's version of it may be concrete.
    fn lift_new_of_abstract(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        class: &str,
        pc: usize,
    ) -> Result<StepOutcome, FrontendError> {
        const ERROR: &str = "java/lang/InstantiationError";
        if is_library_class(class) {
            return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::AbstractLibraryClass {
                    class: class.to_owned(),
                },
                self.location_for_pc(pc),
            ))));
        }
        self.lift_new_error(bb, ERROR, &class.replace('/', "."), pc)
    }

    /// Throws a new `error` with `message` in place of the instruction at `pc`. The rest of the
    /// block is never lifted.
    fn lift_new_error(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        error: &str,
        message: &str,
        pc: usize,
    ) -> Result<StepOutcome, FrontendError> {
        self.emit_init_guard(bb, error, pc)?;
        let new_op = JavaNewOp::new(self.ctx, error);
        new_op.get_operation().insert_at_back(*bb, self.ctx);
        let object = new_op.get_result(self.ctx);
        self.emit_exception_check_if_guarded(bb, pc)?;
        let message = JavaConstStringOp::new(self.ctx, message.encode_utf16().collect());
        message.get_operation().insert_at_back(*bb, self.ctx);
        let init = JavaInvokeSpecialOp::new(
            self.ctx,
            error,
            "<init>",
            "(Ljava/lang/String;)V",
            vec![object, message.get_result(self.ctx)],
            None,
        );
        init.get_operation().insert_at_back(*bb, self.ctx);
        if let Some(overpass) = &mut self.overpass {
            overpass
                .ops
                .extend([new_op.get_operation(), init.get_operation()]);
        }
        self.emit_exception_check_if_guarded(bb, pc)?;
        self.emit_throw(*bb, object, pc)
    }

    /// Lifts a method instruction that contradicts the class it names as what the JVM does
    /// there (see `linkage`). `None` means the instruction agrees and is lifted as usual.
    fn lift_mismatched_call(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        invoke: Invoke,
        interface_ref: bool,
        site: &ResolvedCallSite<'_>,
        pc: usize,
    ) -> Result<Option<StepOutcome>, FrontendError> {
        let mismatch = self.metadata.method_mismatch(
            invoke,
            interface_ref,
            &site.owner,
            &site.name,
            &site.descriptor,
        );
        match mismatch {
            None => Ok(None),
            Some(Mismatch::Throws(message)) => self
                .lift_new_error(bb, CLASS_CHANGE_ERROR, &message, pc)
                .map(Some),
            Some(Mismatch::Refused) => {
                Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                    FindingKind::UnresolvedMethod {
                        call_kind: match invoke {
                            Invoke::Virtual => CallKind::Virtual,
                            Invoke::Interface => CallKind::Interface,
                            Invoke::Special => CallKind::Special,
                            Invoke::Static => CallKind::Static,
                        },
                        owner: site.owner.to_string(),
                        name: site.name.to_string(),
                        descriptor: site.descriptor.to_string(),
                        missing_class: None,
                    },
                    self.location_for_pc(pc),
                ))))
            }
        }
    }

    /// [`Self::lift_mismatched_call`] for a field instruction.
    fn lift_mismatched_field(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        needs_static: bool,
        owner: &str,
        name: &str,
        descriptor: &str,
        pc: usize,
    ) -> Result<Option<StepOutcome>, FrontendError> {
        let mismatch = self
            .metadata
            .field_mismatch(needs_static, owner, name, descriptor);
        match mismatch {
            None => Ok(None),
            Some(Mismatch::Throws(message)) => self
                .lift_new_error(bb, CLASS_CHANGE_ERROR, &message, pc)
                .map(Some),
            Some(Mismatch::Refused) => unreachable!("no field mismatch is refused"),
        }
    }

    fn unproven_access(
        &self,
        owner: &str,
        member: Option<(&str, &str)>,
        pc: usize,
    ) -> FrontendError {
        FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::UnprovenAccess {
                owner: owner.to_owned(),
                name: member.map(|(name, _)| name.to_owned()),
                descriptor: member.map(|(_, descriptor)| descriptor.to_owned()),
                subtype: None,
            },
            self.location_for_pc(pc),
        )))
    }

    /// Refuses the method if its class, or a class that an instruction or an exception handler
    /// names, cannot be loaded. Resolution, dispatch and type tests take every supertype to be
    /// present and of the right kind, so this runs before any instruction is lifted. Classes
    /// that only bootstrap arguments name are refused when their site is.
    fn check_loadable(&self) -> Result<(), FrontendError> {
        if self.metadata.unloadable.contains_key(self.class_name) {
            let location = FindingLocation::from_method_site(self.method_id, None);
            return self.refuse_unloadable(self.class_name, location);
        }
        for (pc, instr) in self.instructions.iter().enumerate() {
            for class in self.classes_named(pc, instr)? {
                self.refuse_unloadable(&class, self.location_for_pc(pc))?;
            }
        }
        for handler in &self.handlers {
            if let Some(class) = &handler.catch_class {
                self.refuse_unloadable(class, self.location_for_pc(handler.handler_pc))?;
            }
        }
        Ok(())
    }

    /// Refuses the method if an instruction or a handler uses a class or member that this class
    /// may not access (JVMS §5.4.4), and notes the instructions whose receiver decides it. The
    /// class library is compiled together, and what `javac` lets a program use of the JDK is
    /// public or protected, so neither is checked.
    fn check_access(&mut self) -> Result<(), FrontendError> {
        for (pc, instruction) in self.instructions.iter().enumerate() {
            if let Instruction::Invokedynamic(index) = instruction {
                self.check_call_site_access(*index, pc)?;
                continue;
            }
            for class in self.classes_named(pc, instruction)? {
                self.check_class_access(&class, pc)?;
            }
            match instruction {
                Instruction::Getfield(index)
                | Instruction::Putfield(index)
                | Instruction::Getstatic(index)
                | Instruction::Putstatic(index) => {
                    let (class, name_and_type) = self.cp.try_get_field_ref(*index)?;
                    let owner = self.cp.try_get_class(*class)?.to_str_lossy();
                    if is_library_class(&owner) {
                        continue;
                    }
                    let (name, descriptor) = self.member_name(*name_and_type)?;
                    let Some(found) = self.metadata.resolve_field(&owner, &name, &descriptor)
                    else {
                        continue;
                    };
                    let access = self.member_access(
                        &owner,
                        &found.declarer.name,
                        found.field.visibility,
                        found.is_static,
                    );
                    // A `putfield` has the value above the object.
                    let above = match instruction {
                        Instruction::Getfield(_) => Some(0),
                        Instruction::Putfield(_) => Some(1),
                        _ => None,
                    };
                    let member = (owner.as_ref(), name.as_ref(), descriptor.as_ref());
                    let private = found.field.visibility == Visibility::Private;
                    let declarer = &found.declarer.name;
                    self.apply_access(access, declarer, member, private, above, pc)?;
                }
                Instruction::Invokevirtual(index)
                | Instruction::Invokespecial(index)
                | Instruction::Invokestatic(index)
                | Instruction::Invokeinterface(index, _) => {
                    let (class, name_and_type, interface_ref) = self.either_method_ref(*index)?;
                    let owner = self.cp.try_get_class(class)?.to_str_lossy();
                    if self.metadata.wrong_kind(&owner, interface_ref) {
                        continue;
                    }
                    let (name, descriptor) = self.member_name(name_and_type)?;
                    let found = self.metadata.resolve_method(&owner, &name, &descriptor);
                    // The JVM resolves the classes of a signature polymorphic call's type.
                    if found.is_none()
                        && matches!(
                            owner.as_ref(),
                            "java/lang/invoke/MethodHandle" | "java/lang/invoke/VarHandle"
                        )
                    {
                        self.check_method_type_access(&descriptor, pc)?;
                    }
                    let Some(found) = found.filter(|_| !is_library_class(&owner)) else {
                        continue;
                    };
                    let access = self.member_access(
                        &owner,
                        &found.declarer.name,
                        found.method.visibility,
                        found.method.is_static,
                    );
                    let above = match instruction {
                        Instruction::Invokestatic(_) => None,
                        _ => Some(parse_method_descriptor(&descriptor)?.params.len()),
                    };
                    let member = (owner.as_ref(), name.as_ref(), descriptor.as_ref());
                    let private = found.method.visibility == Visibility::Private;
                    let declarer = &found.declarer.name;
                    self.apply_access(access, declarer, member, private, above, pc)?;
                }
                _ => {}
            }
        }
        let catches: Vec<(String, usize)> = self
            .handlers
            .iter()
            .filter_map(|h| Some((h.catch_class.clone()?, h.handler_pc)))
            .collect();
        for (class, handler_pc) in catches {
            self.check_class_access(&class, handler_pc)?;
        }
        Ok(())
    }

    /// [`Self::check_access`] for what linking a call site resolves. The JVM resolves the
    /// classes of a `Class` or `MethodType` argument, and a lambda class names the interfaces
    /// and types of its site. It does not check the classes of the site's own descriptor.
    fn check_call_site_access(&self, index: u16, pc: usize) -> Result<(), FrontendError> {
        let site = IndySite {
            method: self.method_id.clone(),
            bytecode_offset: self.offsets.byte_offset(pc),
        };
        let Some(lambda) = self.lambda_sites.get(&site) else {
            for &argument in bootstrap_arguments(self.cf, index) {
                match self.cp.try_get(argument)? {
                    Constant::Class(_) => {
                        let class = self.cp.try_get_class(argument)?.to_str_lossy();
                        self.check_class_access(&class, pc)?;
                    }
                    Constant::MethodType(descriptor) => {
                        let descriptor = self.cp.try_get_utf8(*descriptor)?.to_str_lossy();
                        self.check_method_type_access(&descriptor, pc)?;
                    }
                    _ => {}
                }
            }
            return Ok(());
        };
        let interfaces = [&lambda.functional_interface]
            .into_iter()
            .chain(&lambda.marker_interfaces)
            .map(String::as_str);
        for class in interfaces.chain(lambda.classes_named()) {
            self.check_class_access(class, pc)?;
        }
        let (owner, name, descriptor) = (
            lambda.impl_owner.as_str(),
            lambda.impl_name.as_str(),
            lambda.impl_descriptor.as_str(),
        );
        if is_library_class(owner)
            || self
                .metadata
                .wrong_kind(owner, handle_names_interface(self.cf, index)?)
        {
            return Ok(());
        }
        let Some(found) = self.metadata.resolve_method(owner, name, descriptor) else {
            return Ok(());
        };
        let mut access = self.member_access(
            owner,
            &found.declarer.name,
            found.method.visibility,
            found.method.is_static,
        );
        // A `protected` instance member of another package is used on objects of this class
        // only, which a method handle shows in the type of its receiver: the captured one, or
        // the first parameter of the lambda. A handle's class is often the declaring one.
        let restricted = found.method.visibility == Visibility::Protected
            && !found.method.is_static
            && package_of(&found.declarer.name) != package_of(self.class_name);
        if restricted && access != Access::Denied {
            let receiver = lambda
                .captured_types
                .first()
                .map(|(_, ty)| ty)
                .or_else(|| lambda.instantiated_sig.params.first());
            access = match lambda.impl_kind {
                ReferenceKind::InvokeSpecial => Access::Granted,
                ReferenceKind::NewInvokeSpecial => Access::Denied,
                _ if matches!(receiver, Some(JvmType::Reference(class))
                    if self.metadata.is_subtype(class, self.class_name)) =>
                {
                    Access::Granted
                }
                _ => Access::Denied,
            };
        }
        match access {
            Access::Denied => {
                let private = found.method.visibility == Visibility::Private;
                let member = (owner, name, descriptor);
                self.refuse_access(&found.declarer.name, member, private, pc)
            }
            _ => Ok(()),
        }
    }

    fn check_method_type_access(&self, descriptor: &str, pc: usize) -> Result<(), FrontendError> {
        let signature = parse_method_descriptor(descriptor)?;
        for ty in signature.params.iter().chain(&signature.return_type) {
            if let JvmType::Reference(class) = ty {
                self.check_class_access(class, pc)?;
            }
        }
        Ok(())
    }

    /// Refuses a use at `pc` of the class that `name` names, a class's internal name or an
    /// array descriptor, if this class may not access it.
    fn check_class_access(&self, name: &str, pc: usize) -> Result<(), FrontendError> {
        if let Some(class) = element_class(name)
            && !is_library_class(class)
            && let Some(info) = self.metadata.get(class)
            && !self.metadata.class_accessible(self.class_name, info)
        {
            return Err(self.unproven_access(class, None, pc));
        }
        Ok(())
    }

    fn member_access(
        &self,
        named: &str,
        declarer: &str,
        visibility: Visibility,
        is_static: bool,
    ) -> Access {
        if is_library_class(declarer) {
            return Access::Granted;
        }
        self.metadata
            .member_access(self.class_name, named, declarer, visibility, is_static)
    }

    /// Acts on the `access` of the instruction at `pc` to `member`, whose receiver has `above`
    /// operands over it.
    fn apply_access(
        &mut self,
        access: Access,
        declarer: &str,
        member: (&str, &str, &str),
        private: bool,
        above: Option<usize>,
        pc: usize,
    ) -> Result<(), FrontendError> {
        match (access, above) {
            (Access::Granted, _) | (Access::OwnReceiver, None) => Ok(()),
            (Access::OwnReceiver, Some(above)) => {
                let (owner, name, descriptor) = member;
                let need = ReceiverNeed {
                    above,
                    owner: owner.to_owned(),
                    name: name.to_owned(),
                    descriptor: descriptor.to_owned(),
                };
                self.receiver_needs.insert(pc, need);
                Ok(())
            }
            (Access::Denied, _) => self.refuse_access(declarer, member, private, pc),
        }
    }

    fn member_name(
        &self,
        name_and_type: u16,
    ) -> Result<(Cow<'a, str>, Cow<'a, str>), FrontendError> {
        let (name, descriptor) = self.cp.try_get_name_and_type(name_and_type)?;
        Ok((
            self.cp.try_get_utf8(*name)?.to_str_lossy(),
            self.cp.try_get_utf8(*descriptor)?.to_str_lossy(),
        ))
    }

    /// Refuses a use at `pc` of `member`, which `declarer` declares.
    fn refuse_access(
        &self,
        declarer: &str,
        member: (&str, &str, &str),
        private: bool,
        pc: usize,
    ) -> Result<(), FrontendError> {
        // A nest host that cannot be loaded is what the user has to repair.
        for class in [self.class_name, declarer].into_iter().filter(|_| private) {
            if let Some(host) = self.metadata.named_nest_host(class) {
                self.refuse_unloadable(host, self.location_for_pc(pc))?;
                if self.metadata.get(host).is_none() {
                    let kind = FindingKind::UnresolvedClass {
                        class: host.to_owned(),
                    };
                    let finding = Finding::unsupported(kind, self.location_for_pc(pc));
                    return Err(FrontendError::Unsupported(Box::new(finding)));
                }
            }
        }
        let (owner, name, descriptor) = member;
        Err(self.unproven_access(owner, Some((name, descriptor)), pc))
    }

    /// Refuses the method if an instruction that needs an object of this class as its receiver
    /// was lifted with a value that is not shown to be one.
    fn check_receivers(&self, params: &[JvmType]) -> Result<(), FrontendError> {
        if self.receivers.is_empty() {
            return Ok(());
        }
        // The local slots that hold an object of this class wherever they are read.
        let mut slot = 0_u16;
        let mut own_slots = FxHashSet::default();
        for (position, ty) in params.iter().enumerate() {
            let is_this = position == 0 && self.this_is_local_zero;
            if let JvmType::Reference(class) = ty
                && (is_this
                    || (self.metadata.is_subtype(class, self.class_name)
                        && !stores_local(self.instructions, slot)))
            {
                own_slots.insert(slot);
            }
            slot += if matches!(ty, JvmType::Long | JvmType::Double) {
                2
            } else {
                1
            };
        }
        for &(pc, receiver) in &self.receivers {
            let mut pending = vec![receiver];
            let mut seen = FxHashSet::default();
            while let Some(value) = pending.pop() {
                if !seen.insert(value) {
                    continue;
                }
                if let Some(incoming) = self.merge_incoming.get(&value) {
                    pending.extend(incoming);
                    continue;
                }
                let Some(def) = value.defining_op() else {
                    return Err(self.receiver_refused(pc));
                };
                if Operation::get_op::<JavaUpcastOp>(def, self.ctx).is_some() {
                    pending.push(def.deref(self.ctx).get_operand(0));
                } else if !Operation::get_op::<JavaLocalLoadOp>(def, self.ctx)
                    .is_some_and(|load| own_slots.contains(&load.slot(self.ctx)))
                {
                    return Err(self.receiver_refused(pc));
                }
            }
        }
        Ok(())
    }

    fn receiver_refused(&self, pc: usize) -> FrontendError {
        let need = &self.receiver_needs[&pc];
        let member = (need.name.as_str(), need.descriptor.as_str());
        self.unproven_access(&need.owner, Some(member), pc)
    }

    fn refuse_unloadable(
        &self,
        class: &str,
        location: FindingLocation,
    ) -> Result<(), FrontendError> {
        match self.metadata.load_failure_of(class) {
            None => Ok(()),
            Some(failure) => Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                failure.clone().into(),
                location,
            )))),
        }
    }

    /// Reports a type test at `pc` of a type the program does not contain. Nothing here can
    /// answer it: the JVM may have the class, and an object that is an instance of it.
    fn report_absent_type(&mut self, target: &str, pc: usize) {
        if let Some(class) = self.metadata.absent_class(target) {
            let kind = FindingKind::UnresolvedClass {
                class: class.to_owned(),
            };
            let finding = Finding::unsupported(kind, self.location_for_pc(pc));
            self.findings.push(finding);
        }
    }

    /// A handler's catch type is tested wherever its range can throw, and is reported once, at
    /// the handler. javac splits one `try` into several table entries with the same handler.
    fn report_absent_catch_types(&mut self) {
        let mut seen = FxHashSet::default();
        let catches: Vec<(String, usize)> = self
            .handlers
            .iter()
            .filter_map(|h| Some((h.catch_class.clone()?, h.handler_pc)))
            .filter(|entry| seen.insert(entry.clone()))
            .collect();
        for (class, handler_pc) in catches {
            self.report_absent_type(&class, handler_pc);
        }
    }

    /// The classes that `instr` names: its class constant, the class of its member constant, or
    /// the classes of its lambda.
    fn classes_named(
        &self,
        pc: usize,
        instr: &Instruction,
    ) -> Result<Vec<Cow<'a, str>>, FrontendError> {
        let class_index = match instr {
            Instruction::New(index)
            | Instruction::Anewarray(index)
            | Instruction::Checkcast(index)
            | Instruction::Instanceof(index)
            | Instruction::Multianewarray(index, _) => *index,
            Instruction::Ldc(index) => match self.cp.try_get(u16::from(*index))? {
                Constant::Class(_) => u16::from(*index),
                _ => return Ok(Vec::new()),
            },
            Instruction::Ldc_w(index) => match self.cp.try_get(*index)? {
                Constant::Class(_) => *index,
                _ => return Ok(Vec::new()),
            },
            Instruction::Getfield(index)
            | Instruction::Putfield(index)
            | Instruction::Getstatic(index)
            | Instruction::Putstatic(index) => *self.cp.try_get_field_ref(*index)?.0,
            Instruction::Invokevirtual(index)
            | Instruction::Invokespecial(index)
            | Instruction::Invokestatic(index)
            | Instruction::Invokeinterface(index, _) => self.either_method_ref(*index)?.0,
            Instruction::Invokedynamic(_) => {
                let site = IndySite {
                    method: self.method_id.clone(),
                    bytecode_offset: self.offsets.byte_offset(pc),
                };
                return Ok(self
                    .lambda_sites
                    .get(&site)
                    .into_iter()
                    .flat_map(SynthesizedLambda::classes_named)
                    .map(|class| Cow::Owned(class.to_owned()))
                    .collect());
            }
            _ => return Ok(Vec::new()),
        };
        Ok(vec![self.cp.try_get_class(class_index)?.to_str_lossy()])
    }

    fn is_interface(&self, class: &str) -> bool {
        self.metadata.get(class).is_some_and(|c| c.is_interface)
    }

    /// Emits the check that `receiver` implements `interface` before a call that needs it to.
    fn emit_receiver_check(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        receiver: Value,
        interface: &str,
        rule: ReceiverRule,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let check = JavaCheckReceiverOp::new(self.ctx, receiver, interface, rule);
        check.get_operation().insert_at_back(*bb, self.ctx);
        self.emit_exception_check_if_guarded(bb, pc)
    }

    fn emit_init_guard(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        class: &str,
        pc: usize,
    ) -> Result<(), FrontendError> {
        if !self.metadata.needs_init(class) {
            return Ok(());
        }
        let guard = JavaInitClassOp::new(self.ctx, class);
        guard.get_operation().insert_at_back(*bb, self.ctx);
        self.emit_exception_check_if_guarded(bb, pc)
    }

    /// Refuses an enum label of a pattern switch unless its class is an enum on the class path,
    /// its field is one of that enum's constants, and the enum has javac's shape, which
    /// `java.enum_label` relies on (`enum_shape`).
    fn check_enum_label(&self, class: &str, name: &str, pc: usize) -> Result<(), FrontendError> {
        let descriptor = format!("L{class};");
        let refuse = |kind| {
            Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                kind,
                self.location_for_pc(pc),
            ))))
        };
        let unsupported = |defect| {
            refuse(FindingKind::UnsupportedEnumLabel {
                class: class.to_owned(),
                constant: name.to_owned(),
                defect,
            })
        };
        let Some(field) = self
            .metadata
            .resolve_field(class, name, &descriptor)
            .filter(|f| f.is_static)
        else {
            let mut missing = Some(class);
            let missing_class = loop {
                match missing {
                    None => break None,
                    Some(c) => match self.metadata.get(c) {
                        None => break Some(c.to_owned()),
                        Some(info) => missing = info.super_name.as_deref(),
                    },
                }
            };
            return refuse(FindingKind::UnresolvedField {
                owner: class.to_owned(),
                name: name.to_owned(),
                descriptor,
                is_static: true,
                missing_class,
            });
        };
        let Some(info) = self.metadata.get(class).and_then(|c| c.enum_info.as_ref()) else {
            return unsupported(EnumLabelDefect::NotEnum);
        };
        if field.declarer.name != class || !info.constants.iter().any(|c| c == name) {
            return unsupported(EnumLabelDefect::NotConstant);
        }
        let elsewhere = match &info.shape {
            Ok(elsewhere) => elsewhere,
            Err(defect) => return unsupported(*defect),
        };
        let reaching = elsewhere.iter().find(|store| {
            self.metadata
                .resolve_field(&store.owner, &store.name, &store.descriptor)
                .is_some_and(|f| f.declarer.name == class)
        });
        match reaching {
            // A constant's descriptor names a class; the array field's is an array type.
            Some(store) if store.descriptor.starts_with('[') => {
                unsupported(EnumLabelDefect::ArrayNotStoredOnce)
            }
            Some(_) => unsupported(EnumLabelDefect::ConstantAfterArray),
            None => Ok(()),
        }
    }

    /// Emits the guard for the class that declares the static field `owner.name`.
    fn emit_static_field_guard(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        owner: &str,
        name: &str,
        descriptor: &str,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let declarer = self
            .metadata
            .resolve_field(owner, name, descriptor)
            .map_or(owner, |f| f.declarer.name.as_str())
            .to_owned();
        self.emit_init_guard(bb, &declarer, pc)
    }

    /// Emits the guard for the class that declares the static method `owner.name descriptor`.
    fn emit_static_method_guard(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        owner: &str,
        name: &str,
        descriptor: &str,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let declarer = self
            .metadata
            .static_call_target(owner, name, descriptor)
            .map_or(owner, |m| m.declarer.name.as_str())
            .to_owned();
        self.emit_init_guard(bb, &declarer, pc)
    }

    fn emit_exception_check_if_guarded(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let active = self.active_handlers_at(pc);
        if !active.is_empty() {
            let dispatch_bb = self.get_or_build_dispatch(active)?;
            let cont_bb = BasicBlock::new(self.ctx, None, vec![]);
            cont_bb.insert_at_back(self.func_region, self.ctx);
            let check = JavaCheckExceptionOp::new(self.ctx, cont_bb, dispatch_bb);
            check.get_operation().insert_at_back(*bb, self.ctx);
            *bb = cont_bb;
        }
        Ok(())
    }

    /// Lifts an `invokedynamic`. Lambda creation and string concatenation end in a call that
    /// may throw, which the instruction's check covers. A record method or type switch expands
    /// into blocks whose calls and guards carry checks of their own, and ends in a join with
    /// nothing left to cover.
    fn lift_invokedynamic(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        cp_idx: u16,
    ) -> Result<StepOutcome, FrontendError> {
        let loc = self.location_for_pc(pc);
        let site = IndySite {
            method: self.method_id.clone(),
            bytecode_offset: self.offsets.byte_offset(pc),
        };
        if let Some(lambda) = self.lambda_sites.get(&site)
            && let declarer = self
                .metadata
                .static_call_target(
                    &lambda.impl_owner,
                    &lambda.impl_name,
                    &lambda.impl_descriptor,
                )
                .map_or(&lambda.impl_owner, |target| &target.declarer.name)
            && let Some(method) = handles::answered_at_call(declarer, &lambda.impl_name)
        {
            return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::MethodLookupReference {
                    method: method.to_owned(),
                },
                loc,
            ))));
        }
        let resolved = resolve_indy(
            self.cf,
            self.class_name,
            cp_idx,
            &site,
            self.lambda_sites,
            self.metadata,
            &loc,
        )?;
        for class in resolved.tested_classes() {
            self.refuse_unloadable(class, self.location_for_pc(pc))?;
        }
        match resolved {
            ResolvedIndy::Lambda {
                class_name,
                init_descriptor,
                captured_count,
            } => {
                if stack.len() < captured_count {
                    return Err(FrontendError::StackUnderflow(format!(
                        "invokedynamic lambda {class_name}"
                    )));
                }
                let captured = stack.split_off(stack.len() - captured_count);
                self.emit_init_guard(bb, &class_name, pc)?;
                if captured_count == 0 {
                    let descriptor = format!("L{class_name};");
                    let ty = jvm_type_to_pliron(self.ctx, &JvmType::Reference(class_name.clone()));
                    let get = JavaGetStaticOp::new(
                        self.ctx,
                        class_name,
                        LAMBDA_INSTANCE_FIELD,
                        descriptor,
                        ty,
                    );
                    get.get_operation().insert_at_back(*bb, self.ctx);
                    stack.push(get.get_result(self.ctx));
                    // Only the guard can throw, and it has its own exception check.
                    return Ok(StepOutcome::Continue);
                }
                let new_op = JavaNewOp::new(self.ctx, class_name.clone());
                new_op.get_operation().insert_at_back(*bb, self.ctx);
                let obj = new_op.get_result(self.ctx);
                let mut init_args = Vec::with_capacity(1 + captured.len());
                init_args.push(obj);
                init_args.extend(captured);
                let init_op = JavaInvokeSpecialOp::new(
                    self.ctx,
                    class_name,
                    "<init>",
                    init_descriptor,
                    init_args,
                    None,
                );
                init_op.get_operation().insert_at_back(*bb, self.ctx);
                stack.push(obj);
                Ok(StepOutcome::MayThrow)
            }
            ResolvedIndy::StringConcat {
                recipe,
                static_args,
                dyn_params,
            } => self.lift_string_concat(bb, stack, pc, &recipe, &static_args, &dyn_params),
            ResolvedIndy::RecordMethod {
                method,
                record_class,
                fields,
            } => {
                self.lift_record_method(bb, stack, pc, method, &record_class, &fields)?;
                Ok(StepOutcome::Continue)
            }
            ResolvedIndy::TypeSwitch {
                selector_type,
                labels,
                kind,
            } => {
                self.lift_type_switch(bb, stack, pc, &selector_type, &labels, kind)?;
                Ok(StepOutcome::Continue)
            }
        }
    }

    fn lift_string_concat(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        recipe: &[u16],
        static_args: &[ConcatConstArg],
        dyn_params: &[JvmType],
    ) -> Result<StepOutcome, FrontendError> {
        let dyn_count = dyn_params.len();
        if stack.len() < dyn_count {
            return Err(FrontendError::StackUnderflow(
                "invokedynamic StringConcat".into(),
            ));
        }
        let dyn_vals = stack.split_off(stack.len() - dyn_count);

        let mut operands = Vec::with_capacity(dyn_count);
        for (&val, ty) in dyn_vals.iter().zip(dyn_params) {
            operands.push(self.prepare_sb_operand(bb, pc, val, ty)?);
        }

        // Bound the temporary stack array; larger recipes keep the streaming builder.
        if static_args.is_empty()
            && dyn_count
                + recipe
                    .split(|&c| c == RECIPE_TAG_ARG)
                    .filter(|part| !part.is_empty())
                    .count()
                <= MAX_CONCAT_PIECES
        {
            let mut args = Vec::new();
            let mut descriptor = String::from("(");
            let mut literal = Vec::new();
            let mut dynamic = 0;
            for &unit in recipe.iter().chain(std::iter::once(&RECIPE_TAG_ARG)) {
                if unit != RECIPE_TAG_ARG {
                    literal.push(unit);
                    continue;
                }
                if !literal.is_empty() {
                    let op = JavaConstStringOp::new(self.ctx, std::mem::take(&mut literal));
                    op.get_operation().insert_at_back(*bb, self.ctx);
                    args.push(op.get_result(self.ctx));
                    descriptor.push_str("Ljava/lang/String;");
                }
                if dynamic < operands.len() {
                    let (value, ty) = &operands[dynamic];
                    args.push(*value);
                    descriptor.push_str(match ty {
                        JvmType::Boolean => "Z",
                        JvmType::Char => "C",
                        JvmType::Byte | JvmType::Short | JvmType::Int => "I",
                        JvmType::Long => "J",
                        JvmType::Float => "F",
                        JvmType::Double => "D",
                        JvmType::Reference(_) => "Ljava/lang/String;",
                    });
                    dynamic += 1;
                }
            }
            if args.is_empty() {
                let op = JavaConstStringOp::new(self.ctx, vec![]);
                op.get_operation().insert_at_back(*bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                return Ok(StepOutcome::Continue);
            }
            descriptor.push_str(")Ljava/lang/String;");
            let ty = self.string_ref_ty();
            let op = JavaInvokeStaticOp::new(
                self.ctx,
                "__jrt/StringBuilder",
                "concat",
                &descriptor,
                args,
                Some(ty),
            );
            op.get_operation().insert_at_back(*bb, self.ctx);
            stack.push(op.get_operation().deref(self.ctx).get_result(0));
            return Ok(StepOutcome::MayThrow);
        }

        // A leading float or double goes to the call that creates the builder. A value that
        // stays live across that call is spilled inside the loop that computed it. Only a
        // literal prefix can precede it here.
        let constructor = match dyn_params.first() {
            Some(JvmType::Float) => Some("(Ljava/lang/String;F)J"),
            Some(JvmType::Double) => Some("(Ljava/lang/String;D)J"),
            _ => None,
        };
        let (sb, recipe, mut dyn_idx) = if let Some(desc) = constructor
            && let Some(end) = recipe
                .iter()
                .position(|&c| matches!(c, RECIPE_TAG_ARG | RECIPE_TAG_CONST))
            && recipe[end] == RECIPE_TAG_ARG
        {
            let prefix = if end == 0 {
                let empty = JavaConstNullOp::new(self.ctx);
                empty.get_operation().insert_at_back(*bb, self.ctx);
                empty.get_result(self.ctx)
            } else {
                let text = JavaConstStringOp::new(self.ctx, recipe[..end].to_vec());
                text.get_operation().insert_at_back(*bb, self.ctx);
                text.get_result(self.ctx)
            };
            let sb = self.emit_sb_new(*bb, desc, vec![prefix, operands[0].0]);
            (sb, &recipe[end + 1..], 1)
        } else {
            (self.emit_sb_new(*bb, "()J", vec![]), recipe, 0)
        };
        let mut lit_buf: Vec<u16> = Vec::new();
        let mut static_idx = 0usize;

        for &unit in recipe {
            if unit == RECIPE_TAG_ARG || unit == RECIPE_TAG_CONST {
                if !lit_buf.is_empty() {
                    self.emit_sb_append_units(*bb, sb, std::mem::take(&mut lit_buf));
                }
                if unit == RECIPE_TAG_ARG {
                    let (val, ty) = &operands[dyn_idx];
                    dyn_idx += 1;
                    self.emit_sb_append_value(*bb, sb, *val, ty)?;
                } else {
                    let arg = &static_args[static_idx];
                    static_idx += 1;
                    self.emit_sb_append_const(*bb, sb, arg);
                }
            } else {
                lit_buf.push(unit);
            }
        }
        if !lit_buf.is_empty() {
            self.emit_sb_append_units(*bb, sb, lit_buf);
        }

        let finished = self.emit_sb_finish(*bb, sb);
        stack.push(finished);
        Ok(StepOutcome::MayThrow)
    }

    fn emit_sb_new(&mut self, bb: Ptr<BasicBlock>, desc: &str, args: Vec<Value>) -> Value {
        let i64_ty = self.i64_ty();
        let op = JavaInvokeStaticOp::new(
            self.ctx,
            "__jrt/StringBuilder",
            "newBuilder",
            desc,
            args,
            Some(i64_ty),
        );
        op.get_operation().insert_at_back(bb, self.ctx);
        op.get_operation().deref(self.ctx).get_result(0)
    }

    fn emit_sb_finish(&mut self, bb: Ptr<BasicBlock>, sb: Value) -> Value {
        let str_ty = self.string_ref_ty();
        let op = JavaInvokeStaticOp::new(
            self.ctx,
            "__jrt/StringBuilder",
            "finish",
            "(J)Ljava/lang/String;",
            vec![sb],
            Some(str_ty),
        );
        op.get_operation().insert_at_back(bb, self.ctx);
        op.get_operation().deref(self.ctx).get_result(0)
    }

    fn emit_sb_append_literal(&mut self, bb: Ptr<BasicBlock>, sb: Value, lit: &str) {
        self.emit_sb_append_units(bb, sb, lit.encode_utf16().collect());
    }

    fn emit_sb_append_units(&mut self, bb: Ptr<BasicBlock>, sb: Value, units: Vec<u16>) {
        let s = JavaConstStringOp::new(self.ctx, units);
        s.get_operation().insert_at_back(bb, self.ctx);
        let op = JavaInvokeStaticOp::new(
            self.ctx,
            "__jrt/StringBuilder",
            "appendStr",
            "(JLjava/lang/String;)V",
            vec![sb, s.get_result(self.ctx)],
            None,
        );
        op.get_operation().insert_at_back(bb, self.ctx);
    }

    fn emit_sb_append_const(&mut self, bb: Ptr<BasicBlock>, sb: Value, arg: &ConcatConstArg) {
        match arg {
            ConcatConstArg::Str(units) => self.emit_sb_append_units(bb, sb, units.clone()),
            ConcatConstArg::Int(v) => {
                let k = JavaConstIntOp::new(self.ctx, *v);
                k.get_operation().insert_at_back(bb, self.ctx);
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendInt",
                    "(JI)V",
                    vec![sb, k.get_result(self.ctx)],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            ConcatConstArg::Long(v) => {
                let k = JavaConstLongOp::new(self.ctx, *v);
                k.get_operation().insert_at_back(bb, self.ctx);
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendLong",
                    "(JJ)V",
                    vec![sb, k.get_result(self.ctx)],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            ConcatConstArg::Float(v) => {
                let k = JavaConstFloatOp::new(self.ctx, *v);
                k.get_operation().insert_at_back(bb, self.ctx);
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendFloat",
                    "(JF)V",
                    vec![sb, k.get_result(self.ctx)],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            ConcatConstArg::Double(v) => {
                let k = JavaConstDoubleOp::new(self.ctx, *v);
                k.get_operation().insert_at_back(bb, self.ctx);
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendDouble",
                    "(JD)V",
                    vec![sb, k.get_result(self.ctx)],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
        }
    }

    /// The operand `emit_sb_append_value` appends for `val`. A reference other than a string is
    /// converted here, before the builder exists, because its `toString()` may throw and
    /// nothing would then finish the builder.
    fn prepare_sb_operand(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        val: Value,
        jvm_ty: &JvmType,
    ) -> Result<(Value, JvmType), FrontendError> {
        match jvm_ty {
            JvmType::Reference(cls) if cls != "java/lang/String" => {
                let text = self.emit_stringify_reference(bb, pc, val)?;
                Ok((text, JvmType::Reference("java/lang/String".to_owned())))
            }
            _ => Ok((val, jvm_ty.clone())),
        }
    }

    /// The string `String.valueOf(val)` gives for a reference: a null `val` gives a null string,
    /// which a builder appends as `null`, and any other calls `toString()`.
    fn emit_stringify_reference(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        pc: usize,
        val: Value,
    ) -> Result<Value, FrontendError> {
        let null_op = JavaConstNullOp::new(self.ctx);
        null_op.get_operation().insert_at_back(*bb, self.ctx);
        let is_null =
            JavaRefCmpOp::new(self.ctx, JavaCmpPred::Eq, val, null_op.get_result(self.ctx));
        is_null.get_operation().insert_at_back(*bb, self.ctx);

        let str_ty = self.string_ref_ty();
        let null_bb = BasicBlock::new(self.ctx, None, vec![]);
        let nonnull_bb = BasicBlock::new(self.ctx, None, vec![]);
        let join_bb = BasicBlock::new(self.ctx, None, vec![str_ty]);
        null_bb.insert_at_back(self.func_region, self.ctx);
        nonnull_bb.insert_at_back(self.func_region, self.ctx);
        join_bb.insert_at_back(self.func_region, self.ctx);

        let cond = JavaCondBrOp::new(
            self.ctx,
            is_null.get_result(self.ctx),
            null_bb,
            vec![],
            nonnull_bb,
            vec![],
        );
        cond.get_operation().insert_at_back(*bb, self.ctx);

        // A null is a string too, so the join takes it as one.
        let no_object = JavaConstNullOp::new(self.ctx);
        no_object.get_operation().insert_at_back(null_bb, self.ctx);
        let no_text = JavaUpcastOp::new(self.ctx, no_object.get_result(self.ctx), str_ty);
        no_text.get_operation().insert_at_back(null_bb, self.ctx);
        let br_null = JavaBrOp::new(self.ctx, join_bb, vec![no_text.get_result(self.ctx)]);
        br_null.get_operation().insert_at_back(null_bb, self.ctx);

        let mut cur = nonnull_bb;
        let to_str = JavaInvokeVirtualOp::new(
            self.ctx,
            "java/lang/Object",
            "toString",
            "()Ljava/lang/String;",
            vec![val],
            Some(str_ty),
        );
        to_str.get_operation().insert_at_back(cur, self.ctx);
        let text = to_str.get_operation().deref(self.ctx).get_result(0);
        self.emit_exception_check_if_guarded(&mut cur, pc)?;
        let br_nonnull = JavaBrOp::new(self.ctx, join_bb, vec![text]);
        br_nonnull.get_operation().insert_at_back(cur, self.ctx);

        *bb = join_bb;
        Ok(join_bb.deref(self.ctx).get_argument(0))
    }

    fn emit_sb_append_value(
        &mut self,
        bb: Ptr<BasicBlock>,
        sb: Value,
        val: Value,
        jvm_ty: &JvmType,
    ) -> Result<(), FrontendError> {
        match jvm_ty {
            JvmType::Boolean => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendBool",
                    "(JZ)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Char => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendChar",
                    "(JC)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Byte | JvmType::Short | JvmType::Int => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendInt",
                    "(JI)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Long => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendLong",
                    "(JJ)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Float => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendFloat",
                    "(JF)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Double => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendDouble",
                    "(JD)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Reference(cls) if cls == "java/lang/String" => {
                let op = JavaInvokeStaticOp::new(
                    self.ctx,
                    "__jrt/StringBuilder",
                    "appendStr",
                    "(JLjava/lang/String;)V",
                    vec![sb, val],
                    None,
                );
                op.get_operation().insert_at_back(bb, self.ctx);
            }
            JvmType::Reference(_) => {
                unreachable!("a reference is converted to a string before the builder starts")
            }
        }
        Ok(())
    }

    fn lift_record_method(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        method: RecordMethodKind,
        record_class: &str,
        fields: &[RecordField],
    ) -> Result<(), FrontendError> {
        match method {
            RecordMethodKind::ToString => {
                let this_val = pop(stack, "record toString")?;
                let mut operands = Vec::with_capacity(fields.len());
                for field in fields {
                    let field_ty = jvm_type_to_pliron(self.ctx, &field.jvm_type);
                    let get = JavaGetFieldOp::new(
                        self.ctx,
                        this_val,
                        record_class,
                        field.name.as_str(),
                        field.descriptor.as_str(),
                        field_ty,
                    );
                    get.get_operation().insert_at_back(*bb, self.ctx);
                    let value = get.get_result(self.ctx);
                    operands.push(self.prepare_sb_operand(bb, pc, value, &field.jvm_type)?);
                }
                let sb = self.emit_sb_new(*bb, "()J", vec![]);
                let simple = &self
                    .metadata
                    .get(record_class)
                    .expect("a record class has metadata")
                    .declared_names
                    .simple;
                self.emit_sb_append_literal(*bb, sb, &format!("{simple}["));
                for (i, (field, (value, ty))) in fields.iter().zip(&operands).enumerate() {
                    let prefix = if i == 0 {
                        format!("{}=", field.label)
                    } else {
                        format!(", {}=", field.label)
                    };
                    self.emit_sb_append_literal(*bb, sb, &prefix);
                    self.emit_sb_append_value(*bb, sb, *value, ty)?;
                }
                self.emit_sb_append_literal(*bb, sb, "]");
                let finished = self.emit_sb_finish(*bb, sb);
                stack.push(finished);
            }
            RecordMethodKind::HashCode => {
                let this_val = pop(stack, "record hashCode")?;
                let i32_ty = self.i32_ty();
                let i64_ty = self.i64_ty();
                let zero = JavaConstIntOp::new(self.ctx, 0);
                zero.get_operation().insert_at_back(*bb, self.ctx);
                let mut acc = zero.get_result(self.ctx);

                for field in fields {
                    let k31 = JavaConstIntOp::new(self.ctx, 31);
                    k31.get_operation().insert_at_back(*bb, self.ctx);
                    let mul = JavaBinOp::new(
                        self.ctx,
                        JavaBinOpKind::Mul,
                        acc,
                        k31.get_result(self.ctx),
                        i32_ty,
                    );
                    mul.get_operation().insert_at_back(*bb, self.ctx);
                    let scaled = mul.get_result(self.ctx);

                    let field_ty = jvm_type_to_pliron(self.ctx, &field.jvm_type);
                    let get = JavaGetFieldOp::new(
                        self.ctx,
                        this_val,
                        record_class,
                        field.name.as_str(),
                        field.descriptor.as_str(),
                        field_ty,
                    );
                    get.get_operation().insert_at_back(*bb, self.ctx);
                    let fval = get.get_result(self.ctx);

                    let fhash = match &field.jvm_type {
                        JvmType::Byte | JvmType::Char | JvmType::Short | JvmType::Int => fval,
                        JvmType::Boolean => {
                            let z = JavaConstIntOp::new(self.ctx, 0);
                            z.get_operation().insert_at_back(*bb, self.ctx);
                            let ne = JavaICmpOp::new(
                                self.ctx,
                                JavaCmpPred::Ne,
                                fval,
                                z.get_result(self.ctx),
                            );
                            ne.get_operation().insert_at_back(*bb, self.ctx);
                            let t_bb = BasicBlock::new(self.ctx, None, vec![]);
                            let f_bb = BasicBlock::new(self.ctx, None, vec![]);
                            let j_bb = BasicBlock::new(self.ctx, None, vec![i32_ty]);
                            t_bb.insert_at_back(self.func_region, self.ctx);
                            f_bb.insert_at_back(self.func_region, self.ctx);
                            j_bb.insert_at_back(self.func_region, self.ctx);
                            let cbr = JavaCondBrOp::new(
                                self.ctx,
                                ne.get_result(self.ctx),
                                t_bb,
                                vec![],
                                f_bb,
                                vec![],
                            );
                            cbr.get_operation().insert_at_back(*bb, self.ctx);
                            let kt = JavaConstIntOp::new(self.ctx, 1231);
                            kt.get_operation().insert_at_back(t_bb, self.ctx);
                            let br_t = JavaBrOp::new(self.ctx, j_bb, vec![kt.get_result(self.ctx)]);
                            br_t.get_operation().insert_at_back(t_bb, self.ctx);
                            let kf = JavaConstIntOp::new(self.ctx, 1237);
                            kf.get_operation().insert_at_back(f_bb, self.ctx);
                            let br_f = JavaBrOp::new(self.ctx, j_bb, vec![kf.get_result(self.ctx)]);
                            br_f.get_operation().insert_at_back(f_bb, self.ctx);
                            *bb = j_bb;
                            j_bb.deref(self.ctx).get_argument(0)
                        }
                        JvmType::Long => self.emit_i64_hash(*bb, fval),
                        JvmType::Float => {
                            let bits = JavaInvokeStaticOp::new(
                                self.ctx,
                                "java/lang/Float",
                                "floatToIntBits",
                                "(F)I",
                                vec![fval],
                                Some(i32_ty),
                            );
                            bits.get_operation().insert_at_back(*bb, self.ctx);
                            bits.get_operation().deref(self.ctx).get_result(0)
                        }
                        JvmType::Double => {
                            let bits = JavaInvokeStaticOp::new(
                                self.ctx,
                                "java/lang/Double",
                                "doubleToLongBits",
                                "(D)J",
                                vec![fval],
                                Some(i64_ty),
                            );
                            bits.get_operation().insert_at_back(*bb, self.ctx);
                            let bits_val = bits.get_operation().deref(self.ctx).get_result(0);
                            self.emit_i64_hash(*bb, bits_val)
                        }
                        JvmType::Reference(_) => {
                            let null_op = JavaConstNullOp::new(self.ctx);
                            null_op.get_operation().insert_at_back(*bb, self.ctx);
                            let is_null = JavaRefCmpOp::new(
                                self.ctx,
                                JavaCmpPred::Eq,
                                fval,
                                null_op.get_result(self.ctx),
                            );
                            is_null.get_operation().insert_at_back(*bb, self.ctx);

                            let null_bb = BasicBlock::new(self.ctx, None, vec![]);
                            let nonnull_bb = BasicBlock::new(self.ctx, None, vec![]);
                            let j_bb = BasicBlock::new(self.ctx, None, vec![i32_ty]);
                            null_bb.insert_at_back(self.func_region, self.ctx);
                            nonnull_bb.insert_at_back(self.func_region, self.ctx);
                            j_bb.insert_at_back(self.func_region, self.ctx);

                            let cbr = JavaCondBrOp::new(
                                self.ctx,
                                is_null.get_result(self.ctx),
                                null_bb,
                                vec![],
                                nonnull_bb,
                                vec![],
                            );
                            cbr.get_operation().insert_at_back(*bb, self.ctx);

                            let kz = JavaConstIntOp::new(self.ctx, 0);
                            kz.get_operation().insert_at_back(null_bb, self.ctx);
                            let br_z = JavaBrOp::new(self.ctx, j_bb, vec![kz.get_result(self.ctx)]);
                            br_z.get_operation().insert_at_back(null_bb, self.ctx);

                            let mut cur = nonnull_bb;
                            let hc = JavaInvokeVirtualOp::new(
                                self.ctx,
                                "java/lang/Object",
                                "hashCode",
                                "()I",
                                vec![fval],
                                Some(i32_ty),
                            );
                            hc.get_operation().insert_at_back(cur, self.ctx);
                            let hc_val = hc.get_operation().deref(self.ctx).get_result(0);
                            self.emit_exception_check_if_guarded(&mut cur, pc)?;
                            let br_hc = JavaBrOp::new(self.ctx, j_bb, vec![hc_val]);
                            br_hc.get_operation().insert_at_back(cur, self.ctx);

                            *bb = j_bb;
                            j_bb.deref(self.ctx).get_argument(0)
                        }
                    };

                    let add = JavaBinOp::new(self.ctx, JavaBinOpKind::Add, scaled, fhash, i32_ty);
                    add.get_operation().insert_at_back(*bb, self.ctx);
                    acc = add.get_result(self.ctx);
                }

                stack.push(acc);
            }
            RecordMethodKind::Equals => {
                let other_val = pop(stack, "record equals")?;
                let this_val = pop(stack, "record equals")?;
                let i32_ty = self.i32_ty();
                let i64_ty = self.i64_ty();

                let true_bb = BasicBlock::new(self.ctx, None, vec![]);
                let false_bb = BasicBlock::new(self.ctx, None, vec![]);
                let join_bb = BasicBlock::new(self.ctx, None, vec![i32_ty]);
                true_bb.insert_at_back(self.func_region, self.ctx);
                false_bb.insert_at_back(self.func_region, self.ctx);
                join_bb.insert_at_back(self.func_region, self.ctx);

                let k1 = JavaConstIntOp::new(self.ctx, 1);
                k1.get_operation().insert_at_back(true_bb, self.ctx);
                let br_t = JavaBrOp::new(self.ctx, join_bb, vec![k1.get_result(self.ctx)]);
                br_t.get_operation().insert_at_back(true_bb, self.ctx);

                let k0 = JavaConstIntOp::new(self.ctx, 0);
                k0.get_operation().insert_at_back(false_bb, self.ctx);
                let br_f = JavaBrOp::new(self.ctx, join_bb, vec![k0.get_result(self.ctx)]);
                br_f.get_operation().insert_at_back(false_bb, self.ctx);

                let check_inst_bb = BasicBlock::new(self.ctx, None, vec![]);
                check_inst_bb.insert_at_back(self.func_region, self.ctx);
                let same_obj = JavaRefCmpOp::new(self.ctx, JavaCmpPred::Eq, this_val, other_val);
                same_obj.get_operation().insert_at_back(*bb, self.ctx);
                let cbr_same = JavaCondBrOp::new(
                    self.ctx,
                    same_obj.get_result(self.ctx),
                    true_bb,
                    vec![],
                    check_inst_bb,
                    vec![],
                );
                cbr_same.get_operation().insert_at_back(*bb, self.ctx);

                let fields_bb = BasicBlock::new(self.ctx, None, vec![]);
                fields_bb.insert_at_back(self.func_region, self.ctx);
                let inst = JavaInstanceOfOp::new(self.ctx, other_val, record_class);
                inst.get_operation().insert_at_back(check_inst_bb, self.ctx);
                let cbr_inst = JavaCondBrOp::new(
                    self.ctx,
                    inst.get_result(self.ctx),
                    fields_bb,
                    vec![],
                    false_bb,
                    vec![],
                );
                cbr_inst
                    .get_operation()
                    .insert_at_back(check_inst_bb, self.ctx);

                let mut cur = fields_bb;
                if !fields.is_empty() {
                    let cast = JavaCheckCastOp::new(self.ctx, other_val, record_class);
                    cast.get_operation().insert_at_back(cur, self.ctx);
                    let other_cast = cast.get_result(self.ctx);

                    for field in fields {
                        let field_ty = jvm_type_to_pliron(self.ctx, &field.jvm_type);
                        let get_a = JavaGetFieldOp::new(
                            self.ctx,
                            this_val,
                            record_class,
                            field.name.as_str(),
                            field.descriptor.as_str(),
                            field_ty,
                        );
                        get_a.get_operation().insert_at_back(cur, self.ctx);
                        let a = get_a.get_result(self.ctx);

                        let get_b = JavaGetFieldOp::new(
                            self.ctx,
                            other_cast,
                            record_class,
                            field.name.as_str(),
                            field.descriptor.as_str(),
                            field_ty,
                        );
                        get_b.get_operation().insert_at_back(cur, self.ctx);
                        let b = get_b.get_result(self.ctx);

                        let next_bb = BasicBlock::new(self.ctx, None, vec![]);
                        next_bb.insert_at_back(self.func_region, self.ctx);

                        match &field.jvm_type {
                            JvmType::Boolean
                            | JvmType::Byte
                            | JvmType::Char
                            | JvmType::Short
                            | JvmType::Int => {
                                let eq = JavaICmpOp::new(self.ctx, JavaCmpPred::Eq, a, b);
                                eq.get_operation().insert_at_back(cur, self.ctx);
                                let cbr = JavaCondBrOp::new(
                                    self.ctx,
                                    eq.get_result(self.ctx),
                                    next_bb,
                                    vec![],
                                    false_bb,
                                    vec![],
                                );
                                cbr.get_operation().insert_at_back(cur, self.ctx);
                            }
                            JvmType::Long => {
                                let cmp =
                                    JavaBinOp::new(self.ctx, JavaBinOpKind::Lcmp, a, b, i32_ty);
                                cmp.get_operation().insert_at_back(cur, self.ctx);
                                let z = JavaConstIntOp::new(self.ctx, 0);
                                z.get_operation().insert_at_back(cur, self.ctx);
                                let eq = JavaICmpOp::new(
                                    self.ctx,
                                    JavaCmpPred::Eq,
                                    cmp.get_result(self.ctx),
                                    z.get_result(self.ctx),
                                );
                                eq.get_operation().insert_at_back(cur, self.ctx);
                                let cbr = JavaCondBrOp::new(
                                    self.ctx,
                                    eq.get_result(self.ctx),
                                    next_bb,
                                    vec![],
                                    false_bb,
                                    vec![],
                                );
                                cbr.get_operation().insert_at_back(cur, self.ctx);
                            }
                            JvmType::Float => {
                                let ba = JavaInvokeStaticOp::new(
                                    self.ctx,
                                    "java/lang/Float",
                                    "floatToIntBits",
                                    "(F)I",
                                    vec![a],
                                    Some(i32_ty),
                                );
                                ba.get_operation().insert_at_back(cur, self.ctx);
                                let ba_val = ba.get_operation().deref(self.ctx).get_result(0);
                                let bb_op = JavaInvokeStaticOp::new(
                                    self.ctx,
                                    "java/lang/Float",
                                    "floatToIntBits",
                                    "(F)I",
                                    vec![b],
                                    Some(i32_ty),
                                );
                                bb_op.get_operation().insert_at_back(cur, self.ctx);
                                let bb_val = bb_op.get_operation().deref(self.ctx).get_result(0);
                                let eq = JavaICmpOp::new(self.ctx, JavaCmpPred::Eq, ba_val, bb_val);
                                eq.get_operation().insert_at_back(cur, self.ctx);
                                let cbr = JavaCondBrOp::new(
                                    self.ctx,
                                    eq.get_result(self.ctx),
                                    next_bb,
                                    vec![],
                                    false_bb,
                                    vec![],
                                );
                                cbr.get_operation().insert_at_back(cur, self.ctx);
                            }
                            JvmType::Double => {
                                let ba = JavaInvokeStaticOp::new(
                                    self.ctx,
                                    "java/lang/Double",
                                    "doubleToLongBits",
                                    "(D)J",
                                    vec![a],
                                    Some(i64_ty),
                                );
                                ba.get_operation().insert_at_back(cur, self.ctx);
                                let ba_val = ba.get_operation().deref(self.ctx).get_result(0);
                                let bb_op = JavaInvokeStaticOp::new(
                                    self.ctx,
                                    "java/lang/Double",
                                    "doubleToLongBits",
                                    "(D)J",
                                    vec![b],
                                    Some(i64_ty),
                                );
                                bb_op.get_operation().insert_at_back(cur, self.ctx);
                                let bb_val = bb_op.get_operation().deref(self.ctx).get_result(0);
                                let cmp = JavaBinOp::new(
                                    self.ctx,
                                    JavaBinOpKind::Lcmp,
                                    ba_val,
                                    bb_val,
                                    i32_ty,
                                );
                                cmp.get_operation().insert_at_back(cur, self.ctx);
                                let z = JavaConstIntOp::new(self.ctx, 0);
                                z.get_operation().insert_at_back(cur, self.ctx);
                                let eq = JavaICmpOp::new(
                                    self.ctx,
                                    JavaCmpPred::Eq,
                                    cmp.get_result(self.ctx),
                                    z.get_result(self.ctx),
                                );
                                eq.get_operation().insert_at_back(cur, self.ctx);
                                let cbr = JavaCondBrOp::new(
                                    self.ctx,
                                    eq.get_result(self.ctx),
                                    next_bb,
                                    vec![],
                                    false_bb,
                                    vec![],
                                );
                                cbr.get_operation().insert_at_back(cur, self.ctx);
                            }
                            JvmType::Reference(_) => {
                                let check_a_null_bb = BasicBlock::new(self.ctx, None, vec![]);
                                let call_eq_bb = BasicBlock::new(self.ctx, None, vec![]);
                                check_a_null_bb.insert_at_back(self.func_region, self.ctx);
                                call_eq_bb.insert_at_back(self.func_region, self.ctx);

                                let same_ref = JavaRefCmpOp::new(self.ctx, JavaCmpPred::Eq, a, b);
                                same_ref.get_operation().insert_at_back(cur, self.ctx);
                                let cbr_ref = JavaCondBrOp::new(
                                    self.ctx,
                                    same_ref.get_result(self.ctx),
                                    next_bb,
                                    vec![],
                                    check_a_null_bb,
                                    vec![],
                                );
                                cbr_ref.get_operation().insert_at_back(cur, self.ctx);

                                let null_op = JavaConstNullOp::new(self.ctx);
                                null_op
                                    .get_operation()
                                    .insert_at_back(check_a_null_bb, self.ctx);
                                let a_null = JavaRefCmpOp::new(
                                    self.ctx,
                                    JavaCmpPred::Eq,
                                    a,
                                    null_op.get_result(self.ctx),
                                );
                                a_null
                                    .get_operation()
                                    .insert_at_back(check_a_null_bb, self.ctx);
                                let cbr_null = JavaCondBrOp::new(
                                    self.ctx,
                                    a_null.get_result(self.ctx),
                                    false_bb,
                                    vec![],
                                    call_eq_bb,
                                    vec![],
                                );
                                cbr_null
                                    .get_operation()
                                    .insert_at_back(check_a_null_bb, self.ctx);

                                let mut call_cur = call_eq_bb;
                                let eq_call = JavaInvokeVirtualOp::new(
                                    self.ctx,
                                    "java/lang/Object",
                                    "equals",
                                    "(Ljava/lang/Object;)Z",
                                    vec![a, b],
                                    Some(i32_ty),
                                );
                                eq_call.get_operation().insert_at_back(call_cur, self.ctx);
                                let eq_res = eq_call.get_operation().deref(self.ctx).get_result(0);
                                self.emit_exception_check_if_guarded(&mut call_cur, pc)?;
                                let cbr_eq = JavaCondBrOp::new(
                                    self.ctx,
                                    eq_res,
                                    next_bb,
                                    vec![],
                                    false_bb,
                                    vec![],
                                );
                                cbr_eq.get_operation().insert_at_back(call_cur, self.ctx);
                            }
                        }

                        cur = next_bb;
                    }
                }

                let br_all = JavaBrOp::new(self.ctx, true_bb, vec![]);
                br_all.get_operation().insert_at_back(cur, self.ctx);

                *bb = join_bb;
                stack.push(join_bb.deref(self.ctx).get_argument(0));
            }
        }
        Ok(())
    }

    fn emit_i64_hash(&mut self, bb: Ptr<BasicBlock>, val: Value) -> Value {
        let i32_ty = self.i32_ty();
        let i64_ty = self.i64_ty();
        let k32 = JavaConstIntOp::new(self.ctx, 32);
        k32.get_operation().insert_at_back(bb, self.ctx);
        let shifted = JavaBinOp::new(
            self.ctx,
            JavaBinOpKind::Ushr,
            val,
            k32.get_result(self.ctx),
            i64_ty,
        );
        shifted.get_operation().insert_at_back(bb, self.ctx);
        let xored = JavaBinOp::new(
            self.ctx,
            JavaBinOpKind::Xor,
            val,
            shifted.get_result(self.ctx),
            i64_ty,
        );
        xored.get_operation().insert_at_back(bb, self.ctx);
        let reduced = JavaUnaryOp::new(
            self.ctx,
            JavaUnaryOpKind::L2i,
            xored.get_result(self.ctx),
            i32_ty,
        );
        reduced.get_operation().insert_at_back(bb, self.ctx);
        reduced.get_result(self.ctx)
    }

    /// Calls `Objects.checkIndex(restart, labels + 1)`, which throws the
    /// `IndexOutOfBoundsException` of a restart index outside `0..=labels`.
    fn emit_restart_check(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        restart: Value,
        labels: usize,
        pc: usize,
    ) -> Result<(), FrontendError> {
        let i32_ty = self.i32_ty();
        let bound = JavaConstIntOp::new(
            self.ctx,
            i32::try_from(labels + 1).expect("a switch has fewer than i32::MAX labels"),
        );
        bound.get_operation().insert_at_back(*bb, self.ctx);
        let check = JavaInvokeStaticOp::new(
            self.ctx,
            "java/util/Objects",
            "checkIndex",
            "(II)I",
            vec![restart, bound.get_result(self.ctx)],
            Some(i32_ty),
        );
        check.get_operation().insert_at_back(*bb, self.ctx);
        self.emit_exception_check_if_guarded(bb, pc)
    }

    fn lift_type_switch(
        &mut self,
        bb: &mut Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        selector_type: &JvmType,
        labels: &[SwitchLabel],
        kind: SwitchKind,
    ) -> Result<(), FrontendError> {
        let restart_idx = pop(stack, "typeSwitch restartIndex")?;
        let selector = pop(stack, "typeSwitch selector")?;
        let i32_ty = self.i32_ty();
        let is_ref_selector = matches!(selector_type, JvmType::Reference(_));

        // The restart index must lie in `0..=labels.len()` (SwitchBootstraps), and a `typeSwitch`
        // checks it before it looks at the selector.
        if kind == SwitchKind::Type {
            self.emit_restart_check(bb, restart_idx, labels.len(), pc)?;
        }

        let join_bb = BasicBlock::new(self.ctx, None, vec![i32_ty]);
        let mut cur = BasicBlock::new(self.ctx, None, vec![]);
        join_bb.insert_at_back(self.func_region, self.ctx);
        cur.insert_at_back(self.func_region, self.ctx);

        if is_ref_selector {
            let null_bb = BasicBlock::new(self.ctx, None, vec![]);
            null_bb.insert_at_back(self.func_region, self.ctx);

            let null_op = JavaConstNullOp::new(self.ctx);
            null_op.get_operation().insert_at_back(*bb, self.ctx);
            let is_null = JavaRefCmpOp::new(
                self.ctx,
                JavaCmpPred::Eq,
                selector,
                null_op.get_result(self.ctx),
            );
            is_null.get_operation().insert_at_back(*bb, self.ctx);
            let cbr_null = JavaCondBrOp::new(
                self.ctx,
                is_null.get_result(self.ctx),
                null_bb,
                vec![],
                cur,
                vec![],
            );
            cbr_null.get_operation().insert_at_back(*bb, self.ctx);

            let km1 = JavaConstIntOp::new(self.ctx, -1);
            km1.get_operation().insert_at_back(null_bb, self.ctx);
            let br_null = JavaBrOp::new(self.ctx, join_bb, vec![km1.get_result(self.ctx)]);
            br_null.get_operation().insert_at_back(null_bb, self.ctx);
        } else {
            let br_start = JavaBrOp::new(self.ctx, cur, vec![]);
            br_start.get_operation().insert_at_back(*bb, self.ctx);
        }
        if kind == SwitchKind::Enum {
            self.emit_restart_check(&mut cur, restart_idx, labels.len(), pc)?;
        }

        for (i, label) in labels.iter().enumerate() {
            let idx_i32 = i32::try_from(i).expect("typeSwitch label index fits in i32");
            let test_bb = BasicBlock::new(self.ctx, None, vec![]);
            let match_bb = BasicBlock::new(self.ctx, None, vec![]);
            let next_bb = BasicBlock::new(self.ctx, None, vec![]);
            test_bb.insert_at_back(self.func_region, self.ctx);
            match_bb.insert_at_back(self.func_region, self.ctx);
            next_bb.insert_at_back(self.func_region, self.ctx);

            let k_idx = JavaConstIntOp::new(self.ctx, idx_i32);
            k_idx.get_operation().insert_at_back(match_bb, self.ctx);
            let br_match = JavaBrOp::new(self.ctx, join_bb, vec![k_idx.get_result(self.ctx)]);
            br_match.get_operation().insert_at_back(match_bb, self.ctx);

            let k_restart = JavaConstIntOp::new(self.ctx, idx_i32);
            k_restart.get_operation().insert_at_back(cur, self.ctx);
            let active = JavaICmpOp::new(
                self.ctx,
                JavaCmpPred::Le,
                restart_idx,
                k_restart.get_result(self.ctx),
            );
            active.get_operation().insert_at_back(cur, self.ctx);
            let cbr_active = JavaCondBrOp::new(
                self.ctx,
                active.get_result(self.ctx),
                test_bb,
                vec![],
                next_bb,
                vec![],
            );
            cbr_active.get_operation().insert_at_back(cur, self.ctx);

            match label {
                SwitchLabel::Class(cls) => {
                    if is_ref_selector {
                        self.report_absent_type(cls, pc);
                        let inst = JavaInstanceOfOp::new(self.ctx, selector, cls.as_str());
                        inst.get_operation().insert_at_back(test_bb, self.ctx);
                        let cbr = JavaCondBrOp::new(
                            self.ctx,
                            inst.get_result(self.ctx),
                            match_bb,
                            vec![],
                            next_bb,
                            vec![],
                        );
                        cbr.get_operation().insert_at_back(test_bb, self.ctx);
                    } else {
                        let br = JavaBrOp::new(self.ctx, next_bb, vec![]);
                        br.get_operation().insert_at_back(test_bb, self.ctx);
                    }
                }
                SwitchLabel::PrimitiveClass(prim_desc) => {
                    if !is_ref_selector {
                        let matches = jvm_type_descriptor(selector_type) == *prim_desc;
                        let target = if matches { match_bb } else { next_bb };
                        let br = JavaBrOp::new(self.ctx, target, vec![]);
                        br.get_operation().insert_at_back(test_bb, self.ctx);
                    } else if let Some(wrapper) = primitive_wrapper_class(prim_desc) {
                        let inst = JavaInstanceOfOp::new(self.ctx, selector, wrapper);
                        inst.get_operation().insert_at_back(test_bb, self.ctx);
                        let cbr = JavaCondBrOp::new(
                            self.ctx,
                            inst.get_result(self.ctx),
                            match_bb,
                            vec![],
                            next_bb,
                            vec![],
                        );
                        cbr.get_operation().insert_at_back(test_bb, self.ctx);
                    } else {
                        let br = JavaBrOp::new(self.ctx, next_bb, vec![]);
                        br.get_operation().insert_at_back(test_bb, self.ctx);
                    }
                }
                SwitchLabel::Str(s) => {
                    let str_eq_bb = BasicBlock::new(self.ctx, None, vec![]);
                    str_eq_bb.insert_at_back(self.func_region, self.ctx);
                    let is_str = JavaInstanceOfOp::new(self.ctx, selector, "java/lang/String");
                    is_str.get_operation().insert_at_back(test_bb, self.ctx);
                    let cbr_str = JavaCondBrOp::new(
                        self.ctx,
                        is_str.get_result(self.ctx),
                        str_eq_bb,
                        vec![],
                        next_bb,
                        vec![],
                    );
                    cbr_str.get_operation().insert_at_back(test_bb, self.ctx);

                    let mut eq_cur = str_eq_bb;
                    let lit = JavaConstStringOp::new(self.ctx, s.clone());
                    lit.get_operation().insert_at_back(eq_cur, self.ctx);
                    let eq = JavaInvokeVirtualOp::new(
                        self.ctx,
                        "java/lang/String",
                        "equals",
                        "(Ljava/lang/Object;)Z",
                        vec![lit.get_result(self.ctx), selector],
                        Some(i32_ty),
                    );
                    eq.get_operation().insert_at_back(eq_cur, self.ctx);
                    let eq_res = eq.get_operation().deref(self.ctx).get_result(0);
                    self.emit_exception_check_if_guarded(&mut eq_cur, pc)?;
                    let cbr_eq =
                        JavaCondBrOp::new(self.ctx, eq_res, match_bb, vec![], next_bb, vec![]);
                    cbr_eq.get_operation().insert_at_back(eq_cur, self.ctx);
                }
                SwitchLabel::EnumConstant { class, name } => {
                    self.check_enum_label(class, name, pc)?;
                    // The JVM matches the label through the enum's constant table, and only for
                    // an instance of the enum, so the read follows the instance test.
                    let const_bb = BasicBlock::new(self.ctx, None, vec![]);
                    const_bb.insert_at_back(self.func_region, self.ctx);
                    let is_enum = JavaInstanceOfOp::new(self.ctx, selector, class.as_str());
                    is_enum.get_operation().insert_at_back(test_bb, self.ctx);
                    let cbr_enum = JavaCondBrOp::new(
                        self.ctx,
                        is_enum.get_result(self.ctx),
                        const_bb,
                        vec![],
                        next_bb,
                        vec![],
                    );
                    cbr_enum.get_operation().insert_at_back(test_bb, self.ctx);

                    let mut const_cur = const_bb;
                    let constant = JavaEnumLabelOp::new(self.ctx, class.as_str(), name.as_str());
                    constant.get_operation().insert_at_back(const_cur, self.ctx);
                    self.emit_exception_check_if_guarded(&mut const_cur, pc)?;
                    let same = JavaRefCmpOp::new(
                        self.ctx,
                        JavaCmpPred::Eq,
                        selector,
                        constant.get_result(self.ctx),
                    );
                    same.get_operation().insert_at_back(const_cur, self.ctx);
                    let cbr_same = JavaCondBrOp::new(
                        self.ctx,
                        same.get_result(self.ctx),
                        match_bb,
                        vec![],
                        next_bb,
                        vec![],
                    );
                    cbr_same.get_operation().insert_at_back(const_cur, self.ctx);
                }
                SwitchLabel::Int(val) => {
                    if !is_ref_selector {
                        let k_val = JavaConstIntOp::new(self.ctx, *val);
                        k_val.get_operation().insert_at_back(test_bb, self.ctx);
                        let eq = JavaICmpOp::new(
                            self.ctx,
                            JavaCmpPred::Eq,
                            selector,
                            k_val.get_result(self.ctx),
                        );
                        eq.get_operation().insert_at_back(test_bb, self.ctx);
                        let cbr_eq = JavaCondBrOp::new(
                            self.ctx,
                            eq.get_result(self.ctx),
                            match_bb,
                            vec![],
                            next_bb,
                            vec![],
                        );
                        cbr_eq.get_operation().insert_at_back(test_bb, self.ctx);
                    } else {
                        let (boxed_class, primitive) = int_label_box(selector_type);
                        let int_eq_bb = BasicBlock::new(self.ctx, None, vec![]);
                        int_eq_bb.insert_at_back(self.func_region, self.ctx);
                        let is_boxed = JavaInstanceOfOp::new(self.ctx, selector, boxed_class);
                        is_boxed.get_operation().insert_at_back(test_bb, self.ctx);
                        let cbr_boxed = JavaCondBrOp::new(
                            self.ctx,
                            is_boxed.get_result(self.ctx),
                            int_eq_bb,
                            vec![],
                            next_bb,
                            vec![],
                        );
                        cbr_boxed.get_operation().insert_at_back(test_bb, self.ctx);

                        let mut eq_cur = int_eq_bb;
                        let unboxed_val =
                            emit_unbox(self.ctx, eq_cur, selector, boxed_class, &primitive);
                        self.emit_exception_check_if_guarded(&mut eq_cur, pc)?;
                        let k_val = JavaConstIntOp::new(self.ctx, *val);
                        k_val.get_operation().insert_at_back(eq_cur, self.ctx);
                        let eq = JavaICmpOp::new(
                            self.ctx,
                            JavaCmpPred::Eq,
                            unboxed_val,
                            k_val.get_result(self.ctx),
                        );
                        eq.get_operation().insert_at_back(eq_cur, self.ctx);
                        let cbr_eq = JavaCondBrOp::new(
                            self.ctx,
                            eq.get_result(self.ctx),
                            match_bb,
                            vec![],
                            next_bb,
                            vec![],
                        );
                        cbr_eq.get_operation().insert_at_back(eq_cur, self.ctx);
                    }
                }
            }

            cur = next_bb;
        }

        let k_len = JavaConstIntOp::new(
            self.ctx,
            i32::try_from(labels.len()).expect("typeSwitch labels len fits in i32"),
        );
        k_len.get_operation().insert_at_back(cur, self.ctx);
        let br_def = JavaBrOp::new(self.ctx, join_bb, vec![k_len.get_result(self.ctx)]);
        br_def.get_operation().insert_at_back(cur, self.ctx);

        *bb = join_bb;
        stack.push(join_bb.deref(self.ctx).get_argument(0));
        Ok(())
    }

    fn active_handlers_at(&self, pc: usize) -> Vec<(Option<String>, usize)> {
        self.handlers
            .iter()
            .filter(|h| pc >= h.start_pc && pc < h.end_pc)
            .map(|h| (h.catch_class.clone(), h.handler_pc))
            .collect()
    }

    /// Builds (or reuses from cache) a `java` dialect dispatch block chain for an ordered list
    /// of active JVM exception handlers.
    fn get_or_build_dispatch(
        &mut self,
        active: Vec<(Option<String>, usize)>,
    ) -> Result<Ptr<BasicBlock>, FrontendError> {
        if let Some(&cached) = self.dispatch_cache.get(&active) {
            return Ok(cached);
        }

        let entry_bb = BasicBlock::new(self.ctx, None, vec![]);
        entry_bb.insert_at_back(self.func_region, self.ctx);
        let catch_op = JavaCatchExceptionOp::new(self.ctx);
        catch_op.get_operation().insert_at_back(entry_bb, self.ctx);
        let exc_val = catch_op.get_result(self.ctx);

        let mut cur_bb = entry_bb;
        let mut caught_unconditionally = false;

        for (catch_class, handler_pc) in &active {
            if let Some(cls_name) = catch_class {
                let check = JavaInstanceOfOp::new(self.ctx, exc_val, cls_name.clone());
                check.get_operation().insert_at_back(cur_bb, self.ctx);

                let accept_bb = BasicBlock::new(self.ctx, None, vec![]);
                accept_bb.insert_at_back(self.func_region, self.ctx);
                let clear = JavaClearExceptionOp::new(self.ctx);
                clear.get_operation().insert_at_back(accept_bb, self.ctx);
                let (handler_bb, edge_args) =
                    self.prepare_edge(accept_bb, *handler_pc, &[exc_val])?;
                let br_handler = JavaBrOp::new(self.ctx, handler_bb, edge_args);
                br_handler
                    .get_operation()
                    .insert_at_back(accept_bb, self.ctx);

                let next_bb = BasicBlock::new(self.ctx, None, vec![]);
                next_bb.insert_at_back(self.func_region, self.ctx);

                let cond = JavaCondBrOp::new(
                    self.ctx,
                    check.get_result(self.ctx),
                    accept_bb,
                    vec![],
                    next_bb,
                    vec![],
                );
                cond.get_operation().insert_at_back(cur_bb, self.ctx);
                cur_bb = next_bb;
            } else {
                let clear = JavaClearExceptionOp::new(self.ctx);
                clear.get_operation().insert_at_back(cur_bb, self.ctx);
                let (handler_bb, edge_args) = self.prepare_edge(cur_bb, *handler_pc, &[exc_val])?;
                let br_handler = JavaBrOp::new(self.ctx, handler_bb, edge_args);
                br_handler.get_operation().insert_at_back(cur_bb, self.ctx);
                caught_unconditionally = true;
                break;
            }
        }

        if !caught_unconditionally {
            let unwind = JavaUnwindReturnOp::new(self.ctx);
            unwind.get_operation().insert_at_back(cur_bb, self.ctx);
        }

        self.dispatch_cache.insert(active, entry_bb);
        Ok(entry_bb)
    }

    fn normalize_edge_refs(&mut self, bb: Ptr<BasicBlock>, stack: &[Value]) -> Vec<Value> {
        let obj_ty = self.obj_ref_ty();
        stack
            .iter()
            .map(|&v| {
                let ty = v.get_type(self.ctx);
                if ty != obj_ty && ty.deref(self.ctx).is::<JavaRefType>() {
                    let upcast = JavaUpcastOp::new(self.ctx, v, obj_ty);
                    upcast.get_operation().insert_at_back(bb, self.ctx);
                    let copy = upcast.get_result(self.ctx);
                    self.copy_uninit_state(v, copy);
                    copy
                } else {
                    v
                }
            })
            .collect()
    }

    fn prepare_edge(
        &mut self,
        from_bb: Ptr<BasicBlock>,
        target_pc: usize,
        outgoing_stack: &[Value],
    ) -> Result<(Ptr<BasicBlock>, Vec<Value>), FrontendError> {
        let normalized = self.normalize_edge_refs(from_bb, outgoing_stack);
        let target_bb = self.bb_by_pc[&target_pc];
        if let Some(existing) = self.entry_stacks.get(&target_pc) {
            if existing.len() != normalized.len() {
                return Err(FrontendError::Verification(format!(
                    "operand stack depth mismatch at pc {target_pc}: expected {}, got {}",
                    existing.len(),
                    normalized.len()
                )));
            }
            // JVMS 4.10.1.4 lets an uninitialized value merge only with the same uninitialized
            // value.
            let expected = &self.entry_origins[&target_pc];
            for (first, val) in expected.iter().zip(&normalized) {
                if first.origin != self.uninit_origin(*val).origin {
                    let class = first
                        .class
                        .clone()
                        .or_else(|| self.uninit_origin(*val).class)
                        .unwrap_or_else(|| STRING_CLASS.to_owned());
                    return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                        FindingKind::ObjectUsedBeforeConstructor { class },
                        self.location_for_pc(target_pc),
                    ))));
                }
            }
            for (&arg, &val) in existing.clone().iter().zip(&normalized) {
                self.merge_incoming.entry(arg).or_default().push(val);
            }
            return Ok((target_bb, normalized));
        }

        let origins = normalized.iter().map(|&v| self.uninit_origin(v)).collect();
        self.entry_origins.insert(target_pc, origins);
        let mut arg_vals = Vec::with_capacity(normalized.len());
        for &val in &normalized {
            let ty = val.get_type(self.ctx);
            let idx = BasicBlock::push_argument(target_bb, self.ctx, ty);
            let arg = target_bb.deref(self.ctx).get_argument(idx);
            if let Some(&origin) = self.uninit_strings.get(&val) {
                self.uninit_strings.insert(arg, origin);
            }
            if let Some(origin) = self.uninit_objects.get(&val).cloned() {
                self.uninit_objects.insert(arg, origin);
            }
            self.merge_incoming.insert(arg, vec![val]);
            arg_vals.push(arg);
        }
        self.entry_stacks.insert(target_pc, arg_vals);
        self.worklist.push_back(target_pc);
        Ok((target_bb, normalized))
    }

    fn emit_if_zero(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pred: JavaCmpPred,
        taken_pc: usize,
        fallthrough_pc: usize,
    ) -> Result<(), FrontendError> {
        let lhs = pop(stack, "if_zero")?;
        let zero = JavaConstIntOp::new(self.ctx, 0);
        zero.get_operation().insert_at_back(bb, self.ctx);
        let cmp = JavaICmpOp::new(self.ctx, pred, lhs, zero.get_result(self.ctx));
        cmp.get_operation().insert_at_back(bb, self.ctx);

        let (taken_bb, taken_args) = self.prepare_edge(bb, taken_pc, stack)?;
        let (fall_bb, fall_args) = self.prepare_edge(bb, fallthrough_pc, stack)?;
        let br = JavaCondBrOp::new(
            self.ctx,
            cmp.get_result(self.ctx),
            taken_bb,
            taken_args,
            fall_bb,
            fall_args,
        );
        br.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn emit_if_icmp(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pred: JavaCmpPred,
        taken_pc: usize,
        fallthrough_pc: usize,
    ) -> Result<(), FrontendError> {
        let rhs = pop(stack, "if_icmp")?;
        let lhs = pop(stack, "if_icmp")?;
        let cmp = JavaICmpOp::new(self.ctx, pred, lhs, rhs);
        cmp.get_operation().insert_at_back(bb, self.ctx);

        let (taken_bb, taken_args) = self.prepare_edge(bb, taken_pc, stack)?;
        let (fall_bb, fall_args) = self.prepare_edge(bb, fallthrough_pc, stack)?;
        let br = JavaCondBrOp::new(
            self.ctx,
            cmp.get_result(self.ctx),
            taken_bb,
            taken_args,
            fall_bb,
            fall_args,
        );
        br.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn emit_if_acmp(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pred: JavaCmpPred,
        taken_pc: usize,
        fallthrough_pc: usize,
    ) -> Result<(), FrontendError> {
        let rhs = pop(stack, "if_acmp")?;
        let lhs = pop(stack, "if_acmp")?;
        let cmp = JavaRefCmpOp::new(self.ctx, pred, lhs, rhs);
        cmp.get_operation().insert_at_back(bb, self.ctx);

        let (taken_bb, taken_args) = self.prepare_edge(bb, taken_pc, stack)?;
        let (fall_bb, fall_args) = self.prepare_edge(bb, fallthrough_pc, stack)?;
        let br = JavaCondBrOp::new(
            self.ctx,
            cmp.get_result(self.ctx),
            taken_bb,
            taken_args,
            fall_bb,
            fall_args,
        );
        br.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn emit_if_null(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pred: JavaCmpPred,
        taken_pc: usize,
        fallthrough_pc: usize,
    ) -> Result<(), FrontendError> {
        let lhs = pop(stack, "if_null")?;
        let null_op = JavaConstNullOp::new(self.ctx);
        null_op.get_operation().insert_at_back(bb, self.ctx);
        let cmp = JavaRefCmpOp::new(self.ctx, pred, lhs, null_op.get_result(self.ctx));
        cmp.get_operation().insert_at_back(bb, self.ctx);

        let (taken_bb, taken_args) = self.prepare_edge(bb, taken_pc, stack)?;
        let (fall_bb, fall_args) = self.prepare_edge(bb, fallthrough_pc, stack)?;
        let br = JavaCondBrOp::new(
            self.ctx,
            cmp.get_result(self.ctx),
            taken_bb,
            taken_args,
            fall_bb,
            fall_args,
        );
        br.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn emit_array_get(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: ElemKind,
        result_ty: TypeHandle,
    ) -> Result<(), FrontendError> {
        let idx = pop(stack, "array_get")?;
        let arr = pop(stack, "array_get")?;
        let op = JavaArrayGetOp::new(self.ctx, kind, arr, idx, result_ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
        Ok(())
    }

    /// The element kind of the `bastore` whose operands are on `stack`. The array's type names
    /// it when the value has one (a `new` or a typed parameter), and a value that went through a
    /// local or a join does not.
    fn bastore_kind(&self, stack: &[Value]) -> ElemKind {
        let array = stack
            .len()
            .checked_sub(3)
            .map(|at| stack[at])
            .expect("a bastore has an array, an index and a value on the stack");
        let ty = array.get_type(self.ctx);
        match ty
            .deref(self.ctx)
            .downcast_ref::<JavaRefType>()
            .map(JavaRefType::descriptor)
        {
            Some("[Z") => ElemKind::Boolean,
            Some("[B") => ElemKind::Byte,
            _ => ElemKind::ByteOrBoolean,
        }
    }

    fn emit_array_set(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: ElemKind,
    ) -> Result<(), FrontendError> {
        let val = pop(stack, "array_set")?;
        let idx = pop(stack, "array_set")?;
        let arr = pop(stack, "array_set")?;
        let op = JavaArraySetOp::new(self.ctx, kind, arr, idx, val);
        op.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn emit_same_type_binop(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: JavaBinOpKind,
    ) -> Result<(), FrontendError> {
        let rhs = pop(stack, kind.as_str())?;
        let lhs = pop(stack, kind.as_str())?;
        let ty = lhs.get_type(self.ctx);
        let op = JavaBinOp::new(self.ctx, kind, lhs, rhs, ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
        Ok(())
    }

    fn emit_shift_binop(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: JavaBinOpKind,
    ) -> Result<(), FrontendError> {
        let rhs = pop(stack, kind.as_str())?;
        let lhs = pop(stack, kind.as_str())?;
        let ty = lhs.get_type(self.ctx);
        let op = JavaBinOp::new(self.ctx, kind, lhs, rhs, ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
        Ok(())
    }

    fn emit_i32_binop(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: JavaBinOpKind,
    ) -> Result<(), FrontendError> {
        let rhs = pop(stack, kind.as_str())?;
        let lhs = pop(stack, kind.as_str())?;
        let i32_ty = self.i32_ty();
        let op = JavaBinOp::new(self.ctx, kind, lhs, rhs, i32_ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
        Ok(())
    }

    /// `value`, an `int` on the operand stack, as a value of the narrow type `ty`: the JVM
    /// narrows it where it leaves the operand stack for a return or a field, so `255` returned
    /// from a method declared `byte` is `-1` to the caller (JVMS 6.5, `ireturn` and
    /// `putstatic`). Any other type takes the value as it is.
    fn narrowed_to(&mut self, bb: Ptr<BasicBlock>, value: Value, ty: &JvmType) -> Value {
        let i32_ty = self.i32_ty();
        let kind = match ty {
            JvmType::Byte => JavaUnaryOpKind::I2b,
            JvmType::Char => JavaUnaryOpKind::I2c,
            JvmType::Short => JavaUnaryOpKind::I2s,
            JvmType::Boolean => {
                let one = JavaConstIntOp::new(self.ctx, 1);
                one.get_operation().insert_at_back(bb, self.ctx);
                let masked = JavaBinOp::new(
                    self.ctx,
                    JavaBinOpKind::And,
                    value,
                    one.get_result(self.ctx),
                    i32_ty,
                );
                masked.get_operation().insert_at_back(bb, self.ctx);
                return masked.get_result(self.ctx);
            }
            _ => return value,
        };
        let narrowed = JavaUnaryOp::new(self.ctx, kind, value, i32_ty);
        narrowed.get_operation().insert_at_back(bb, self.ctx);
        narrowed.get_result(self.ctx)
    }

    fn emit_unary(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        kind: JavaUnaryOpKind,
        result_ty: TypeHandle,
    ) -> Result<(), FrontendError> {
        let val = pop(stack, kind.as_str())?;
        let op = JavaUnaryOp::new(self.ctx, kind, val, result_ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
        Ok(())
    }

    fn emit_iinc(&mut self, bb: Ptr<BasicBlock>, slot: u16, delta: i32) {
        let i32_ty = self.i32_ty();
        let load = JavaLocalLoadOp::new(self.ctx, slot, i32_ty);
        load.get_operation().insert_at_back(bb, self.ctx);
        let k = JavaConstIntOp::new(self.ctx, delta);
        k.get_operation().insert_at_back(bb, self.ctx);
        let add = JavaBinOp::new(
            self.ctx,
            JavaBinOpKind::Add,
            load.get_result(self.ctx),
            k.get_result(self.ctx),
            i32_ty,
        );
        add.get_operation().insert_at_back(bb, self.ctx);
        let store = JavaLocalStoreOp::new(self.ctx, slot, add.get_result(self.ctx));
        store.get_operation().insert_at_back(bb, self.ctx);
    }

    fn lift_ldc(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        index: u16,
    ) -> Result<(), FrontendError> {
        match self.cp.get(index) {
            Some(Constant::Integer(v)) => {
                self.push_i32(bb, stack, *v);
                Ok(())
            }
            Some(Constant::Long(v)) => {
                self.push_i64(bb, stack, *v);
                Ok(())
            }
            Some(Constant::Float(v)) => {
                self.push_f32(bb, stack, *v);
                Ok(())
            }
            Some(Constant::Double(v)) => {
                self.push_f64(bb, stack, *v);
                Ok(())
            }
            Some(Constant::String(_)) => {
                let units = self.cp.try_get_string(index)?.to_utf16()?;
                let op = JavaConstStringOp::new(self.ctx, units);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(())
            }
            Some(Constant::Class(_)) => {
                let cls_name = &*self.cp.try_get_class(index)?.to_str_lossy();
                let op = JavaConstClassOp::new(self.ctx, cls_name);
                op.get_operation().insert_at_back(bb, self.ctx);
                stack.push(op.get_result(self.ctx));
                Ok(())
            }
            Some(Constant::Dynamic {
                bootstrap_method_attr_index,
                ..
            }) => {
                let (owner, name, descriptor) =
                    resolve_dynamic_bootstrap(self.cf, *bootstrap_method_attr_index)?;
                Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                    FindingKind::UnsupportedBootstrap {
                        owner,
                        name,
                        descriptor,
                    },
                    self.location_for_pc(pc),
                ))))
            }
            other => Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::UnsupportedConstant {
                    kind: ConstantKind::from_constant(other),
                },
                self.location_for_pc(pc),
            )))),
        }
    }

    /// Whether an `invokespecial` on `receiver` cannot see null: it is `this`, or an object
    /// whose constructor this call runs. Any other receiver is checked, because a class file
    /// below version 55 calls a private method of another instance with `invokespecial`.
    fn receiver_needs_no_check(&self, receiver: Value) -> bool {
        if self.uninit_objects.contains_key(&receiver) {
            return true;
        }
        self.this_is_local_zero
            && receiver
                .defining_op()
                .and_then(|def| Operation::get_op::<JavaLocalLoadOp>(def, self.ctx))
                .is_some_and(|load| load.slot(self.ctx) == 0)
    }

    fn load_local(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        slot: u16,
        ty: TypeHandle,
    ) {
        let op = JavaLocalLoadOp::new(self.ctx, slot, ty);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
    }

    fn store_local(
        &mut self,
        bb: Ptr<BasicBlock>,
        stack: &mut Vec<Value>,
        pc: usize,
        slot: u16,
    ) -> Result<(), FrontendError> {
        let val = pop(stack, "store_local")?;
        if self.uninit_strings.contains_key(&val) {
            return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::StringConstructionThroughLocal,
                self.location_for_pc(pc),
            ))));
        }
        let op = JavaLocalStoreOp::new(self.ctx, slot, val);
        op.get_operation().insert_at_back(bb, self.ctx);
        Ok(())
    }

    fn push_i32(&mut self, bb: Ptr<BasicBlock>, stack: &mut Vec<Value>, value: i32) {
        let op = JavaConstIntOp::new(self.ctx, value);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
    }

    fn push_i64(&mut self, bb: Ptr<BasicBlock>, stack: &mut Vec<Value>, value: i64) {
        let op = JavaConstLongOp::new(self.ctx, value);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
    }

    fn push_f32(&mut self, bb: Ptr<BasicBlock>, stack: &mut Vec<Value>, value: f32) {
        let op = JavaConstFloatOp::new(self.ctx, value);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
    }

    fn push_f64(&mut self, bb: Ptr<BasicBlock>, stack: &mut Vec<Value>, value: f64) {
        let op = JavaConstDoubleOp::new(self.ctx, value);
        op.get_operation().insert_at_back(bb, self.ctx);
        stack.push(op.get_result(self.ctx));
    }

    fn is_cat2(&self, value: Value) -> bool {
        let ty = value.get_type(self.ctx);
        ty == self.i64_ty() || ty == self.f64_ty()
    }

    fn i32_ty(&self) -> TypeHandle {
        IntegerType::get(self.ctx, 32, Signedness::Signed).into()
    }

    fn i64_ty(&self) -> TypeHandle {
        IntegerType::get(self.ctx, 64, Signedness::Signed).into()
    }

    fn f32_ty(&self) -> TypeHandle {
        FP32Type::get(self.ctx).into()
    }

    fn f64_ty(&self) -> TypeHandle {
        FP64Type::get(self.ctx).into()
    }

    fn obj_ref_ty(&self) -> TypeHandle {
        JavaRefType::get(self.ctx, "java/lang/Object".to_owned()).into()
    }

    fn string_ref_ty(&self) -> TypeHandle {
        JavaRefType::get(self.ctx, "java/lang/String".to_owned()).into()
    }
}

/// Whether `name descriptor` names a `final` instance method of `Object`.
fn is_final_object_method(name: &str, descriptor: &str) -> bool {
    matches!(
        (name, descriptor),
        ("getClass", "()Ljava/lang/Class;")
            | ("wait", "()V" | "(J)V" | "(JI)V")
            | ("notify" | "notifyAll", "()V")
    )
}

/// The descriptor letter of the primitive type whose `Class` object `owner.TYPE` holds.
fn primitive_type_of_wrapper(owner: &str) -> Option<char> {
    Some(match owner {
        "java/lang/Boolean" => 'Z',
        "java/lang/Byte" => 'B',
        "java/lang/Character" => 'C',
        "java/lang/Short" => 'S',
        "java/lang/Integer" => 'I',
        "java/lang/Long" => 'J',
        "java/lang/Float" => 'F',
        "java/lang/Double" => 'D',
        "java/lang/Void" => 'V',
        _ => return None,
    })
}

/// The box that an `int` label of a `typeSwitch` is compared with, and what it holds. `javac` gives
/// the constants of a switch on a `Character`, a `Byte` and a `Short` as `int` labels too.
fn int_label_box(selector: &JvmType) -> (&'static str, JvmType) {
    let JvmType::Reference(class) = selector else {
        panic!("{selector:?} is not a box");
    };
    match class.as_str() {
        "java/lang/Character" => ("java/lang/Character", JvmType::Char),
        "java/lang/Byte" => ("java/lang/Byte", JvmType::Byte),
        "java/lang/Short" => ("java/lang/Short", JvmType::Short),
        _ => ("java/lang/Integer", JvmType::Int),
    }
}

fn primitive_wrapper_class(prim_desc: &str) -> Option<&'static str> {
    match prim_desc {
        "I" => Some("java/lang/Integer"),
        "J" => Some("java/lang/Long"),
        "Z" => Some("java/lang/Boolean"),
        "F" => Some("java/lang/Float"),
        "D" => Some("java/lang/Double"),
        _ => None,
    }
}

fn pop(stack: &mut Vec<Value>, op_name: &str) -> Result<Value, FrontendError> {
    stack
        .pop()
        .ok_or_else(|| FrontendError::StackUnderflow(op_name.to_owned()))
}

pub(crate) fn make_ident(raw: &str) -> Identifier {
    let mut sanitized = String::with_capacity(raw.len() + 1);
    for (idx, c) in raw.chars().enumerate() {
        let valid = c.is_ascii_alphanumeric() || c == '_';
        if idx == 0 && c.is_ascii_digit() {
            sanitized.push('_');
        }
        sanitized.push(if valid { c } else { '_' });
    }
    if sanitized.is_empty() {
        sanitized.push('_');
    }
    sanitized
        .try_into()
        .expect("sanitized ASCII identifier must be valid")
}

#[cfg(test)]
mod tests {
    use super::*;
    use pliron::{
        builtin::op_interfaces::SymbolOpInterface, linked_list::ContainsLinkedList,
        operation::Operation,
    };
    use ristretto_classfile::{ClassAccessFlags, attributes::ExceptionTableEntry};

    struct TestClassBuilder {
        cp: ConstantPool<'static>,
        this_class: u16,
        super_class: u16,
        code_attr_name: u16,
        methods: Vec<Method>,
    }

    impl TestClassBuilder {
        fn new(class_name: &str) -> Self {
            let mut cp = ConstantPool::default();
            let this_class = cp.add_class(class_name).unwrap();
            let super_class = cp.add_class("java/lang/Object").unwrap();
            let code_attr_name = cp.add_utf8("Code").unwrap();
            Self {
                cp,
                this_class,
                super_class,
                code_attr_name,
                methods: Vec::new(),
            }
        }

        fn add_static_method(
            &mut self,
            name: &str,
            descriptor: &str,
            code: Vec<Instruction>,
            exception_table: Vec<ExceptionTableEntry>,
        ) {
            let name_index = self.cp.add_utf8(name).unwrap();
            let descriptor_index = self.cp.add_utf8(descriptor).unwrap();
            self.methods.push(Method {
                access_flags: MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                name_index,
                descriptor_index,
                attributes: vec![Attribute::Code {
                    name_index: self.code_attr_name,
                    max_stack: 8,
                    max_locals: 8,
                    code,
                    exception_table,
                    attributes: Vec::new(),
                }],
            });
        }

        /// Adds a public constructor with `descriptor` that only calls `Object.<init>`.
        fn add_constructor(&mut self, descriptor: &str) {
            let object_init = self
                .cp
                .add_method_ref(self.super_class, "<init>", "()V")
                .unwrap();
            let name_index = self.cp.add_utf8("<init>").unwrap();
            let descriptor_index = self.cp.add_utf8(descriptor).unwrap();
            self.methods.push(Method {
                access_flags: MethodAccessFlags::PUBLIC,
                name_index,
                descriptor_index,
                attributes: vec![Attribute::Code {
                    name_index: self.code_attr_name,
                    max_stack: 8,
                    max_locals: 8,
                    code: vec![
                        Instruction::Aload_0,
                        Instruction::Invokespecial(object_init),
                        Instruction::Return,
                    ],
                    exception_table: Vec::new(),
                    attributes: Vec::new(),
                }],
            });
        }

        fn add_empty_main(&mut self) {
            self.add_static_method(
                "main",
                "([Ljava/lang/String;)V",
                vec![Instruction::Return],
                Vec::new(),
            );
        }

        fn build(self) -> ClassFile<'static> {
            ClassFile {
                constant_pool: self.cp,
                access_flags: ClassAccessFlags::PUBLIC | ClassAccessFlags::SUPER,
                this_class: self.this_class,
                super_class: self.super_class,
                methods: self.methods,
                ..ClassFile::default()
            }
        }
    }

    fn find_func(
        ctx: &Context,
        module: ModuleOp,
        class_name: &str,
        name: &str,
        desc: &str,
    ) -> FuncOp {
        let target = mangle_method_symbol(class_name, name, desc);
        module
            .get_body(ctx, 0)
            .deref(ctx)
            .iter(ctx)
            .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
            .find(|f| f.get_symbol_name(ctx).to_string() == target)
            .unwrap_or_else(|| panic!("missing lifted function {target}"))
    }

    #[test]
    fn releasing_class_files_keeps_lifted_ir_and_concrete_method_membership() {
        let mut builder = TestClassBuilder::new("Released");
        builder.add_empty_main();
        let ctx = &mut Context::new();
        let mut program =
            lift_program_for_check(ctx, vec![builder.build()], KnownFacts::default()).unwrap();
        let before = program.catalog(|_| true).unwrap();
        assert_eq!(before.len(), 1);
        program.release_class_files();
        assert_eq!(program.catalog(|_| true).unwrap(), before);
        assert!(program.bodies.class_files.is_none());
        assert!(program.concrete_methods().contains(&mangle_method_symbol(
            "Released",
            "main",
            "([Ljava/lang/String;)V"
        )));
        verify_op(&program.module, ctx).unwrap();
    }

    #[test]
    fn catalog_keeps_input_symbols_and_omits_metadata_helpers() {
        let mut builder = TestClassBuilder::new("Catalog");
        builder.add_empty_main();
        let ctx = &mut Context::new();
        let mut program =
            lift_program_for_check(ctx, vec![builder.build()], KnownFacts::default()).unwrap();
        let declared: Vec<_> = input_methods(&program.bodies)
            .unwrap()
            .into_iter()
            .map(|(name, methods)| {
                (
                    name,
                    methods.into_iter().map(|m| m.symbol).collect::<Vec<_>>(),
                )
            })
            .collect();
        let index = program.metadata.class_index["Catalog"];
        let methods = &mut program.metadata.classes[index].methods;
        methods[0].symbol = "runtime_main".to_owned();
        let mut helper = methods[0].clone();
        helper.name = "helper".to_owned();
        helper.symbol = "generated_helper".to_owned();
        methods.push(helper);
        program.release_class_files();
        let catalog: Vec<_> = program
            .catalog(|_| true)
            .unwrap()
            .into_iter()
            .map(|class| {
                (
                    class.name,
                    class
                        .methods
                        .into_iter()
                        .map(|m| m.symbol)
                        .collect::<Vec<_>>(),
                )
            })
            .collect();
        assert_eq!(catalog, declared);
    }

    #[test]
    fn catalog_matches_the_input_table_with_duplicate_and_native_declarations() {
        let mut builder = TestClassBuilder::new("CatalogDuplicates");
        builder.add_empty_main();
        builder.methods.push(builder.methods[0].clone());
        let mut native = builder.methods[0].clone();
        native.access_flags |= MethodAccessFlags::NATIVE;
        native.attributes.clear();
        builder.methods.push(native);
        let ctx = &mut Context::new();
        let mut program = load_program(
            ctx,
            None,
            vec![builder.build()],
            KnownFacts::default(),
            None,
        )
        .unwrap();
        let symbol = mangle_method_symbol("CatalogDuplicates", "main", "([Ljava/lang/String;)V");
        {
            let (_, mut lifter) = program.body_lifter();
            lifter.lift(ctx, &symbol).unwrap();
        }
        program.finish_lifting(ctx).unwrap();
        let declared: Vec<_> = input_methods(&program.bodies)
            .unwrap()
            .into_iter()
            .flat_map(|(_, methods)| methods.into_iter().map(|m| m.symbol))
            .collect();
        program.release_class_files();
        let catalog: Vec<_> = program
            .catalog(|_| true)
            .unwrap()
            .into_iter()
            .flat_map(|class| class.methods.into_iter().map(|m| m.symbol))
            .collect();
        assert_eq!(catalog, declared);
    }

    #[test]
    #[should_panic(expected = "class files remain available while lifting")]
    fn inspecting_bytecode_after_class_files_are_released_panics() {
        let mut builder = TestClassBuilder::new("Released");
        builder.add_empty_main();
        let ctx = &mut Context::new();
        let mut program =
            lift_program_for_check(ctx, vec![builder.build()], KnownFacts::default()).unwrap();
        program.release_class_files();
        let _ = program.declared_catch_handlers(&mangle_method_symbol(
            "Released",
            "main",
            "([Ljava/lang/String;)V",
        ));
    }

    #[test]
    fn lifts_stack_ops_branches_and_block_arg_merges() {
        let mut builder = TestClassBuilder::new("BranchTest");
        builder.add_empty_main();
        // pc 0, byte 0:  iload_0
        // pc 1, byte 1:  ifeq +9 (byte 10, pc 6)
        // pc 2, byte 4:  iconst_3
        // pc 3, byte 5:  dup
        // pc 4, byte 6:  iadd
        // pc 5, byte 7:  goto +4 (byte 11, pc 7)
        // pc 6, byte 10: iconst_5
        // pc 7, byte 11: ireturn (merge block receives the 1-element operand stack as a block argument)
        builder.add_static_method(
            "choose",
            "(I)I",
            vec![
                Instruction::Iload_0,
                Instruction::Ifeq(9),
                Instruction::Iconst_3,
                Instruction::Dup,
                Instruction::Iadd,
                Instruction::Goto(4),
                Instruction::Iconst_5,
                Instruction::Ireturn,
            ],
            Vec::new(),
        );
        let cf = builder.build();

        let ctx = &mut Context::new();
        let lifted = lift_program(ctx, vec![cf], "BranchTest").unwrap();
        let func = find_func(ctx, lifted.module, "BranchTest", "choose", "(I)I");

        let blocks: Vec<_> = func.get_region(ctx).deref(ctx).iter(ctx).collect();
        assert_eq!(
            blocks.len(),
            5,
            "prologue, entry, true, false, and join blocks"
        );
        let join_has_arg = blocks
            .iter()
            .skip(1)
            .any(|&bb| bb.deref(ctx).get_num_arguments() == 1);
        assert!(
            join_has_arg,
            "merge block must receive operand-stack value via block argument"
        );

        let cond_br = blocks
            .iter()
            .flat_map(|&bb| bb.deref(ctx).iter(ctx))
            .find(|&op| Operation::is_op::<JavaCondBrOp>(op, ctx))
            .expect("expected lifted ifeq");
        let int_consts = |bb: Ptr<BasicBlock>| -> Vec<i32> {
            bb.deref(ctx)
                .iter(ctx)
                .filter_map(|op| Operation::get_op::<JavaConstIntOp>(op, ctx))
                .map(|c| c.value(ctx))
                .collect()
        };
        let taken = cond_br.deref(ctx).get_successor(0);
        let fallthrough = cond_br.deref(ctx).get_successor(1);
        assert_eq!(int_consts(taken), vec![5], "ifeq jumps to pc 6");
        assert_eq!(
            int_consts(fallthrough),
            vec![3],
            "ifeq falls through to pc 2"
        );
        assert!(
            fallthrough
                .deref(ctx)
                .iter(ctx)
                .any(|op| Operation::is_op::<JavaBinOp>(op, ctx)),
            "fallthrough block adds the duplicated constant"
        );
    }

    #[test]
    fn lifts_guarded_divide_with_exception_dispatch_chain() {
        let mut builder = TestClassBuilder::new("ExcTest");
        builder.add_empty_main();
        let arith_idx = builder
            .cp
            .add_class("java/lang/ArithmeticException")
            .unwrap();
        // pc 0: iload_0
        // pc 1: iload_1
        // pc 2: idiv   (guarded by handler 0..3 -> pc 4)
        // pc 3: ireturn
        // pc 4: pop    (handler drops caught exception)
        // pc 5: iconst_m1
        // pc 6: ireturn
        builder.add_static_method(
            "safeDiv",
            "(II)I",
            vec![
                Instruction::Iload_0,
                Instruction::Iload_1,
                Instruction::Idiv,
                Instruction::Ireturn,
                Instruction::Pop,
                Instruction::Iconst_m1,
                Instruction::Ireturn,
            ],
            vec![ExceptionTableEntry {
                range_pc: 0..3,
                handler_pc: 4,
                catch_type: arith_idx,
            }],
        );
        let cf = builder.build();

        let ctx = &mut Context::new();
        let lifted = lift_program(ctx, vec![cf], "ExcTest").unwrap();
        let func = find_func(ctx, lifted.module, "ExcTest", "safeDiv", "(II)I");

        let mut saw_check = false;
        let mut saw_catch = false;
        let mut saw_instanceof = false;
        let mut saw_clear = false;
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                saw_check |= Operation::is_op::<JavaCheckExceptionOp>(op, ctx);
                saw_catch |= Operation::is_op::<JavaCatchExceptionOp>(op, ctx);
                saw_instanceof |= Operation::is_op::<JavaInstanceOfOp>(op, ctx);
                saw_clear |= Operation::is_op::<JavaClearExceptionOp>(op, ctx);
            }
        }
        assert!(saw_check, "guarded idiv must emit java.check_exception");
        assert!(saw_catch, "dispatch block must read pending exception");
        assert!(
            saw_instanceof,
            "typed catch handler must test ArithmeticException"
        );
        assert!(
            saw_clear,
            "matched catch handler must clear pending exception"
        );
    }

    #[test]
    fn lifts_array_and_static_invoke_ops() {
        let mut builder = TestClassBuilder::new("ArrCallTest");
        builder.add_empty_main();
        let mref = builder
            .cp
            .add_method_ref(builder.this_class, "inc", "(I)I")
            .unwrap();
        builder.add_static_method(
            "inc",
            "(I)I",
            vec![
                Instruction::Iload_0,
                Instruction::Iconst_1,
                Instruction::Iadd,
                Instruction::Ireturn,
            ],
            Vec::new(),
        );
        builder.add_static_method(
            "run",
            "(I)I",
            vec![
                Instruction::Iconst_2,
                Instruction::Newarray(ArrayType::Int),
                Instruction::Dup,
                Instruction::Iconst_0,
                Instruction::Iload_0,
                Instruction::Iastore,
                Instruction::Iconst_0,
                Instruction::Iaload,
                Instruction::Invokestatic(mref),
                Instruction::Ireturn,
            ],
            Vec::new(),
        );
        let cf = builder.build();

        let ctx = &mut Context::new();
        let lifted = lift_program(ctx, vec![cf], "ArrCallTest").unwrap();
        let func = find_func(ctx, lifted.module, "ArrCallTest", "run", "(I)I");
        let ops: Vec<_> = func
            .get_region(ctx)
            .deref(ctx)
            .iter(ctx)
            .flat_map(|bb| bb.deref(ctx).iter(ctx))
            .collect();
        let new_array = ops
            .iter()
            .find_map(|&op| Operation::get_op::<JavaNewArrayOp>(op, ctx))
            .expect("expected lifted newarray");
        let set = ops
            .iter()
            .find_map(|&op| Operation::get_op::<JavaArraySetOp>(op, ctx))
            .expect("expected lifted iastore");
        let get = ops
            .iter()
            .find_map(|&op| Operation::get_op::<JavaArrayGetOp>(op, ctx))
            .expect("expected lifted iaload");
        let call = ops
            .iter()
            .find_map(|&op| Operation::get_op::<JavaInvokeStaticOp>(op, ctx))
            .expect("expected lifted invokestatic");

        let array = new_array.get_operation().deref(ctx).get_result(0);
        let zero_results: Vec<Value> = ops
            .iter()
            .filter_map(|&op| Operation::get_op::<JavaConstIntOp>(op, ctx))
            .filter(|c| c.value(ctx) == 0)
            .map(|c| c.get_result(ctx))
            .collect();
        let arg_load = ops
            .iter()
            .find_map(|&op| Operation::get_op::<JavaLocalLoadOp>(op, ctx))
            .expect("expected lifted iload_0")
            .get_result(ctx);

        assert_eq!(new_array.elem_kind(ctx), ElemKind::Int);
        assert_eq!(set.elem_kind(ctx), ElemKind::Int);
        assert_eq!(get.elem_kind(ctx), ElemKind::Int);

        let set_op = set.get_operation().deref(ctx);
        assert_eq!(set_op.get_operand(0), array, "iastore array operand");
        assert!(
            zero_results.contains(&set_op.get_operand(1)),
            "iastore index operand"
        );
        assert_eq!(set_op.get_operand(2), arg_load, "iastore value operand");

        let get_op = get.get_operation().deref(ctx);
        assert_eq!(get_op.get_operand(0), array, "iaload array operand");
        assert!(
            zero_results.contains(&get_op.get_operand(1)),
            "iaload index operand"
        );

        assert_eq!(call.name(ctx), "inc");
        assert_eq!(call.descriptor(ctx), "(I)I");
        assert_eq!(
            call.get_operation().deref(ctx).get_operand(0),
            get.get_operation().deref(ctx).get_result(0),
            "invokestatic argument is the loaded element"
        );
    }

    #[test]
    fn rejects_stack_underflow_and_missing_main() {
        // Missing `main([Ljava/lang/String;)V` fails loudly.
        let no_main = TestClassBuilder::new("NoMain").build();
        let ctx = &mut Context::new();
        let err = lift_program(ctx, vec![no_main], "NoMain")
            .err()
            .expect("missing main must fail");
        assert!(matches!(err, FrontendError::MissingMain(_)));

        // Stack underflow inside bytecode fails loudly.
        let mut underflow_builder = TestClassBuilder::new("Underflow");
        underflow_builder.add_empty_main();
        underflow_builder.add_static_method(
            "broken",
            "()I",
            vec![Instruction::Iadd, Instruction::Ireturn],
            Vec::new(),
        );
        let err = lift_program(ctx, vec![underflow_builder.build()], "Underflow")
            .err()
            .expect("stack underflow must fail");
        assert!(matches!(err, FrontendError::StackUnderflow(_)));
    }

    /// Lifts `UninitTest` with one static method `run` of `descriptor` and the constructors
    /// `()V`, `(I)V` and `(LUninitTest;)V`, and returns the findings lifting `run` stopped at.
    fn lift_uninit_case(
        descriptor: &str,
        code: impl FnOnce(&mut TestClassBuilder) -> Vec<Instruction>,
    ) -> Vec<FindingKind> {
        let mut builder = TestClassBuilder::new("UninitTest");
        builder.add_empty_main();
        builder.add_constructor("()V");
        builder.add_constructor("(I)V");
        builder.add_constructor("(LUninitTest;)V");
        let code = code(&mut builder);
        builder.add_static_method("run", descriptor, code, Vec::new());
        let ctx = &mut Context::new();
        let lifted = lift_program(ctx, vec![builder.build()], "UninitTest").unwrap();
        lifted
            .lift_failures
            .iter()
            .map(|f| f.finding.kind.clone())
            .collect()
    }

    fn init_ref(b: &mut TestClassBuilder, descriptor: &str) -> u16 {
        b.cp.add_method_ref(b.this_class, "<init>", descriptor)
            .unwrap()
    }

    fn used_before_constructor() -> Vec<FindingKind> {
        vec![FindingKind::ObjectUsedBeforeConstructor {
            class: "UninitTest".to_owned(),
        }]
    }

    #[test]
    fn a_constructor_argument_chosen_by_a_branch_lifts() {
        // javac's shape for `new UninitTest(c ? 1 : 2)`: both copies of the uninitialized
        // reference cross the branch as block arguments.
        //  b0 new, b3 dup, b4 iload_0, b5 ifeq +7 (b12), b8 iconst_1, b9 goto +4 (b13),
        //  b12 iconst_2, b13 invokespecial <init>(I)V, b16 areturn
        let findings = lift_uninit_case("(I)LUninitTest;", |b| {
            let class = b.this_class;
            let init = init_ref(b, "(I)V");
            vec![
                Instruction::New(class),
                Instruction::Dup,
                Instruction::Iload_0,
                Instruction::Ifeq(7),
                Instruction::Iconst_1,
                Instruction::Goto(4),
                Instruction::Iconst_2,
                Instruction::Invokespecial(init),
                Instruction::Areturn,
            ]
        });
        assert_eq!(findings, Vec::new());
    }

    #[test]
    fn a_merge_edge_after_the_constructor_was_lifted_still_matches() {
        // javac's shape for `new UninitTest(a != 0 && b != 0 ? a : 10)`. The join at b18 is
        // lifted from the goto's edge, and runs the constructor, before b16's edge reaches it.
        //  b0 new, b3 dup, b4 iload_0, b5 ifeq +11 (b16), b8 iload_1, b9 ifeq +7 (b16),
        //  b12 iload_0, b13 goto +5 (b18), b16 bipush 10, b18 invokespecial <init>(I)V,
        //  b21 areturn
        let findings = lift_uninit_case("(II)LUninitTest;", |b| {
            let class = b.this_class;
            let init = init_ref(b, "(I)V");
            vec![
                Instruction::New(class),
                Instruction::Dup,
                Instruction::Iload_0,
                Instruction::Ifeq(11),
                Instruction::Iload_1,
                Instruction::Ifeq(7),
                Instruction::Iload_0,
                Instruction::Goto(5),
                Instruction::Bipush(10),
                Instruction::Invokespecial(init),
                Instruction::Areturn,
            ]
        });
        assert_eq!(findings, Vec::new());
    }

    #[test]
    fn returning_an_object_before_its_constructor_is_a_finding() {
        let findings = lift_uninit_case("()LUninitTest;", |b| {
            vec![Instruction::New(b.this_class), Instruction::Areturn]
        });
        assert_eq!(findings, used_before_constructor());
    }

    #[test]
    fn running_another_class_constructor_on_a_new_object_is_a_finding() {
        // `Object.<init>` on a `new UninitTest` leaves `UninitTest`'s constructor unrun.
        let findings = lift_uninit_case("()LUninitTest;", |b| {
            let class = b.this_class;
            let object = b.cp.add_class("java/lang/Object").unwrap();
            let init = b.cp.add_method_ref(object, "<init>", "()V").unwrap();
            vec![
                Instruction::New(class),
                Instruction::Dup,
                Instruction::Invokespecial(init),
                Instruction::Areturn,
            ]
        });
        assert_eq!(findings, used_before_constructor());
    }

    #[test]
    fn passing_an_object_to_its_own_constructor_is_a_finding() {
        let findings = lift_uninit_case("()LUninitTest;", |b| {
            let class = b.this_class;
            let init = init_ref(b, "(LUninitTest;)V");
            vec![
                Instruction::New(class),
                Instruction::Dup,
                Instruction::Dup,
                Instruction::Invokespecial(init),
                Instruction::Areturn,
            ]
        });
        assert_eq!(findings, used_before_constructor());
    }

    #[test]
    fn merging_an_initialized_and_an_uninitialized_copy_is_a_finding() {
        // One path runs the constructor, the other only pops a copy; both reach a join that
        // discards the value, so only the merge itself can be refused.
        //  b0 new, b3 dup, b4 iload_0, b5 ifeq +9 (b14), b8 invokespecial <init>()V,
        //  b11 goto +4 (b15), b14 pop... b14 is the pop on the other path, b15 pop, b16 aconst_null,
        //  b17 areturn
        let findings = lift_uninit_case("(I)LUninitTest;", |b| {
            let class = b.this_class;
            let init = init_ref(b, "()V");
            vec![
                Instruction::New(class),
                Instruction::Dup,
                Instruction::Iload_0,
                Instruction::Ifeq(9),
                Instruction::Invokespecial(init),
                Instruction::Goto(4),
                Instruction::Pop,
                Instruction::Pop,
                Instruction::Aconst_null,
                Instruction::Areturn,
            ]
        });
        assert_eq!(findings, used_before_constructor());
    }
}
