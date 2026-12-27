//! Static `invokedynamic` desugaring for Java 25 bytecode:
//! - `LambdaMetafactory.metafactory` / `altMetafactory` (synthesized closure classes)
//! - `StringConcatFactory.makeConcatWithConstants`
//! - `ObjectMethods.bootstrap` (record `equals`, `hashCode`, `toString`)
//! - `SwitchBootstraps.typeSwitch` (sealed interface / pattern-matching `switch`)

use rustc_hash::{FxHashMap, FxHashSet};

use pliron::{
    builtin::{op_interfaces::OneResultInterface, ops::FuncOp, types::FunctionType},
    context::{Context, Ptr},
    identifier::Identifier,
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::TypeHandle,
    value::Value,
};
use ristretto_classfile::{
    ClassFile, Constant, ConstantPool, ReferenceKind,
    attributes::{Attribute, BootstrapMethod, Instruction},
};

use crate::{
    FrontendError,
    bootstrap_check::{
        RecordSite, concat_may_return, selector_mismatch, switch_selector, untestable_label,
    },
    descriptor::{JvmType, MethodSignature, parse_method_descriptor},
    facts::ClassFacts,
    finding::{
        BootstrapMismatch, BytecodeSite, CONCAT_SLOT_LIMIT, CodeOffsets, ConcatPart, ConstantKind,
        Finding, FindingKind, FindingLocation, ImplementationMismatch, MethodHandleKind, MethodId,
        extract_line_table, lookup_source_line,
    },
    frames::is_library_class,
    hierarchy::ProgramMetadata,
    java_dialect::{
        JavaBinOp, JavaBinOpKind, JavaCheckCastOp, JavaCheckReceiverOp, JavaConstStringOp,
        JavaGetFieldOp, JavaInitClassOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp,
        JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaNewOp, JavaPutFieldOp, JavaPutStaticOp,
        JavaReturnOp, JavaThrowOp, JavaUnaryOp, JavaUnaryOpKind, JavaUnwindReturnOp, ReceiverRule,
        jvm_type_to_pliron,
    },
    lambda_check::{AdaptPosition, Conversion, conversion},
    lifter::{STRING_CLASS, STRING_FACTORY, string_factory_descriptor},
    mangle_method_symbol, services,
};

/// A further descriptor of a lambda's SAM method, with its parsed signature.
pub type Bridge = (String, MethodSignature);

/// A concrete closure class synthesized from a `LambdaMetafactory` `invokedynamic` site.
#[derive(Debug, Clone)]
pub struct SynthesizedLambda {
    pub class_name: String,
    pub host_method: MethodId,
    pub site: BytecodeSite,
    pub functional_interface: String,
    /// Interfaces the class implements besides the functional one: `altMetafactory` markers,
    /// and `Serializable` when the site asks for a serializable lambda.
    pub marker_interfaces: Vec<String>,
    pub sam_name: String,
    pub sam_descriptor: String,
    pub sam_sig: MethodSignature,
    /// Further descriptors of the SAM method that `altMetafactory` asks the class to implement,
    /// each with the same behaviour as the SAM method.
    pub bridges: Vec<Bridge>,
    pub instantiated_sig: MethodSignature,
    pub captured_types: Vec<(String, JvmType)>,
    pub init_descriptor: String,
    pub impl_kind: ReferenceKind,
    pub impl_owner: String,
    pub impl_name: String,
    pub impl_descriptor: String,
    pub impl_sig: MethodSignature,
}

/// The static field of a lambda class that captures nothing, which holds its one instance.
pub const LAMBDA_INSTANCE_FIELD: &str = "instance";

impl SynthesizedLambda {
    /// Whether the class captures nothing. Such a class has one instance, created by its
    /// `<clinit>` and read from `LAMBDA_INSTANCE_FIELD` by its site, so every evaluation of the
    /// site gives the same object, as on the JVM.
    pub fn is_singleton(&self) -> bool {
        self.captured_types.is_empty()
    }

    /// The descriptor of the class's own type, which `LAMBDA_INSTANCE_FIELD` has.
    pub fn instance_descriptor(&self) -> String {
        format!("L{};", self.class_name)
    }

    pub fn clinit_symbol(&self) -> String {
        mangle_method_symbol(&self.class_name, "<clinit>", "()V")
    }

    /// Every class the site names: the closure class, the implementation's class and the
    /// reference types of its method types. The JVM loads them all when it links the site, and
    /// the closure's methods cast to some of them.
    pub(crate) fn classes_named(&self) -> impl Iterator<Item = &str> {
        let signatures = [&self.sam_sig, &self.instantiated_sig, &self.impl_sig]
            .into_iter()
            .chain(self.bridges.iter().map(|(_, signature)| signature));
        let types = signatures
            .flat_map(|s| s.params.iter().chain(&s.return_type))
            .chain(self.captured_types.iter().map(|(_, ty)| ty));
        [&self.class_name, &self.impl_owner]
            .into_iter()
            .chain(types.filter_map(|ty| match ty {
                JvmType::Reference(name) => Some(name),
                _ => None,
            }))
            .map(String::as_str)
    }
}

impl SynthesizedLambda {
    pub fn site_location(&self) -> FindingLocation {
        FindingLocation::from_method_site(&self.host_method, Some(self.site))
    }
}

/// A `LambdaMetafactory` site before its class is named: everything [`SynthesizedLambda`] holds
/// but the class name.
#[derive(Debug, Clone, PartialEq)]
pub struct LambdaSite {
    pub host_method: MethodId,
    pub site: BytecodeSite,
    pub functional_interface: String,
    pub marker_interfaces: Vec<String>,
    pub sam_name: String,
    pub sam_descriptor: String,
    pub sam_sig: MethodSignature,
    pub bridges: Vec<Bridge>,
    pub instantiated_sig: MethodSignature,
    pub captured_types: Vec<(String, JvmType)>,
    pub init_descriptor: String,
    pub impl_kind: ReferenceKind,
    pub impl_owner: String,
    pub impl_name: String,
    pub impl_descriptor: String,
    pub impl_sig: MethodSignature,
}

impl LambdaSite {
    fn into_class(self, class_name: String) -> SynthesizedLambda {
        SynthesizedLambda {
            class_name,
            host_method: self.host_method,
            site: self.site,
            functional_interface: self.functional_interface,
            marker_interfaces: self.marker_interfaces,
            sam_name: self.sam_name,
            sam_descriptor: self.sam_descriptor,
            sam_sig: self.sam_sig,
            bridges: self.bridges,
            instantiated_sig: self.instantiated_sig,
            captured_types: self.captured_types,
            init_descriptor: self.init_descriptor,
            impl_kind: self.impl_kind,
            impl_owner: self.impl_owner,
            impl_name: self.impl_name,
            impl_descriptor: self.impl_descriptor,
            impl_sig: self.impl_sig,
        }
    }
}

/// One `invokedynamic` instruction: its method and its bytecode offset.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct IndySite {
    pub method: MethodId,
    pub bytecode_offset: u32,
}

/// Maps each `LambdaMetafactory` instruction to its synthesized class. Each instruction has a
/// class of its own, even where two share a constant-pool entry, because the JVM links each
/// instruction on its own: one that first runs after its interface failed fails, while an
/// earlier one keeps working.
pub type LambdaSiteMap = FxHashMap<IndySite, SynthesizedLambda>;

/// Recipe code unit that takes the next dynamic argument.
pub const RECIPE_TAG_ARG: u16 = 1;
/// Recipe code unit that takes the next static constant argument.
pub const RECIPE_TAG_CONST: u16 = 2;

/// Static constant argument in a `StringConcatFactory` recipe (`\u{0002}`).
#[derive(Debug, Clone)]
pub enum ConcatConstArg {
    /// UTF-16 code units of a string constant.
    Str(Vec<u16>),
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
}

/// One label in a `SwitchBootstraps.typeSwitch` or `enumSwitch` bootstrap argument list.
#[derive(Debug, Clone)]
pub enum SwitchLabel {
    Class(String),
    PrimitiveClass(String),
    Int(i32),
    /// UTF-16 code units of a string label.
    Str(Vec<u16>),
    /// The enum constant `name` of the enum class `class` (an internal name).
    EnumConstant {
        class: String,
        name: String,
    },
}

/// One record component extracted from `ObjectMethods.bootstrap`.
#[derive(Debug, Clone)]
pub struct RecordField {
    /// The field the component's getter handle reads.
    pub name: String,
    /// The component name that `toString` prints, from the bootstrap's name list.
    pub label: String,
    pub descriptor: String,
    pub jvm_type: JvmType,
}

/// What an `ObjectMethods.bootstrap` site computes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RecordMethodKind {
    ToString,
    HashCode,
    Equals,
}

/// Classified `invokedynamic` call site ready for static lowering.
#[derive(Debug, Clone)]
pub enum ResolvedIndy {
    Lambda {
        class_name: String,
        init_descriptor: String,
        captured_count: usize,
    },
    StringConcat {
        /// UTF-16 code units of the recipe.
        recipe: Vec<u16>,
        static_args: Vec<ConcatConstArg>,
        dyn_params: Vec<JvmType>,
    },
    RecordMethod {
        method: RecordMethodKind,
        record_class: String,
        fields: Vec<RecordField>,
    },
    TypeSwitch {
        selector_type: JvmType,
        labels: Vec<SwitchLabel>,
        kind: SwitchKind,
    },
}

/// Which `SwitchBootstraps` method a switch site calls. They differ in what a null selector
/// does with a restart index that is out of range.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SwitchKind {
    /// `typeSwitch` checks the restart index first, so a null selector with a bad index throws.
    Type,
    /// `enumSwitch` answers a null selector with `-1` before it looks at the index.
    Enum,
}

impl ResolvedIndy {
    /// The classes that the bootstrap arguments name and the site's code tests for. A lambda's
    /// are `SynthesizedLambda::classes_named`.
    pub(crate) fn tested_classes(&self) -> Vec<&str> {
        match self {
            Self::TypeSwitch { labels, .. } => labels
                .iter()
                .filter_map(|label| match label {
                    SwitchLabel::Class(class) | SwitchLabel::EnumConstant { class, .. } => {
                        Some(class.as_str())
                    }
                    SwitchLabel::PrimitiveClass(_) | SwitchLabel::Int(_) | SwitchLabel::Str(_) => {
                        None
                    }
                })
                .collect(),
            Self::RecordMethod { record_class, .. } => vec![record_class],
            Self::Lambda { .. } | Self::StringConcat { .. } => Vec::new(),
        }
    }
}

/// Names each class's lambda sites `<host>$$Lambda$<n>`, counting from 0 in each class and
/// skipping every name a class has or an earlier site took. Returns the synthesized classes in
/// site order and the class of each site, and leaves `classes` without sites.
pub fn name_lambdas(classes: &mut [ClassFacts]) -> (Vec<SynthesizedLambda>, LambdaSiteMap) {
    let sites: Vec<Vec<LambdaSite>> = classes
        .iter_mut()
        .map(|class| std::mem::take(&mut class.lambda_sites))
        .collect();
    let class_names: FxHashSet<&str> = classes.iter().map(|c| c.info.name.as_str()).collect();
    let mut taken: FxHashSet<String> = FxHashSet::default();
    let mut lambdas = Vec::new();
    let mut site_map = FxHashMap::default();
    for class_sites in sites {
        let mut counter = 0usize;
        for site in class_sites {
            let class_name = loop {
                let name = format!("{}$$Lambda${counter}", site.host_method.class);
                counter += 1;
                if !class_names.contains(name.as_str()) && taken.insert(name.clone()) {
                    break name;
                }
            };
            let synth = site.into_class(class_name);
            let indy = IndySite {
                method: synth.host_method.clone(),
                bytecode_offset: synth.site.bytecode_offset,
            };
            site_map.insert(indy, synth.clone());
            lambdas.push(synth);
        }
    }
    (lambdas, site_map)
}

/// The `LambdaMetafactory` `invokedynamic` sites of `cf`, the class `host_class`, in method and
/// instruction order.
pub(crate) fn lambda_sites(
    cf: &ClassFile,
    host_class: &str,
) -> Result<Vec<LambdaSite>, FrontendError> {
    let mut sites = Vec::new();
    let bsms = bootstrap_methods(cf);
    if bsms.is_empty() {
        return Ok(sites);
    }
    let cp = &cf.constant_pool;

    for method in &cf.methods {
        let Some((code, code_attrs)) = method.attributes.iter().find_map(|a| match a {
            Attribute::Code {
                code, attributes, ..
            } => Some((code.as_slice(), attributes.as_slice())),
            _ => None,
        }) else {
            continue;
        };
        if !code
            .iter()
            .any(|instr| matches!(instr, Instruction::Invokedynamic(_)))
        {
            continue;
        }
        let method_name = cp.try_get_utf8(method.name_index)?.to_rust_string();
        let method_desc = cp.try_get_utf8(method.descriptor_index)?.to_rust_string();
        let offsets = CodeOffsets::new(code);
        let line_table = extract_line_table(code_attrs, &method.attributes, &offsets)?;

        let host_method = MethodId {
            class: host_class.to_owned(),
            name: method_name.clone(),
            descriptor: method_desc.clone(),
        };
        for (pc, instr) in code.iter().enumerate() {
            let Instruction::Invokedynamic(cp_idx) = instr else {
                continue;
            };
            let (&bsm_idx, &nat_idx) = cp.try_get_invoke_dynamic(*cp_idx)?;
            let bsm = bsms.get(usize::from(bsm_idx)).ok_or_else(|| {
                FrontendError::Verification(format!(
                    "invalid BootstrapMethods index {bsm_idx} in {host_class}"
                ))
            })?;
            let (bsm_owner, bsm_name, _) = resolve_method_handle(cp, bsm.bootstrap_method_ref)?;
            if bsm_owner != "java/lang/invoke/LambdaMetafactory"
                || (bsm_name != "metafactory" && bsm_name != "altMetafactory")
            {
                continue;
            }

            if bsm.arguments.len() < 3 {
                return Err(FrontendError::Verification(
                    "LambdaMetafactory bootstrap requires at least 3 arguments".into(),
                ));
            }

            let (sam_name_idx, site_desc_idx) = cp.try_get_name_and_type(nat_idx)?;
            let sam_name = cp.try_get_utf8(*sam_name_idx)?.to_rust_string();
            let site_desc = &*cp.try_get_utf8(*site_desc_idx)?.to_str_lossy();
            let site_sig = parse_method_descriptor(site_desc)?;
            // A result that is no class, or a field handle, gets no class here and a finding
            // from `resolve_indy`.
            let functional_interface = match site_sig.return_type {
                Some(JvmType::Reference(name)) if !name.starts_with('[') => name,
                _ => continue,
            };

            if is_field_handle(*cp.try_get_method_handle(bsm.arguments[1])?.0) {
                continue;
            }

            let sam_mt_idx = *cp.try_get_method_type(bsm.arguments[0])?;
            let sam_descriptor = cp.try_get_utf8(sam_mt_idx)?.to_rust_string();
            let sam_sig = parse_method_descriptor(&sam_descriptor)?;

            let (impl_kind, impl_owner, impl_name, impl_descriptor) =
                resolve_method_handle_with_kind(cp, bsm.arguments[1])?;
            let impl_sig = parse_method_descriptor(&impl_descriptor)?;

            let inst_mt_idx = *cp.try_get_method_type(bsm.arguments[2])?;
            let inst_descriptor = &*cp.try_get_utf8(inst_mt_idx)?.to_str_lossy();
            let instantiated_sig = parse_method_descriptor(inst_descriptor)?;

            let (marker_interfaces, bridges) = if bsm_name == "altMetafactory" {
                alt_metafactory_extras(cp, &bsm.arguments, &sam_descriptor)?
            } else {
                (Vec::new(), Vec::new())
            };

            let captured_types: Vec<(String, JvmType)> = site_sig
                .params
                .iter()
                .map(|ty| (jvm_type_descriptor(ty), ty.clone()))
                .collect();
            let init_descriptor = format!(
                "({})V",
                captured_types
                    .iter()
                    .map(|(d, _)| d.as_str())
                    .collect::<String>()
            );

            sites.push(LambdaSite {
                host_method: host_method.clone(),
                site: BytecodeSite {
                    bytecode_offset: offsets.byte_offset(pc),
                    line: lookup_source_line(&line_table, pc),
                },
                functional_interface,
                marker_interfaces,
                sam_name,
                sam_descriptor,
                sam_sig,
                bridges,
                instantiated_sig,
                captured_types,
                init_descriptor,
                impl_kind,
                impl_owner,
                impl_name,
                impl_descriptor,
                impl_sig,
            });
        }
    }
    Ok(sites)
}

/// `LambdaMetafactory.FLAG_SERIALIZABLE`, `FLAG_MARKERS` and `FLAG_BRIDGES`.
const LMF_FLAG_SERIALIZABLE: i32 = 1;
const LMF_FLAG_MARKERS: i32 = 2;
const LMF_FLAG_BRIDGES: i32 = 4;

/// Reads the marker interfaces and bridge descriptors from an `altMetafactory` bootstrap's
/// arguments: the flags after the first three, then each list its flag announces, as a count
/// followed by that many entries.
fn alt_metafactory_extras(
    cp: &ConstantPool,
    args: &[u16],
    sam_descriptor: &str,
) -> Result<(Vec<String>, Vec<Bridge>), FrontendError> {
    let mut rest = args.iter().copied().skip(3);
    let mut next = || {
        rest.next().ok_or_else(|| {
            FrontendError::Verification("altMetafactory bootstrap arguments end early".into())
        })
    };
    let flags = *cp.try_get_integer(next()?)?;
    let count = |index: u16| -> Result<usize, FrontendError> {
        let n = *cp.try_get_integer(index)?;
        usize::try_from(n)
            .map_err(|_| FrontendError::Verification(format!("negative altMetafactory count {n}")))
    };

    let mut markers = Vec::new();
    if flags & LMF_FLAG_MARKERS != 0 {
        for _ in 0..count(next()?)? {
            markers.push(cp.try_get_class(next()?)?.to_rust_string());
        }
    }
    let serializable = "java/io/Serializable";
    if flags & LMF_FLAG_SERIALIZABLE != 0 && !markers.iter().any(|m| m == serializable) {
        markers.push(serializable.to_owned());
    }

    let mut bridges: Vec<Bridge> = Vec::new();
    if flags & LMF_FLAG_BRIDGES != 0 {
        for _ in 0..count(next()?)? {
            let descriptor = cp
                .try_get_utf8(*cp.try_get_method_type(next()?)?)?
                .to_rust_string();
            if descriptor != sam_descriptor && !bridges.iter().any(|(d, _)| *d == descriptor) {
                let sig = parse_method_descriptor(&descriptor)?;
                bridges.push((descriptor, sig));
            }
        }
    }
    Ok((markers, bridges))
}

/// Resolves an `invokedynamic` instruction inside `cf` into a structured `ResolvedIndy`.
pub fn resolve_indy(
    cf: &ClassFile,
    host_class: &str,
    cp_idx: u16,
    site: &IndySite,
    lambda_sites: &LambdaSiteMap,
    metadata: &ProgramMetadata,
    location: &FindingLocation,
) -> Result<ResolvedIndy, FrontendError> {
    if let Some(lambda) = lambda_sites.get(site) {
        lambda.check_site(metadata)?;
        check_owner_reference(cf, cp_idx, lambda, metadata)?;
        return Ok(ResolvedIndy::Lambda {
            class_name: lambda.class_name.clone(),
            init_descriptor: lambda.init_descriptor.clone(),
            captured_count: lambda.captured_types.len(),
        });
    }

    let cp = &cf.constant_pool;
    let bsms = bootstrap_methods(cf);
    let (&bsm_idx, &nat_idx) = cp.try_get_invoke_dynamic(cp_idx)?;
    let bsm = bsms.get(usize::from(bsm_idx)).ok_or_else(|| {
        FrontendError::Verification(format!(
            "invalid BootstrapMethods index {bsm_idx} in {host_class}"
        ))
    })?;
    let (bsm_kind, bsm_owner, bsm_name, bsm_desc) =
        resolve_method_handle_with_kind(cp, bsm.bootstrap_method_ref)?;
    let (site_name_idx, site_desc_idx) = cp.try_get_name_and_type(nat_idx)?;
    let site_name = &*cp.try_get_utf8(*site_name_idx)?.to_str_lossy();
    let site_desc = &*cp.try_get_utf8(*site_desc_idx)?.to_str_lossy();

    let refused =
        |kind| FrontendError::Unsupported(Box::new(Finding::unsupported(kind, location.clone())));
    let too_few = |expected| {
        refused(FindingKind::MissingBootstrapArguments {
            owner: bsm_owner.clone(),
            name: bsm_name.clone(),
            expected,
            found: bsm.arguments.len(),
        })
    };

    match (bsm_owner.as_str(), bsm_name.as_str()) {
        ("java/lang/invoke/LambdaMetafactory", "metafactory" | "altMetafactory") => {
            Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                lambda_without_class(cp, bsm.arguments[1], site_desc)?,
                location.clone(),
            ))))
        }
        ("java/lang/invoke/StringConcatFactory", "makeConcatWithConstants") => {
            let site_sig = concat_site(metadata, site_desc, &refused)?;
            let [recipe, ref constants @ ..] = bsm.arguments[..] else {
                return Err(too_few(1));
            };
            let recipe = cp.try_get_string(recipe)?.to_utf16()?;
            let mut static_args = Vec::new();
            for &arg_idx in constants {
                let c = match cp.get(arg_idx) {
                    Some(Constant::String(_)) => {
                        ConcatConstArg::Str(cp.try_get_string(arg_idx)?.to_utf16()?)
                    }
                    Some(Constant::Integer(v)) => ConcatConstArg::Int(*v),
                    Some(Constant::Long(v)) => ConcatConstArg::Long(*v),
                    Some(Constant::Float(v)) => ConcatConstArg::Float(*v),
                    Some(Constant::Double(v)) => ConcatConstArg::Double(*v),
                    other => {
                        return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                            FindingKind::UnsupportedConstant {
                                kind: ConstantKind::from_constant(other),
                            },
                            location.clone(),
                        ))));
                    }
                };
                static_args.push(c);
            }
            for (part, tag, supplied) in [
                (ConcatPart::Argument, RECIPE_TAG_ARG, site_sig.params.len()),
                (ConcatPart::Constant, RECIPE_TAG_CONST, static_args.len()),
            ] {
                let tags = recipe.iter().filter(|&&unit| unit == tag).count();
                if tags != supplied {
                    return Err(refused(FindingKind::ConcatRecipeMismatch {
                        part,
                        tags,
                        supplied,
                    }));
                }
            }
            Ok(ResolvedIndy::StringConcat {
                recipe,
                static_args,
                dyn_params: site_sig.params,
            })
        }
        ("java/lang/invoke/StringConcatFactory", "makeConcat") => {
            let site_sig = concat_site(metadata, site_desc, &refused)?;
            let recipe = vec![RECIPE_TAG_ARG; site_sig.params.len()];
            Ok(ResolvedIndy::StringConcat {
                recipe,
                static_args: vec![],
                dyn_params: site_sig.params,
            })
        }
        ("java/lang/runtime/ObjectMethods", "bootstrap") => {
            let [record, names, ref getters @ ..] = bsm.arguments[..] else {
                return Err(too_few(2));
            };
            let site = RecordSite {
                class: cf,
                class_name: host_class,
                method_name: site_name,
                descriptor: site_desc,
                bootstrap_kind: bsm_kind,
                bootstrap_descriptor: &bsm_desc,
                record,
                names,
                getters,
            };
            let (method, fields) = site.check(&refused)?;
            Ok(ResolvedIndy::RecordMethod {
                method,
                record_class: host_class.to_owned(),
                fields,
            })
        }
        ("java/lang/runtime/SwitchBootstraps", "enumSwitch") => {
            let selector_type = switch_site(&bsm_name, site_desc, &refused)?;
            let JvmType::Reference(enum_class) = &selector_type else {
                return Err(switch_mismatch(&bsm_name, site_desc, &refused));
            };
            let mut labels = Vec::with_capacity(bsm.arguments.len());
            for &arg_idx in &bsm.arguments {
                let label = match cp.get(arg_idx) {
                    Some(Constant::Class(_)) => {
                        SwitchLabel::Class(cp.try_get_class(arg_idx)?.to_rust_string())
                    }
                    Some(Constant::String(name_idx)) => SwitchLabel::EnumConstant {
                        class: enum_class.clone(),
                        name: cp.try_get_utf8(*name_idx)?.to_rust_string(),
                    },
                    other => {
                        return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                            FindingKind::UnsupportedConstant {
                                kind: ConstantKind::from_constant(other),
                            },
                            location.clone(),
                        ))));
                    }
                };
                labels.push(label);
            }
            Ok(ResolvedIndy::TypeSwitch {
                selector_type,
                labels,
                kind: SwitchKind::Enum,
            })
        }
        ("java/lang/runtime/SwitchBootstraps", "typeSwitch") => {
            let selector_type = switch_site(&bsm_name, site_desc, &refused)?;
            let mut labels = Vec::with_capacity(bsm.arguments.len());
            for &arg_idx in &bsm.arguments {
                let label = match cp.get(arg_idx) {
                    Some(Constant::Class(_)) => {
                        SwitchLabel::Class(cp.try_get_class(arg_idx)?.to_rust_string())
                    }
                    Some(Constant::Integer(v)) => SwitchLabel::Int(*v),
                    Some(Constant::String(_)) => {
                        SwitchLabel::Str(cp.try_get_string(arg_idx)?.to_utf16()?)
                    }
                    Some(Constant::Dynamic {
                        bootstrap_method_attr_index,
                        name_and_type_index,
                    }) => {
                        let dyn_bsm = bsms
                            .get(usize::from(*bootstrap_method_attr_index))
                            .ok_or_else(|| {
                                FrontendError::Verification(format!(
                                    "invalid BootstrapMethods index {bootstrap_method_attr_index} in {host_class}"
                                ))
                            })?;
                        let (dyn_owner, dyn_name, dyn_desc) =
                            resolve_method_handle(cp, dyn_bsm.bootstrap_method_ref)?;
                        if let Some(label) =
                            enum_desc_label(cp, bsms, dyn_bsm, &dyn_owner, &dyn_name)?
                        {
                            labels.push(label);
                            continue;
                        }
                        if dyn_owner != "java/lang/invoke/ConstantBootstraps"
                            || dyn_name != "primitiveClass"
                        {
                            return Err(FrontendError::Unsupported(Box::new(
                                Finding::unsupported(
                                    FindingKind::UnsupportedBootstrap {
                                        owner: dyn_owner,
                                        name: dyn_name,
                                        descriptor: dyn_desc,
                                    },
                                    location.clone(),
                                ),
                            )));
                        }
                        let (prim_name_idx, _) = cp.try_get_name_and_type(*name_and_type_index)?;
                        let prim_desc = cp.try_get_utf8(*prim_name_idx)?.to_rust_string();
                        SwitchLabel::PrimitiveClass(prim_desc)
                    }
                    other => {
                        return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                            FindingKind::UnsupportedConstant {
                                kind: ConstantKind::from_constant(other),
                            },
                            location.clone(),
                        ))));
                    }
                };
                labels.push(label);
            }
            if let Some(label) = untestable_label(&selector_type, &labels) {
                return Err(refused(selector_mismatch(&selector_type, label)));
            }
            Ok(ResolvedIndy::TypeSwitch {
                selector_type,
                labels,
                kind: SwitchKind::Type,
            })
        }
        _ => Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::UnsupportedBootstrap {
                owner: bsm_owner,
                name: bsm_name,
                descriptor: bsm_desc,
            },
            location.clone(),
        )))),
    }
}

/// The signature of a concatenation call site, whose parameters must fit the slots the factory
/// links and whose return type must take a `String`.
fn concat_site(
    metadata: &ProgramMetadata,
    descriptor: &str,
    refused: &dyn Fn(FindingKind) -> FrontendError,
) -> Result<MethodSignature, FrontendError> {
    let signature = parse_method_descriptor(descriptor)?;
    let slots: usize = signature
        .params
        .iter()
        .map(|p| usize::from(p.slot_width()))
        .sum();
    if slots > CONCAT_SLOT_LIMIT {
        return Err(refused(FindingKind::ConcatTooManySlots { slots }));
    }
    if !concat_may_return(metadata, signature.return_type.as_ref()) {
        return Err(refused(FindingKind::BootstrapSiteMismatch {
            site: BootstrapMismatch::ConcatCallSite {
                descriptor: descriptor.to_owned(),
            },
        }));
    }
    Ok(signature)
}

/// The selector type of a `SwitchBootstraps` call site.
fn switch_site(
    method_name: &str,
    descriptor: &str,
    refused: &dyn Fn(FindingKind) -> FrontendError,
) -> Result<JvmType, FrontendError> {
    switch_selector(&parse_method_descriptor(descriptor)?)
        .cloned()
        .ok_or_else(|| switch_mismatch(method_name, descriptor, refused))
}

fn switch_mismatch(
    method_name: &str,
    descriptor: &str,
    refused: &dyn Fn(FindingKind) -> FrontendError,
) -> FrontendError {
    refused(FindingKind::BootstrapSiteMismatch {
        site: BootstrapMismatch::SwitchCallSite {
            method_name: method_name.to_owned(),
            descriptor: descriptor.to_owned(),
        },
    })
}

fn is_field_handle(kind: ReferenceKind) -> bool {
    matches!(
        kind,
        ReferenceKind::GetField
            | ReferenceKind::GetStatic
            | ReferenceKind::PutField
            | ReferenceKind::PutStatic
    )
}

/// Why a `LambdaMetafactory` site has no class: [`lambda_sites`] synthesizes none for a field
/// handle or for a result that is no class.
fn lambda_without_class(
    cp: &ConstantPool,
    handle: u16,
    site_desc: &str,
) -> Result<FindingKind, FrontendError> {
    let kind = *cp.try_get_method_handle(handle)?.0;
    if is_field_handle(kind) {
        return Ok(FindingKind::UnsupportedMethodHandleKind {
            kind: MethodHandleKind::from_reference_kind(&kind),
        });
    }
    let class = match parse_method_descriptor(site_desc)?.return_type {
        Some(JvmType::Reference(name)) => {
            assert!(name.starts_with('['), "lambda site of {name} has no class");
            name
        }
        Some(primitive) => jvm_type_descriptor(&primitive),
        None => "V".to_owned(),
    };
    Ok(FindingKind::LambdaNonInterface { class })
}

/// Whether the implementation handle of the lambda site at `cp_idx` names its owner with an
/// `InterfaceMethodref`.
pub(crate) fn handle_names_interface(cf: &ClassFile, cp_idx: u16) -> Result<bool, FrontendError> {
    let cp = &cf.constant_pool;
    let (&bsm_idx, _) = cp.try_get_invoke_dynamic(cp_idx)?;
    let handle = bootstrap_methods(cf)[usize::from(bsm_idx)].arguments[1];
    let (_, &reference) = cp.try_get_method_handle(handle)?;
    Ok(cp.try_get_interface_method_ref(reference).is_ok())
}

/// Checks that the implementation handle names its owner with the constant pool entry that fits
/// it, an interface method reference for an interface and a method reference for a class.
fn check_owner_reference(
    cf: &ClassFile,
    cp_idx: u16,
    lambda: &SynthesizedLambda,
    metadata: &ProgramMetadata,
) -> Result<(), FrontendError> {
    let names_interface = handle_names_interface(cf, cp_idx)?;
    match metadata.get(&lambda.impl_owner) {
        Some(owner) if owner.is_interface != names_interface => {
            let mismatch = if owner.is_interface {
                ImplementationMismatch::OwnerIsInterface
            } else {
                ImplementationMismatch::OwnerIsClass
            };
            Err(lambda.refusal(lambda.implementation_finding(mismatch)))
        }
        _ => Ok(()),
    }
}

/// Builds the `<init>` of a synthesized lambda class, which stores the captured values.
pub(crate) fn emit_lambda_init(
    ctx: &mut Context,
    lambda: &SynthesizedLambda,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
) -> FuncOp {
    let mut param_tys: Vec<TypeHandle> = Vec::with_capacity(1 + lambda.captured_types.len());
    param_tys.push(jvm_type_to_pliron(
        ctx,
        &JvmType::Reference(lambda.class_name.clone()),
    ));
    for (_, ty) in &lambda.captured_types {
        param_tys.push(jvm_type_to_pliron(ctx, ty));
    }

    let sym = mangle_method_symbol(&lambda.class_name, "<init>", &lambda.init_descriptor);
    let func_ty = FunctionType::get(ctx, param_tys, vec![]);
    let func = FuncOp::new(ctx, make_ident(&sym), func_ty);
    let bb = func.get_entry_block(ctx);
    let args: Vec<Value> = bb.deref(ctx).arguments().collect();
    let this_val = args[0];

    for (i, (desc, _)) in lambda.captured_types.iter().enumerate() {
        let put = JavaPutFieldOp::new(
            ctx,
            this_val,
            args[i + 1],
            lambda.class_name.clone(),
            format!("cap${i}"),
            desc.clone(),
        );
        put.get_operation().insert_at_back(bb, ctx);
    }

    let ret = JavaReturnOp::new(ctx, None);
    ret.get_operation().insert_at_back(bb, ctx);
    for op_ptr in bb.deref(ctx).iter(ctx) {
        op_locations.insert(op_ptr, lambda.site);
    }
    func
}

/// Builds the `<clinit>` of a lambda class that captures nothing. It stores the class's one
/// instance in `LAMBDA_INSTANCE_FIELD`, and its constructor stores nothing.
pub(crate) fn emit_lambda_clinit(
    ctx: &mut Context,
    lambda: &SynthesizedLambda,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
) -> FuncOp {
    let func_ty = FunctionType::get(ctx, vec![], vec![]);
    let func = FuncOp::new(ctx, make_ident(&lambda.clinit_symbol()), func_ty);
    let bb = func.get_entry_block(ctx);

    let new_op = JavaNewOp::new(ctx, lambda.class_name.clone());
    new_op.get_operation().insert_at_back(bb, ctx);
    let obj = new_op.get_result(ctx);
    let init = JavaInvokeSpecialOp::new(
        ctx,
        lambda.class_name.clone(),
        "<init>",
        lambda.init_descriptor.clone(),
        vec![obj],
        None,
    );
    init.get_operation().insert_at_back(bb, ctx);
    let put = JavaPutStaticOp::new(
        ctx,
        lambda.class_name.clone(),
        LAMBDA_INSTANCE_FIELD,
        lambda.instance_descriptor(),
        obj,
    );
    put.get_operation().insert_at_back(bb, ctx);
    let ret = JavaReturnOp::new(ctx, None);
    ret.get_operation().insert_at_back(bb, ctx);
    for op_ptr in bb.deref(ctx).iter(ctx) {
        op_locations.insert(op_ptr, lambda.site);
    }
    func
}

/// Builds the functional interface method `sym` of a synthesized lambda class with signature
/// `sam_sig`, the SAM descriptor itself or one of its bridges. It calls the lambda's
/// implementation method with the captured values and its own arguments. Findings are
/// attributed to the host `invokedynamic`.
pub(crate) fn emit_lambda_sam(
    ctx: &mut Context,
    lambda: &SynthesizedLambda,
    sam_sig: &MethodSignature,
    sym: &str,
    metadata: &ProgramMetadata,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
) -> Result<FuncOp, FrontendError> {
    lambda.check_site(metadata)?;
    if lambda.impl_kind == ReferenceKind::InvokeStatic
        && services::needs_logger_finder(metadata, &lambda.impl_owner, &lambda.impl_name)
    {
        return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::ListedLoggerFinder,
            lambda.site_location(),
        ))));
    }
    let mut param_tys: Vec<TypeHandle> = Vec::with_capacity(1 + sam_sig.params.len());
    param_tys.push(jvm_type_to_pliron(
        ctx,
        &JvmType::Reference(lambda.class_name.clone()),
    ));
    for ty in &sam_sig.params {
        param_tys.push(jvm_type_to_pliron(ctx, ty));
    }
    let ret_tys: Vec<TypeHandle> = sam_sig
        .return_type
        .as_ref()
        .map(|t| jvm_type_to_pliron(ctx, t))
        .into_iter()
        .collect();

    let func_ty = FunctionType::get(ctx, param_tys, ret_tys);
    let func = FuncOp::new(ctx, make_ident(sym), func_ty);
    let bb = func.get_entry_block(ctx);
    let entry_args: Vec<Value> = bb.deref(ctx).arguments().collect();
    let this_val = entry_args[0];

    // A constructor reference initializes its class before it converts an argument, as the `new`
    // that opens the JVM's generated method does. A static method's class is initialized by the
    // call, after the arguments. An abstract class is refused before it is initialized.
    if lambda.impl_kind == ReferenceKind::NewInvokeSpecial
        && !metadata
            .get(&lambda.impl_owner)
            .is_some_and(|c| c.is_abstract)
        && metadata.needs_init(&lambda.impl_owner)
    {
        let guard = JavaInitClassOp::new(ctx, &lambda.impl_owner);
        guard.get_operation().insert_at_back(bb, ctx);
    }

    // Assemble arguments passed to the target impl method: captured fields followed by SAM args.
    let mut call_args: Vec<Value> = Vec::new();
    for (i, (desc, ty)) in lambda.captured_types.iter().enumerate() {
        let field_ty = jvm_type_to_pliron(ctx, ty);
        let get = JavaGetFieldOp::new(
            ctx,
            this_val,
            lambda.class_name.clone(),
            format!("cap${i}"),
            desc.clone(),
            field_ty,
        );
        get.get_operation().insert_at_back(bb, ctx);
        call_args.push(get.get_result(ctx));
    }

    // Build expected target parameter list (including receiver for unbound instance method refs).
    let mut target_params: Vec<JvmType> = Vec::new();
    if lambda.takes_receiver() {
        target_params.push(JvmType::Reference(lambda.impl_owner.clone()));
    }
    target_params.extend(lambda.impl_sig.params.iter().cloned());

    let captured_len = lambda.captured_types.len();
    for (i, &sam_arg) in entry_args.iter().skip(1).enumerate() {
        let mut val = sam_arg;
        let sam_ty = &sam_sig.params[i];
        let inst_ty = &lambda.instantiated_sig.params[i];
        if let (JvmType::Reference(s_cls), JvmType::Reference(i_cls)) = (sam_ty, inst_ty)
            && s_cls != i_cls
        {
            let cast = JavaCheckCastOp::new(ctx, val, i_cls.clone());
            cast.get_operation().insert_at_back(bb, ctx);
            val = cast.get_result(ctx);
        }
        val = adapt_value(
            ctx,
            bb,
            metadata,
            val,
            inst_ty,
            &target_params[captured_len + i],
            AdaptPosition::Parameter,
        )
        .map_err(|kind| unadaptable_error(ctx, func, lambda, kind))?;
        call_args.push(val);
    }

    let impl_ret_ty = lambda
        .impl_sig
        .return_type
        .as_ref()
        .map(|t| jvm_type_to_pliron(ctx, t));

    if lambda.impl_kind == ReferenceKind::NewInvokeSpecial
        && metadata
            .get(&lambda.impl_owner)
            .is_some_and(|c| c.is_abstract)
    {
        return emit_new_of_abstract(ctx, func, lambda, metadata, op_locations);
    }

    // Invoking a reference to a static method initializes its class, as `invokestatic` does.
    if lambda.impl_kind == ReferenceKind::InvokeStatic {
        let class = metadata
            .static_call_target(
                &lambda.impl_owner,
                &lambda.impl_name,
                &lambda.impl_descriptor,
            )
            .map_or(lambda.impl_owner.as_str(), |m| m.declarer.name.as_str());
        if metadata.needs_init(class) {
            let guard = JavaInitClassOp::new(ctx, class);
            guard.get_operation().insert_at_back(bb, ctx);
        }
    }

    // A reference to an interface's instance method takes any object its captured values or
    // arguments let through, so the receiver is checked as `invokeinterface` checks it.
    let owner = metadata.get(&lambda.impl_owner);
    let checked = match lambda.impl_kind {
        ReferenceKind::InvokeInterface => owner.is_none_or(|c| c.is_interface),
        ReferenceKind::InvokeSpecial => owner.is_some_and(|c| c.is_interface),
        _ => false,
    };
    if checked {
        let receiver = *call_args
            .first()
            .expect("an instance method reference has a receiver");
        let check = JavaCheckReceiverOp::new(
            ctx,
            receiver,
            lambda.impl_owner.clone(),
            ReceiverRule::InterfaceCall,
        );
        check.get_operation().insert_at_back(bb, ctx);
    }

    let raw_result: Option<Value> = match &lambda.impl_kind {
        // A reference to a high product is the instruction, as a call of it is.
        ReferenceKind::InvokeStatic if let Some(kind) = high_product(lambda) => {
            let ty = impl_ret_ty.expect("a high product returns a long");
            let op = JavaBinOp::new(ctx, kind, call_args[0], call_args[1], ty);
            op.get_operation().insert_at_back(bb, ctx);
            Some(op.get_result(ctx))
        }
        ReferenceKind::InvokeStatic => {
            let call = JavaInvokeStaticOp::new(
                ctx,
                lambda.impl_owner.clone(),
                lambda.impl_name.clone(),
                lambda.impl_descriptor.clone(),
                call_args,
                impl_ret_ty,
            );
            call.get_operation().insert_at_back(bb, ctx);
            impl_ret_ty.map(|_| call.get_operation().deref(ctx).get_result(0))
        }
        ReferenceKind::InvokeVirtual => {
            let call = JavaInvokeVirtualOp::new(
                ctx,
                lambda.impl_owner.clone(),
                lambda.impl_name.clone(),
                lambda.impl_descriptor.clone(),
                call_args,
                impl_ret_ty,
            );
            call.get_operation().insert_at_back(bb, ctx);
            impl_ret_ty.map(|_| call.get_operation().deref(ctx).get_result(0))
        }
        ReferenceKind::InvokeSpecial => {
            let call = JavaInvokeSpecialOp::new(
                ctx,
                lambda.impl_owner.clone(),
                lambda.impl_name.clone(),
                lambda.impl_descriptor.clone(),
                call_args,
                impl_ret_ty,
            );
            if metadata
                .get(&lambda.impl_owner)
                .is_some_and(|c| c.is_interface)
            {
                call.set_receiver_interface(ctx, lambda.impl_owner.clone());
            }
            call.get_operation().insert_at_back(bb, ctx);
            impl_ret_ty.map(|_| call.get_operation().deref(ctx).get_result(0))
        }
        ReferenceKind::InvokeInterface => {
            let call = JavaInvokeInterfaceOp::new(
                ctx,
                lambda.impl_owner.clone(),
                lambda.impl_name.clone(),
                lambda.impl_descriptor.clone(),
                call_args,
                impl_ret_ty,
            );
            call.get_operation().insert_at_back(bb, ctx);
            impl_ret_ty.map(|_| call.get_operation().deref(ctx).get_result(0))
        }
        ReferenceKind::NewInvokeSpecial if lambda.impl_owner == STRING_CLASS => {
            let string_ty = jvm_type_to_pliron(ctx, &JvmType::Reference(STRING_CLASS.to_owned()));
            let call = JavaInvokeStaticOp::new(
                ctx,
                STRING_CLASS,
                STRING_FACTORY,
                string_factory_descriptor(&lambda.impl_descriptor),
                call_args,
                Some(string_ty),
            );
            call.get_operation().insert_at_back(bb, ctx);
            Some(call.get_operation().deref(ctx).get_result(0))
        }
        ReferenceKind::NewInvokeSpecial => {
            let new_op = JavaNewOp::new(ctx, lambda.impl_owner.clone());
            new_op.get_operation().insert_at_back(bb, ctx);
            let obj = new_op.get_result(ctx);
            let mut init_args = Vec::with_capacity(1 + call_args.len());
            init_args.push(obj);
            init_args.extend(call_args);
            let init = JavaInvokeSpecialOp::new(
                ctx,
                lambda.impl_owner.clone(),
                "<init>",
                lambda.impl_descriptor.clone(),
                init_args,
                None,
            );
            init.get_operation().insert_at_back(bb, ctx);
            Some(obj)
        }
        ReferenceKind::GetField
        | ReferenceKind::GetStatic
        | ReferenceKind::PutField
        | ReferenceKind::PutStatic => unreachable!("a field handle gets no lambda class"),
    };

    let ret_val = match (&sam_sig.return_type, raw_result) {
        (None, _) => None,
        (Some(sam_ret), Some(val)) => {
            let impl_ret = lambda
                .impl_return_type()
                .expect("an implementation that returns no value produces no result");
            let adapted = adapt_value(
                ctx,
                bb,
                metadata,
                val,
                &impl_ret,
                sam_ret,
                AdaptPosition::Return,
            )
            .map_err(|kind| unadaptable_error(ctx, func, lambda, kind))?;
            Some(adapted)
        }
        (Some(_), None) => unreachable!("the site check requires a value from the implementation"),
    };

    let ret = JavaReturnOp::new(ctx, ret_val);
    ret.get_operation().insert_at_back(bb, ctx);
    for op_ptr in bb.deref(ctx).iter(ctx) {
        op_locations.insert(op_ptr, lambda.site);
    }
    Ok(func)
}

/// Ends `func`, a constructor reference's interface method whose class is abstract here, with a
/// throw of `InstantiationError` naming the class. The JVM links such a site and throws at each
/// call, before initializing any class (tests/fixtures/staged/SlotSelection). A library class is
/// a finding instead, because the JDK's version of it may be concrete.
fn emit_new_of_abstract(
    ctx: &mut Context,
    func: FuncOp,
    lambda: &SynthesizedLambda,
    metadata: &ProgramMetadata,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
) -> Result<FuncOp, FrontendError> {
    const ERROR: &str = "java/lang/InstantiationError";
    if is_library_class(&lambda.impl_owner) {
        Operation::erase(func.get_operation(), ctx);
        return Err(lambda.refusal(FindingKind::AbstractLibraryClass {
            class: lambda.impl_owner.clone(),
        }));
    }
    let bb = func.get_entry_block(ctx);
    if metadata.needs_init(ERROR) {
        let guard = JavaInitClassOp::new(ctx, ERROR);
        guard.get_operation().insert_at_back(bb, ctx);
    }
    let new_op = JavaNewOp::new(ctx, ERROR);
    new_op.get_operation().insert_at_back(bb, ctx);
    let error = new_op.get_result(ctx);
    let message = JavaConstStringOp::new(
        ctx,
        lambda.impl_owner.replace('/', ".").encode_utf16().collect(),
    );
    message.get_operation().insert_at_back(bb, ctx);
    let init = JavaInvokeSpecialOp::new(
        ctx,
        ERROR,
        "<init>",
        "(Ljava/lang/String;)V",
        vec![error, message.get_result(ctx)],
        None,
    );
    init.get_operation().insert_at_back(bb, ctx);
    JavaThrowOp::new(ctx, error)
        .get_operation()
        .insert_at_back(bb, ctx);
    JavaUnwindReturnOp::new(ctx)
        .get_operation()
        .insert_at_back(bb, ctx);
    for op_ptr in bb.deref(ctx).iter(ctx) {
        op_locations.insert(op_ptr, lambda.site);
    }
    Ok(func)
}

/// Discards the half-built `func` and reports `kind` at the lambda's `invokedynamic`.
fn unadaptable_error(
    ctx: &mut Context,
    func: FuncOp,
    lambda: &SynthesizedLambda,
    kind: FindingKind,
) -> FrontendError {
    Operation::erase(func.get_operation(), ctx);
    FrontendError::Unsupported(Box::new(Finding::unsupported(kind, lambda.site_location())))
}

/// Emits the conversion of `val` from `from` to `to` at a lambda trampoline boundary. A pair with
/// no conversion passes the site check only when a class it depends on is missing, or when the
/// instantiated return type converts to both ends but the implementation's does not convert to
/// the interface method's.
fn adapt_value(
    ctx: &mut Context,
    bb: pliron::context::Ptr<pliron::basic_block::BasicBlock>,
    metadata: &ProgramMetadata,
    val: Value,
    from: &JvmType,
    to: &JvmType,
    position: AdaptPosition,
) -> Result<Value, FindingKind> {
    let conversion = conversion(metadata, from, to, position)?;
    Ok(match conversion {
        Conversion::Same => val,
        Conversion::CheckCast(class) => {
            let cast = JavaCheckCastOp::new(ctx, val, class);
            cast.get_operation().insert_at_back(bb, ctx);
            cast.get_result(ctx)
        }
        Conversion::Widen(kind) => emit_widen(ctx, bb, val, kind, to),
        Conversion::Unbox { class, prim, widen } => {
            let unboxed = emit_unbox(ctx, bb, val, class, &prim);
            match widen {
                Some(kind) => emit_widen(ctx, bb, unboxed, kind, to),
                None => unboxed,
            }
        }
        Conversion::Box(wrapper) => {
            let desc = format!(
                "({}){}",
                jvm_type_descriptor(from),
                jvm_type_descriptor(&JvmType::Reference(wrapper.to_owned()))
            );
            emit_box(ctx, bb, metadata, val, wrapper, &desc)
        }
    })
}

fn emit_widen(
    ctx: &mut Context,
    bb: pliron::context::Ptr<pliron::basic_block::BasicBlock>,
    val: Value,
    kind: JavaUnaryOpKind,
    to: &JvmType,
) -> Value {
    let ty = jvm_type_to_pliron(ctx, to);
    let op = JavaUnaryOp::new(ctx, kind, val, ty);
    op.get_operation().insert_at_back(bb, ctx);
    op.get_result(ctx)
}

/// Boxes `val` with `wrapper.valueOf`, after the guard that static call needs.
fn emit_box(
    ctx: &mut Context,
    bb: pliron::context::Ptr<pliron::basic_block::BasicBlock>,
    metadata: &ProgramMetadata,
    val: Value,
    wrapper: &str,
    desc: &str,
) -> Value {
    if metadata.needs_init(wrapper) {
        let guard = JavaInitClassOp::new(ctx, wrapper);
        guard.get_operation().insert_at_back(bb, ctx);
    }
    let ty = jvm_type_to_pliron(ctx, &JvmType::Reference(wrapper.to_owned()));
    let call = JavaInvokeStaticOp::new(ctx, wrapper, "valueOf", desc, vec![val], Some(ty));
    call.get_operation().insert_at_back(bb, ctx);
    call.get_operation().deref(ctx).get_result(0)
}

/// Casts `val` to `class` and calls its `<prim>Value` method, as unboxing does.
pub(crate) fn emit_unbox(
    ctx: &mut Context,
    bb: pliron::context::Ptr<pliron::basic_block::BasicBlock>,
    val: Value,
    class: &str,
    prim: &JvmType,
) -> Value {
    let method = match prim {
        JvmType::Boolean => "booleanValue",
        JvmType::Byte => "byteValue",
        JvmType::Char => "charValue",
        JvmType::Short => "shortValue",
        JvmType::Int => "intValue",
        JvmType::Long => "longValue",
        JvmType::Float => "floatValue",
        JvmType::Double => "doubleValue",
        JvmType::Reference(name) => panic!("{name} is not a primitive type"),
    };
    let desc = format!("(){}", jvm_type_descriptor(prim));
    let cast = JavaCheckCastOp::new(ctx, val, class);
    cast.get_operation().insert_at_back(bb, ctx);
    let ty = jvm_type_to_pliron(ctx, prim);
    let call = JavaInvokeVirtualOp::new(
        ctx,
        class,
        method,
        desc,
        vec![cast.get_result(ctx)],
        Some(ty),
    );
    call.get_operation().insert_at_back(bb, ctx);
    call.get_operation().deref(ctx).get_result(0)
}

pub(crate) fn resolve_dynamic_bootstrap(
    cf: &ClassFile,
    bsm_idx: u16,
) -> Result<(String, String, String), FrontendError> {
    let bsms = bootstrap_methods(cf);
    let bsm = bsms.get(usize::from(bsm_idx)).ok_or_else(|| {
        FrontendError::Verification(format!("invalid BootstrapMethods index {bsm_idx}"))
    })?;
    resolve_method_handle(&cf.constant_pool, bsm.bootstrap_method_ref)
}

fn bootstrap_methods<'a>(cf: &'a ClassFile<'_>) -> &'a [BootstrapMethod] {
    cf.attributes
        .iter()
        .find_map(|a| match a {
            Attribute::BootstrapMethods { methods, .. } => Some(methods.as_slice()),
            _ => None,
        })
        .unwrap_or(&[])
}

fn resolve_method_handle(
    cp: &ConstantPool,
    mh_idx: u16,
) -> Result<(String, String, String), FrontendError> {
    let (_, owner, name, desc) = resolve_method_handle_with_kind(cp, mh_idx)?;
    Ok((owner, name, desc))
}

fn resolve_method_handle_with_kind(
    cp: &ConstantPool,
    mh_idx: u16,
) -> Result<(ReferenceKind, String, String, String), FrontendError> {
    let (kind, &ref_idx) = cp.try_get_method_handle(mh_idx)?;
    let (&class_idx, &nat_idx) = cp
        .try_get_method_ref(ref_idx)
        .or_else(|_| cp.try_get_interface_method_ref(ref_idx))?;
    let owner = cp.try_get_class(class_idx)?.to_rust_string();
    let (&name_idx, &desc_idx) = cp.try_get_name_and_type(nat_idx)?;
    let name = cp.try_get_utf8(name_idx)?.to_rust_string();
    let desc = cp.try_get_utf8(desc_idx)?.to_rust_string();
    Ok((*kind, owner, name, desc))
}

pub fn jvm_type_descriptor(ty: &JvmType) -> String {
    match ty {
        JvmType::Boolean => "Z".to_owned(),
        JvmType::Byte => "B".to_owned(),
        JvmType::Char => "C".to_owned(),
        JvmType::Short => "S".to_owned(),
        JvmType::Int => "I".to_owned(),
        JvmType::Long => "J".to_owned(),
        JvmType::Float => "F".to_owned(),
        JvmType::Double => "D".to_owned(),
        JvmType::Reference(name) => {
            if name.starts_with('[') {
                name.clone()
            } else {
                format!("L{name};")
            }
        }
    }
}

fn make_ident(raw: &str) -> Identifier {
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

/// A qualified enum constant label of `typeSwitch`, which javac writes as the dynamic constant
/// `ConstantBootstraps.invoke(EnumDesc.of, ClassDesc.of("pkg.Outer$E"), "NAME")`. Returns
/// `None` for any other dynamic constant.
fn enum_desc_label(
    cp: &ConstantPool,
    bsms: &[BootstrapMethod],
    dyn_bsm: &BootstrapMethod,
    owner: &str,
    name: &str,
) -> Result<Option<SwitchLabel>, FrontendError> {
    if owner != "java/lang/invoke/ConstantBootstraps" || name != "invoke" {
        return Ok(None);
    }
    let &[handle, class_desc, constant] = dyn_bsm.arguments.as_slice() else {
        return Ok(None);
    };
    let (handle_owner, handle_name, _) = resolve_method_handle(cp, handle)?;
    if handle_owner != "java/lang/Enum$EnumDesc" || handle_name != "of" {
        return Ok(None);
    }
    let Some(class) = class_desc_name(cp, bsms, class_desc)? else {
        return Ok(None);
    };
    let Some(Constant::String(name_idx)) = cp.get(constant) else {
        return Ok(None);
    };
    Ok(Some(SwitchLabel::EnumConstant {
        class,
        name: cp.try_get_utf8(*name_idx)?.to_rust_string(),
    }))
}

/// The internal class name of the dynamic constant `ConstantBootstraps.invoke(ClassDesc.of,
/// "pkg.Outer$E")`, or `None` for any other constant.
fn class_desc_name(
    cp: &ConstantPool,
    bsms: &[BootstrapMethod],
    idx: u16,
) -> Result<Option<String>, FrontendError> {
    let Some(Constant::Dynamic {
        bootstrap_method_attr_index,
        ..
    }) = cp.get(idx)
    else {
        return Ok(None);
    };
    let Some(bsm) = bsms.get(usize::from(*bootstrap_method_attr_index)) else {
        return Err(FrontendError::Verification(format!(
            "invalid BootstrapMethods index {bootstrap_method_attr_index}"
        )));
    };
    let (owner, name, _) = resolve_method_handle(cp, bsm.bootstrap_method_ref)?;
    if owner != "java/lang/invoke/ConstantBootstraps" || name != "invoke" {
        return Ok(None);
    }
    let &[handle, binary_name] = bsm.arguments.as_slice() else {
        return Ok(None);
    };
    let (handle_owner, handle_name, handle_desc) = resolve_method_handle(cp, handle)?;
    if handle_owner != "java/lang/constant/ClassDesc"
        || handle_name != "of"
        || handle_desc != "(Ljava/lang/String;)Ljava/lang/constant/ClassDesc;"
    {
        return Ok(None);
    }
    let Some(Constant::String(name_idx)) = cp.get(binary_name) else {
        return Ok(None);
    };
    Ok(Some(
        cp.try_get_utf8(*name_idx)?.to_str_lossy().replace('.', "/"),
    ))
}

/// The instruction that computes `lambda`'s implementation, when it is a high product of `Math`.
fn high_product(lambda: &SynthesizedLambda) -> Option<JavaBinOpKind> {
    JavaBinOpKind::for_math_call(
        &lambda.impl_owner,
        &lambda.impl_name,
        &lambda.impl_descriptor,
    )
    .filter(|kind| {
        matches!(
            kind,
            JavaBinOpKind::MulHigh | JavaBinOpKind::UnsignedMulHigh
        )
    })
}
