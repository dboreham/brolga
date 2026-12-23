//! Writes a COFF object of Cranelift functions that hold references across calls into Rust,
//! with the safepoint tables the collector reads. It is built the way `brolgac` builds an
//! object: frame pointers kept, position-independent, user stack maps.

use std::{env, fs, str::FromStr};

use cranelift_codegen::{
    Context,
    ir::{AbiParam, InstBuilder, Signature, condcodes::IntCC, types::I64},
    isa,
    settings::{self, Configurable},
};
use cranelift_frontend::{FunctionBuilder, FunctionBuilderContext};
use cranelift_module::{DataDescription, FuncId, Linkage, Module, default_libcall_names};
use cranelift_object::{ObjectBuilder, ObjectModule};
use target_lexicon::Triple;

struct Safepoint {
    func: FuncId,
    code_offset: u32,
    frame_span: u32,
    offsets_start: u32,
    offsets_len: u32,
}

struct Tables {
    safepoints: Vec<Safepoint>,
    offsets: Vec<u32>,
    funcs: Vec<(FuncId, u32)>,
}

fn main() {
    let mut args = env::args().skip(1);
    let triple = args.next().expect("usage: gen TRIPLE OUTPUT");
    let output = args.next().expect("usage: gen TRIPLE OUTPUT");

    let mut flags = settings::builder();
    for (name, value) in [
        ("opt_level", "speed"),
        ("preserve_frame_pointers", "true"),
        ("is_pic", "true"),
    ] {
        flags.set(name, value).expect("a known flag");
    }
    let isa = isa::lookup(Triple::from_str(&triple).expect("a triple"))
        .expect("a supported target")
        .finish(settings::Flags::new(flags))
        .expect("an ISA");
    let call_conv = isa.default_call_conv();
    println!("target {triple}, calling convention {call_conv}");

    let mut object = ObjectBuilder::new(isa, "java", default_libcall_names())
        .expect("an object builder");
    // One section per function, as `brolgac` writes, so that the linker can drop unused ones.
    object.per_function_section(true);
    let mut module = ObjectModule::new(object);
    let sig = |params: usize| {
        let mut sig = Signature::new(call_conv);
        sig.params.extend((0..params).map(|_| AbiParam::new(I64)));
        sig.returns.push(AbiParam::new(I64));
        sig
    };
    let import = |module: &mut ObjectModule, name: &str, params: usize| {
        module
            .declare_function(name, Linkage::Import, &sig(params))
            .expect("an import")
    };
    let rt_middle = import(&mut module, "rt_middle", 1);
    let rt_leaf = import(&mut module, "rt_leaf", 0);
    let rt_bounce = import(&mut module, "rt_bounce", 2);

    let mut tables = Tables {
        safepoints: Vec::new(),
        offsets: Vec::new(),
        funcs: Vec::new(),
    };
    let mut ctx = Context::new();
    let mut fbc = FunctionBuilderContext::new();

    // java_outer(a, b) = a ^ b ^ rt_middle(a), with `a` and `b` references live across the call.
    // java_inner(a, b) = a ^ b ^ rt_leaf().
    for (name, callee, passes_a) in [
        ("java_outer", rt_middle, true),
        ("java_inner", rt_leaf, false),
    ] {
        ctx.func.signature = sig(2);
        let mut b = FunctionBuilder::new(&mut ctx.func, &mut fbc);
        let entry = b.create_block();
        b.append_block_params_for_function_params(entry);
        b.switch_to_block(entry);
        b.seal_block(entry);
        let (a, bb) = (b.block_params(entry)[0], b.block_params(entry)[1]);
        b.declare_value_needs_stack_map(a);
        b.declare_value_needs_stack_map(bb);
        let callee = module.declare_func_in_func(callee, b.func);
        let call = if passes_a {
            b.ins().call(callee, &[a])
        } else {
            b.ins().call(callee, &[])
        };
        let r = b.inst_results(call)[0];
        let x = b.ins().bxor(a, bb);
        let x = b.ins().bxor(x, r);
        b.ins().return_(&[x]);
        b.finalize(module.target_config());
        define(&mut module, &mut ctx, name, &sig(2), &mut tables);
    }

    // java_unused(a) = a + 1. Nothing calls it, so a link with `--gc-sections` should drop it.
    {
        ctx.func.signature = sig(1);
        let mut b = FunctionBuilder::new(&mut ctx.func, &mut fbc);
        let entry = b.create_block();
        b.append_block_params_for_function_params(entry);
        b.switch_to_block(entry);
        b.seal_block(entry);
        let a = b.block_params(entry)[0];
        let x = b.ins().iadd_imm_s(a, 1);
        b.ins().return_(&[x]);
        b.finalize(module.target_config());
        let id = module
            .declare_function("java_unused", Linkage::Export, &sig(1))
            .expect("a declaration");
        module.define_function(id, &mut ctx).expect("a definition");
        module.clear_context(&mut ctx);
    }

    // java_deep(n, a) = a ^ (n == 0 ? rt_leaf() : rt_bounce(n - 1, a)), with `a` a reference.
    // `rt_bounce` calls back into `java_deep`, so the stack alternates between the two.
    {
        ctx.func.signature = sig(2);
        let mut b = FunctionBuilder::new(&mut ctx.func, &mut fbc);
        let entry = b.create_block();
        let (leaf, bounce, done) = (b.create_block(), b.create_block(), b.create_block());
        b.append_block_params_for_function_params(entry);
        b.append_block_param(done, I64);
        b.switch_to_block(entry);
        b.seal_block(entry);
        let (n, a) = (b.block_params(entry)[0], b.block_params(entry)[1]);
        b.declare_value_needs_stack_map(a);
        let is_zero = b.ins().icmp_imm_s(IntCC::Equal, n, 0);
        b.ins().brif(is_zero, leaf, &[], bounce, &[]);

        b.switch_to_block(leaf);
        b.seal_block(leaf);
        let callee = module.declare_func_in_func(rt_leaf, b.func);
        let call = b.ins().call(callee, &[]);
        let r = b.inst_results(call)[0];
        b.ins().jump(done, &[r.into()]);

        b.switch_to_block(bounce);
        b.seal_block(bounce);
        let callee = module.declare_func_in_func(rt_bounce, b.func);
        let less = b.ins().iadd_imm_s(n, -1);
        let call = b.ins().call(callee, &[less, a]);
        let r = b.inst_results(call)[0];
        b.ins().jump(done, &[r.into()]);

        b.switch_to_block(done);
        b.seal_block(done);
        let r = b.block_params(done)[0];
        let x = b.ins().bxor(a, r);
        b.ins().return_(&[x]);
        b.finalize(module.target_config());
        define(&mut module, &mut ctx, "java_deep", &sig(2), &mut tables);
    }

    // SAFEPOINTS: { func_addr: u64, code_offset, frame_span, offsets_start, offsets_len: u32 }.
    let mut bytes = Vec::new();
    for s in &tables.safepoints {
        bytes.extend(0u64.to_le_bytes());
        for field in [s.code_offset, s.frame_span, s.offsets_start, s.offsets_len] {
            bytes.extend(field.to_le_bytes());
        }
    }
    let mut data = DataDescription::new();
    data.define(bytes.into_boxed_slice());
    for (i, s) in tables.safepoints.iter().enumerate() {
        let func = module.declare_func_in_data(s.func, &mut data);
        data.write_function_addr(u32::try_from(i * 24).expect("a small table"), func);
    }
    define_data(&mut module, "SAFEPOINTS", &data);
    define_bytes(
        &mut module,
        "SAFEPOINTS_LEN",
        (tables.safepoints.len() as u64).to_le_bytes().to_vec(),
    );
    define_bytes(
        &mut module,
        "SAFEPOINT_OFFSETS",
        tables.offsets.iter().flat_map(|o| o.to_le_bytes()).collect(),
    );

    // JAVA_FUNCS: { addr: u64, size: u64 }, the code ranges the walk treats as generated code.
    let mut bytes = Vec::new();
    for (_, size) in &tables.funcs {
        bytes.extend(0u64.to_le_bytes());
        bytes.extend(u64::from(*size).to_le_bytes());
    }
    let mut data = DataDescription::new();
    data.define(bytes.into_boxed_slice());
    for (i, (func, _)) in tables.funcs.iter().enumerate() {
        let func = module.declare_func_in_data(*func, &mut data);
        data.write_function_addr(u32::try_from(i * 16).expect("a small table"), func);
    }
    define_data(&mut module, "JAVA_FUNCS", &data);
    define_bytes(
        &mut module,
        "JAVA_FUNCS_LEN",
        (tables.funcs.len() as u64).to_le_bytes().to_vec(),
    );

    let object = module.finish().emit().expect("an object file");
    fs::write(&output, object).expect("the output is writable");
    println!("wrote {output}");
}

fn define(
    module: &mut ObjectModule,
    ctx: &mut Context,
    name: &str,
    sig: &Signature,
    tables: &mut Tables,
) {
    let id = module
        .declare_function(name, Linkage::Export, sig)
        .expect("a declaration");
    ctx.set_disasm(true);
    module.define_function(id, ctx).expect("a definition");
    let compiled = ctx.compiled_code().expect("compiled code");
    println!("--- {name}\n{}", compiled.vcode.as_deref().unwrap_or(""));
    tables.funcs.push((id, compiled.buffer.total_size()));
    for (code_offset, frame_span, map) in compiled.buffer.user_stack_maps() {
        let start = tables.offsets.len();
        tables.offsets.extend(map.entries().map(|(_, offset)| offset));
        tables.safepoints.push(Safepoint {
            func: id,
            code_offset: *code_offset,
            frame_span: *frame_span,
            offsets_start: u32::try_from(start).expect("a small pool"),
            offsets_len: u32::try_from(tables.offsets.len() - start).expect("a small pool"),
        });
    }
    module.clear_context(ctx);
}

fn define_data(module: &mut ObjectModule, name: &str, data: &DataDescription) {
    let id = module
        .declare_data(name, Linkage::Export, false, false)
        .expect("a declaration");
    module.define_data(id, data).expect("a definition");
}

fn define_bytes(module: &mut ObjectModule, name: &str, bytes: Vec<u8>) {
    let mut data = DataDescription::new();
    data.define(bytes.into_boxed_slice());
    define_data(module, name, &data);
}
