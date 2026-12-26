//! Compiles translated functions on several threads.
//!
//! The thread that owns the IR and the module translates, submits and takes the results back in
//! the order it submitted them. A compiling thread owns its own compile context and the function
//! it is compiling, and shares only the ISA, which never changes, so what the module is given
//! does not depend on the number of threads or on which of them finishes first.

use std::{
    any::Any,
    backtrace::{Backtrace, BacktraceStatus},
    cell::{Cell, RefCell},
    collections::{BTreeMap, VecDeque},
    num::NonZeroUsize,
    panic::{self, AssertUnwindSafe},
    sync::{Condvar, Mutex, MutexGuard, Once},
    thread,
};

use cranelift_codegen::{
    CompiledCode, Context as ClifContext, ir::Function, isa::TargetIsa, timing,
};

use super::{VERIFIER_RAN, VerifierWatch, compile_function};
use crate::CompilerError;

/// The most functions translated and not yet taken back. It bounds the memory held, and it is
/// the same for every number of threads, so the module sees one order of calls.
pub(super) const IN_FLIGHT: usize = 64;

/// The most threads a build uses when none are asked for. More of them wait for the one that
/// translates.
const DEFAULT_THREADS: usize = 4;

/// A thread is started for this many functions, so a small program starts few.
const FUNCTIONS_PER_THREAD: usize = 64;

/// What a compiling thread's stack holds, which is what a main thread's usually does.
const STACK_SIZE: usize = 8 << 20;

/// Whether the process may map only so much memory. A thread maps a stack, and may map an
/// allocator arena, far larger than what it uses, so those could leave too little to compile.
fn memory_mapping_is_limited() -> bool {
    [libc::RLIMIT_AS, libc::RLIMIT_DATA]
        .into_iter()
        .any(|resource| {
            let mut limit = libc::rlimit {
                rlim_cur: 0,
                rlim_max: 0,
            };
            // SAFETY: `limit` is a valid `rlimit` for the call to fill.
            let status = unsafe { libc::getrlimit(resource, &mut limit) };
            assert_eq!(status, 0, "a resource limit can be read");
            limit.rlim_cur != libc::RLIM_INFINITY
        })
}

/// The threads a build compiles on: `requested`, or one per CPU the process may use, which
/// counts a container's limit, up to [`DEFAULT_THREADS`]. Under a limit on mapped memory it
/// is one, whatever was requested.
pub(super) fn thread_count(requested: Option<NonZeroUsize>) -> NonZeroUsize {
    if memory_mapping_is_limited() {
        return NonZeroUsize::MIN;
    }
    requested.unwrap_or_else(|| {
        let available = thread::available_parallelism().map_or(1, NonZeroUsize::get);
        NonZeroUsize::new(available.min(DEFAULT_THREADS)).expect("at least one CPU")
    })
}

thread_local! {
    /// Whether this thread called `watch_codegen_verification`.
    pub(super) static WATCHING: Cell<bool> = const { Cell::new(false) };
    /// Whether this thread is inside [`catch`], and what the panic hook was told there.
    static CATCHING: Cell<bool> = const { Cell::new(false) };
    static CAUGHT: RefCell<Option<String>> = const { RefCell::new(None) };
}

/// Makes the panic hook keep, instead of print, a panic that [`catch`] is about to catch. A
/// hook that some other code sets later prints such a panic itself, and [`catch`] then has the
/// message alone.
fn install_hook() {
    static HOOK: Once = Once::new();
    HOOK.call_once(|| {
        let previous = panic::take_hook();
        panic::set_hook(Box::new(move |info| {
            if !CATCHING.get() {
                return previous(info);
            }
            let backtrace = Backtrace::capture();
            let mut report = info.to_string();
            if backtrace.status() == BacktraceStatus::Captured {
                report = format!("{report}\n{backtrace}");
            }
            CAUGHT.set(Some(report));
        }));
    });
}

/// Runs `body`, returning what a panic in it would have printed. Calls do not nest.
fn catch<T>(body: impl FnOnce() -> T) -> Result<T, String> {
    assert!(!CATCHING.replace(true), "a panic is caught once at a time");
    let result = panic::catch_unwind(AssertUnwindSafe(body));
    CATCHING.set(false);
    result.map_err(|payload| report(CAUGHT.take(), &*payload))
}

/// What the hook was told about a panic, or else the message the panic carries.
fn report(caught: Option<String>, payload: &(dyn Any + Send)) -> String {
    caught.unwrap_or_else(|| {
        let text = payload.downcast_ref::<String>().map(String::as_str);
        let text = text.or_else(|| payload.downcast_ref::<&str>().copied());
        text.unwrap_or("panicked").to_owned()
    })
}

struct Job {
    seq: usize,
    symbol: String,
    func: Function,
}

/// A function after its compile.
pub(super) struct Compiled {
    symbol: String,
    /// The code and its frame size below the frame pointer, the compile's error, or its panic.
    outcome: Result<Result<Code, CompilerError>, String>,
    verified: bool,
}

/// The machine code of one function.
pub(super) struct Code {
    pub(super) func: Function,
    pub(super) compiled: CompiledCode,
    /// The frame size below the frame pointer.
    pub(super) frame: u32,
}

impl Compiled {
    /// The function and its code.
    ///
    /// # Panics
    /// When the compile panicked, on the thread that asks, naming the function.
    pub(super) fn finish(self) -> Result<Code, CompilerError> {
        if self.verified {
            VERIFIER_RAN.set(true);
        }
        match self.outcome {
            Ok(code) => code,
            Err(report) => panic!("generating code for `{}`: {report}", self.symbol),
        }
    }
}

#[derive(Default)]
struct Queue {
    waiting: VecDeque<Job>,
    done: BTreeMap<usize, Compiled>,
    closed: bool,
}

struct Shared<'a> {
    isa: &'a dyn TargetIsa,
    /// Whether the submitting thread watches for the verifier.
    watched: bool,
    queue: Mutex<Queue>,
    job_waiting: Condvar,
    job_done: Condvar,
}

impl Shared<'_> {
    fn queue(&self) -> MutexGuard<'_, Queue> {
        self.queue
            .lock()
            .expect("no thread panics while it holds the queue")
    }

    /// Compiles `job` in `ctx`, the calling thread's own. A panic anywhere in the work on the
    /// job is part of the result, so that the thread waiting for it gets one.
    fn run(&self, ctx: &mut ClifContext, job: Job) -> (usize, Compiled) {
        let Job { seq, symbol, func } = job;
        let mut verified = false;
        let outcome = catch(|| {
            ctx.clear();
            ctx.func = func;
            let before = VERIFIER_RAN.replace(false);
            let frame = compile_function(self.isa, &symbol, ctx);
            verified = VERIFIER_RAN.replace(before);
            Ok(Code {
                frame: frame?,
                func: std::mem::replace(&mut ctx.func, Function::new()),
                compiled: ctx
                    .take_compiled_code()
                    .expect("the function was just compiled"),
            })
        });
        let compiled = Compiled {
            symbol,
            outcome,
            verified,
        };
        (seq, compiled)
    }

    /// A compiling thread's loop. A panic before it takes a job ends the thread, leaving every
    /// job to the others, and the build panics when the thread is joined.
    fn work(&self) {
        if self.watched {
            timing::set_thread_profiler(Box::new(VerifierWatch));
        }
        let mut ctx = ClifContext::new();
        let mut queue = self.queue();
        while !queue.closed {
            let Some(job) = queue.waiting.pop_front() else {
                queue = self
                    .job_waiting
                    .wait(queue)
                    .expect("no thread panics while it holds the queue");
                continue;
            };
            drop(queue);
            let (seq, compiled) = self.run(&mut ctx, job);
            queue = self.queue();
            queue.done.insert(seq, compiled);
            self.job_done.notify_one();
        }
    }
}

/// The submitting thread's end. Dropping it ends the compiling threads, also in a panic.
pub(super) struct Compilers<'s, 'a> {
    shared: &'s Shared<'a>,
    /// The submitting thread's own context.
    ctx: ClifContext,
    submitted: usize,
    taken: usize,
}

impl Compilers<'_, '_> {
    pub(super) fn submit(&mut self, symbol: String, func: Function) {
        let job = Job {
            seq: self.submitted,
            symbol,
            func,
        };
        self.submitted += 1;
        self.shared.queue().waiting.push_back(job);
        self.shared.job_waiting.notify_one();
    }

    /// The oldest submitted function not yet taken, compiling waiting ones until it is done.
    pub(super) fn take(&mut self) -> Compiled {
        assert!(self.taken < self.submitted, "a function was submitted");
        let seq = self.taken;
        self.taken += 1;
        let mut queue = self.shared.queue();
        loop {
            if let Some(compiled) = queue.done.remove(&seq) {
                return compiled;
            }
            let Some(job) = queue.waiting.pop_front() else {
                queue = self
                    .shared
                    .job_done
                    .wait(queue)
                    .expect("no thread panics while it holds the queue");
                continue;
            };
            drop(queue);
            let (seq, compiled) = self.shared.run(&mut self.ctx, job);
            queue = self.shared.queue();
            queue.done.insert(seq, compiled);
        }
    }

    /// Compiles one function on this thread, outside the order of the submitted ones.
    pub(super) fn compile_here(&mut self, symbol: String, func: Function) -> Compiled {
        let job = Job {
            seq: 0,
            symbol,
            func,
        };
        self.shared.run(&mut self.ctx, job).1
    }
}

impl Drop for Compilers<'_, '_> {
    fn drop(&mut self) {
        self.shared.queue().closed = true;
        self.shared.job_waiting.notify_all();
    }
}

/// Runs `body` with `threads` threads, this one among them, to compile about `functions`
/// functions for `isa`. A thread the system refuses is done without.
pub(super) fn with_compilers<R>(
    isa: &dyn TargetIsa,
    threads: NonZeroUsize,
    functions: usize,
    body: impl FnOnce(&mut Compilers<'_, '_>) -> R,
) -> R {
    with_stacks(STACK_SIZE, isa, threads, functions, body)
}

/// [`with_compilers`], asking for `stack_size` bytes of stack for each thread it starts.
fn with_stacks<R>(
    stack_size: usize,
    isa: &dyn TargetIsa,
    threads: NonZeroUsize,
    functions: usize,
    body: impl FnOnce(&mut Compilers<'_, '_>) -> R,
) -> R {
    install_hook();
    let shared = Shared {
        isa,
        watched: WATCHING.get(),
        queue: Mutex::default(),
        job_waiting: Condvar::new(),
        job_done: Condvar::new(),
    };
    let others = (threads.get() - 1)
        .min(functions / FUNCTIONS_PER_THREAD)
        .min(IN_FLIGHT);
    thread::scope(|scope| {
        let mut compilers = Compilers {
            shared: &shared,
            ctx: ClifContext::new(),
            submitted: 0,
            taken: 0,
        };
        for _ in 0..others {
            let spawned = thread::Builder::new()
                .name("codegen".to_owned())
                .stack_size(stack_size)
                .spawn_scoped(scope, || shared.work());
            if spawned.is_err() {
                break;
            }
        }
        body(&mut compilers)
    })
}

#[cfg(test)]
mod tests {
    use cranelift_codegen::{
        ir::{AbiParam, ExternalName, GlobalValueData, InstBuilder, types},
        isa::{CallConv, OwnedTargetIsa},
        settings::{self, Configurable},
    };
    use cranelift_frontend::{FunctionBuilder, FunctionBuilderContext};

    use super::*;
    use crate::codegen::{codegen_was_verified, watch_codegen_verification};

    fn verifying_isa() -> OwnedTargetIsa {
        let mut flags = settings::builder();
        flags.set("enable_verifier", "true").expect("a known flag");
        cranelift_native::builder()
            .expect("the host is supported")
            .finish(settings::Flags::new(flags))
            .expect("the host's ISA")
    }

    /// A function that returns `value`, after `additions` additions.
    fn function(value: i64, additions: usize) -> Function {
        let mut func = Function::new();
        func.signature.call_conv = CallConv::SystemV;
        func.signature.returns.push(AbiParam::new(types::I64));
        let mut builder_ctx = FunctionBuilderContext::new();
        let mut builder = FunctionBuilder::new(&mut func, &mut builder_ctx);
        let block = builder.create_block();
        builder.switch_to_block(block);
        builder.seal_block(block);
        let mut sum = builder.ins().iconst(types::I64, value);
        for _ in 0..additions {
            sum = builder.ins().iadd(sum, sum);
        }
        builder.ins().return_(&[sum]);
        builder.finalize(verifying_isa().frontend_config());
        func
    }

    /// A function the compile panics on: it takes the address of a symbol plus an offset.
    fn panicking_function() -> Function {
        let mut func = Function::new();
        func.create_global_value(GlobalValueData::Symbol {
            name: ExternalName::testcase("data"),
            offset: 8.into(),
            colocated: false,
            tls: false,
        });
        func
    }

    fn threads(count: usize) -> NonZeroUsize {
        NonZeroUsize::new(count).expect("a test asks for a thread")
    }

    #[test]
    fn a_panic_another_hook_was_told_of_keeps_its_message() {
        let formatted: Box<dyn Any + Send> = Box::new("formatted 1".to_owned());
        let fixed: Box<dyn Any + Send> = Box::new("fixed");
        assert_eq!(report(None, &*formatted), "formatted 1");
        assert_eq!(report(None, &*fixed), "fixed");
        assert_eq!(report(Some("told".to_owned()), &*fixed), "told");
    }

    #[test]
    #[cfg_attr(miri, ignore = "runs the code generator")]
    fn functions_come_back_in_the_order_they_were_submitted() {
        let isa = verifying_isa();
        let code = |count| {
            with_compilers(&*isa, threads(count), 1000, |compilers| {
                for i in 0..40 {
                    let additions = if i % 7 == 0 { 2000 } else { 1 };
                    compilers.submit(format!("f{i}"), function(i, additions));
                }
                (0..40)
                    .map(|_| {
                        let code = compilers.take().finish().expect("compiles");
                        code.compiled.code_buffer().to_vec()
                    })
                    .collect::<Vec<_>>()
            })
        };
        assert_eq!(code(1), code(8));
    }

    #[test]
    #[cfg_attr(miri, ignore = "runs the code generator")]
    fn every_function_is_compiled_when_the_system_refuses_every_thread() {
        let isa = verifying_isa();
        // More address space than a process has.
        let refused = 1 << 60;
        assert!(
            thread::Builder::new()
                .stack_size(refused)
                .spawn(|| {})
                .is_err(),
            "the system gives such a stack"
        );
        with_stacks(refused, &*isa, threads(64), 10_000, |compilers| {
            for i in 0..80 {
                compilers.submit(format!("f{i}"), function(i, 1));
            }
            for _ in 0..80 {
                compilers.take().finish().expect("compiles");
            }
        });
    }

    #[test]
    #[cfg_attr(miri, ignore = "runs the code generator")]
    fn a_panic_is_raised_by_the_first_failing_function_and_names_it() {
        let isa = verifying_isa();
        for count in [1, 4] {
            let raised = panic::catch_unwind(AssertUnwindSafe(|| {
                with_compilers(&*isa, threads(count), 1000, |compilers| {
                    compilers.submit("fine".to_owned(), function(1, 2000));
                    compilers.submit("first".to_owned(), panicking_function());
                    compilers.submit("second".to_owned(), panicking_function());
                    for _ in 0..3 {
                        compilers.take().finish().expect("no error");
                    }
                });
            }))
            .expect_err("the compile panics");
            let message = raised.downcast_ref::<String>().expect("a formatted panic");
            assert!(
                message.starts_with("generating code for `first`: "),
                "{message}"
            );
            assert!(
                message.contains("a symbol is referenced at offset 0"),
                "{message}"
            );
        }
    }

    #[test]
    #[cfg_attr(miri, ignore = "runs the code generator")]
    fn the_verifier_watch_sees_a_function_another_thread_compiles() {
        let isa = verifying_isa();
        watch_codegen_verification();
        let shared = Shared {
            isa: &*isa,
            watched: true,
            queue: Mutex::default(),
            job_waiting: Condvar::new(),
            job_done: Condvar::new(),
        };
        let compiled = thread::scope(|scope| {
            let mut compilers = Compilers {
                shared: &shared,
                ctx: ClifContext::new(),
                submitted: 0,
                taken: 0,
            };
            scope.spawn(|| shared.work());
            compilers.submit("f".to_owned(), function(1, 1));
            // Waits without compiling, so that the other thread is the one that does.
            let mut queue = shared.queue();
            while queue.done.is_empty() {
                queue = shared.job_done.wait(queue).expect("the queue");
            }
            drop(queue);
            compilers.take()
        });
        assert!(!codegen_was_verified(), "nothing was taken back yet");
        compiled.finish().expect("compiles");
        assert!(codegen_was_verified());
    }
}
