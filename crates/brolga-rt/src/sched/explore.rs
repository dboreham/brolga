//! Every sequence of operations up to a bounded depth, on the model itself.
//!
//! A [`Scope`] is a starting state, a set of operations and a depth. The search applies each
//! enabled operation to a copy of the world, checks the model's invariants and compares it with
//! [`Expected`], and does not search a state again that it has searched as deeply. A failure
//! prints the operations that led to it.

mod expected;
mod key;

use std::{
    any::Any,
    collections::{BTreeSet, HashMap},
    panic::{self, AssertUnwindSafe},
};

use self::expected::Expected;
use super::{
    Block, HookId, IoWait, Next, ShutdownCause, State, Stop, TaskRef, Timeout, harness::Harness,
};

/// Two bits of task id, so that ids run out and are reused.
const ID_BITS: u32 = 2;
/// The most live tasks a spawn leaves. Hooks may take the last id.
const TASKS: usize = 3;
const OBJECTS: usize = 2;
const CLASSES: usize = 2;
const HOOKS: u64 = 2;

const EXIT_STATUS: i32 = 3;
const HALT_STATUS: i32 = 5;
const SIGNAL: i32 = 15;

/// A timeout, counted from the time of the operation.
#[derive(Clone, Copy, Debug)]
enum Span {
    Never,
    Past,
    Short,
    Long,
    /// Later than any deadline the search reaches.
    Far,
}

#[derive(Clone, Copy, Debug)]
enum Target {
    Live(u32),
    /// The last task that ended under this id.
    Ended(u32),
}

#[derive(Clone, Copy, Debug)]
enum Op {
    Schedule,
    Advance,
    /// The start of the shutdown by the driver, with no task running, or by the running task.
    Begin(ShutdownCause),
    Spawn {
        daemon: bool,
    },
    Yield,
    Terminate {
        uncaught: bool,
    },
    Park(Span),
    Unpark(Target),
    Sleep(Span),
    Join(Target, Span),
    Interrupt(Target),
    InterruptUnstarted(Target),
    TakeInterrupt,
    Enter(usize),
    Exit(usize),
    InlineEnter(usize),
    InlineExit(usize),
    Wait(usize, Span),
    Notify(usize),
    NotifyAll(usize),
    Hash(usize),
    InitBegin(usize),
    InitEnd(usize),
    IoBlock(IoWait, Span),
    IoReady(Target),
    AddHook(u64),
    RemoveHook(u64),
    StartHookThread {
        daemon: bool,
    },
    ExitProcess,
    Signal,
    Halt,
    HooksFirst,
    OthersReady,
    HookAwaits,
}

impl Op {
    /// The scheduler method the operation calls. The inline paths are compiled code's, and
    /// `advance` moves the clock.
    fn method(self) -> &'static str {
        match self {
            Op::Schedule => "schedule",
            Op::Advance => "advance",
            Op::Begin(_) => "begin_shutdown",
            Op::Spawn { .. } => "spawn",
            Op::Yield => "yield_now",
            Op::Terminate { .. } => "terminate",
            Op::Park(_) => "park",
            Op::Unpark(_) => "unpark",
            Op::Sleep(_) => "sleep",
            Op::Join(..) => "join",
            Op::Interrupt(_) => "interrupt",
            Op::InterruptUnstarted(_) => "interrupt_unstarted",
            Op::TakeInterrupt => "take_interrupt",
            Op::Enter(_) => "monitor_enter",
            Op::Exit(_) => "monitor_exit",
            Op::InlineEnter(_) => "inline_enter",
            Op::InlineExit(_) => "inline_exit",
            Op::Wait(..) => "wait",
            Op::Notify(_) => "notify",
            Op::NotifyAll(_) => "notify_all",
            Op::Hash(_) => "identity_hash",
            Op::InitBegin(_) => "init_begin",
            Op::InitEnd(_) => "init_end",
            Op::IoBlock(..) => "io_block",
            Op::IoReady(_) => "io_ready",
            Op::AddHook(_) => "add_hook",
            Op::RemoveHook(_) => "remove_hook",
            Op::StartHookThread { .. } => "start_hook_thread",
            Op::ExitProcess => "exit",
            Op::Signal => "signal",
            Op::Halt => "halt",
            Op::HooksFirst => "hooks_first",
            Op::OthersReady => "others_ready",
            Op::HookAwaits => "signal_a_hook_awaits",
        }
    }
}

#[derive(Clone)]
struct World {
    h: Harness,
    expected: Expected,
    /// The process has ended or deadlocked.
    over: bool,
}

impl World {
    fn new() -> Self {
        let mut h = Harness::with_id_bits(ID_BITS);
        for _ in 0..OBJECTS {
            h.object();
        }
        let world = Self {
            h,
            expected: Expected::new(1 << ID_BITS, OBJECTS),
            over: false,
        };
        world.expected.assert_matches(&world.h);
        world
    }

    fn timeout(&self, span: Span) -> Timeout {
        let ahead = match span {
            Span::Never => return Timeout::Never,
            Span::Past => 0,
            Span::Short => 1,
            Span::Long => 2,
            Span::Far => 1_000,
        };
        Timeout::At(self.h.now() + ahead)
    }

    fn target(&self, target: Target) -> TaskRef {
        match target {
            Target::Live(id) => self.expected.task_ref(id),
            Target::Ended(id) => TaskRef {
                id,
                generation: self.expected.ended[&id],
            },
        }
    }

    /// Applies `op`, checks what it returns, and compares the whole state.
    fn apply(&mut self, op: Op) -> Option<Next> {
        let now = self.h.now();
        let mut next = None;
        match op {
            Op::Schedule => {
                let got = self.h.next();
                assert_eq!(got, self.expected.schedule(now), "what runs next");
                match got {
                    Next::Run(_) => {
                        if let Some(wake) = self.expected.returns() {
                            assert_eq!(self.h.op(|s, _| s.take_wake()), wake, "the wake");
                        }
                    }
                    Next::Exit(_) | Next::Deadlock => self.over = true,
                    Next::Idle(_) | Next::BeginShutdown | Next::Poll => {}
                }
                next = Some(got);
            }
            Op::Advance => self.h.set_time(now + 1),
            Op::Begin(cause) => assert_eq!(
                self.h.begin_shutdown(cause),
                self.expected.begin_shutdown(cause)
            ),
            Op::Spawn { daemon } => assert_eq!(
                self.h.op(|s, _| s.spawn(daemon)),
                self.expected.spawn(daemon)
            ),
            Op::Yield => assert_eq!(self.h.yield_now(), self.expected.yield_now(now)),
            Op::Terminate { uncaught } => {
                self.h.op(|s, _| s.terminate(uncaught));
                self.expected.terminate(uncaught);
            }
            Op::Park(span) => {
                let timeout = self.timeout(span);
                assert_eq!(self.h.park(timeout), self.expected.park(timeout, now));
            }
            Op::Unpark(target) => {
                let task = self.target(target);
                self.h.unpark(task);
                self.expected.unpark(task);
            }
            Op::Sleep(span) => {
                let Timeout::At(deadline) = self.timeout(span) else {
                    panic!("a sleep has a deadline");
                };
                assert_eq!(self.h.sleep(deadline), self.expected.sleep(deadline, now));
            }
            Op::Join(target, span) => {
                let task = self.target(target);
                let timeout = self.timeout(span);
                assert_eq!(
                    self.h.join(task, timeout),
                    self.expected.join(task, timeout, now)
                );
            }
            Op::Interrupt(target) => {
                let task = self.target(target);
                self.h.interrupt(task);
                self.expected.interrupt(task);
            }
            Op::InterruptUnstarted(target) => {
                let task = self.target(target);
                self.h.op(|s, _| s.interrupt_unstarted(task));
                self.expected.interrupt_unstarted(task);
            }
            Op::TakeInterrupt => assert_eq!(
                self.h.op(|s, _| s.take_interrupt()),
                self.expected.take_interrupt()
            ),
            Op::Enter(obj) => assert_eq!(self.h.enter(obj), self.expected.enter(obj)),
            Op::Exit(obj) => assert_eq!(self.h.exit(obj), self.expected.exit(obj)),
            Op::InlineEnter(obj) => {
                self.h.inline_enter(obj);
                let _ = self.expected.enter(obj);
            }
            Op::InlineExit(obj) => {
                self.h.inline_exit(obj);
                assert_eq!(self.expected.exit(obj), Ok(()));
            }
            Op::Wait(obj, span) => {
                let timeout = self.timeout(span);
                assert_eq!(self.h.wait(obj, timeout), self.expected.wait(obj, timeout));
            }
            Op::Notify(obj) => {
                assert_eq!(self.h.notify(obj), self.expected.notify(obj, false));
            }
            Op::NotifyAll(obj) => {
                assert_eq!(self.h.notify_all(obj), self.expected.notify(obj, true));
            }
            Op::Hash(obj) => {
                let hash = self.h.hash(obj);
                self.expected.hash(obj, hash);
            }
            Op::InitBegin(class) => {
                assert_eq!(self.h.init_begin(class), self.expected.init_begin(class));
            }
            Op::InitEnd(class) => {
                self.h.init_end(class);
                self.expected.init_end(class);
            }
            Op::AddHook(hook) => assert_eq!(
                self.h.op(|s, _| s.add_hook(HookId(hook))),
                self.expected.add_hook(hook)
            ),
            Op::RemoveHook(hook) => assert_eq!(
                self.h.op(|s, _| s.remove_hook(HookId(hook))),
                self.expected.remove_hook(hook)
            ),
            Op::StartHookThread { daemon } => assert_eq!(
                self.h.op(|s, _| s.start_hook_thread(daemon)),
                self.expected.start_hook_thread(daemon)
            ),
            Op::ExitProcess => assert_eq!(
                self.h.exit_process(EXIT_STATUS),
                self.expected.exit_process(EXIT_STATUS)
            ),
            Op::Signal => assert_eq!(
                self.h.op(|s, _| s.signal(SIGNAL)),
                self.expected.signal(SIGNAL)
            ),
            Op::Halt => {
                self.h.op(|s, _| s.halt(HALT_STATUS));
                self.expected.halt(HALT_STATUS);
            }
            Op::HooksFirst => assert_eq!(
                self.h.op(|s, _| s.hooks_first()),
                self.expected.hooks_first(now)
            ),
            Op::OthersReady => assert_eq!(
                self.h.op(|s, _| s.others_ready()),
                self.expected.others_ready(now)
            ),
            Op::IoBlock(wait, span) => {
                let timeout = self.timeout(span);
                assert_eq!(
                    self.h.io_block(wait, timeout),
                    self.expected.io_block(wait, timeout, now)
                );
            }
            Op::IoReady(target) => {
                let task = self.target(target);
                self.h.io_ready(task);
                self.expected.io_ready(task);
            }
            Op::HookAwaits => assert_eq!(
                self.h.op(|s, _| s.signal_a_hook_awaits()),
                self.expected.signal_a_hook_awaits(now)
            ),
        }
        self.expected.assert_matches(&self.h);
        next
    }

    /// Whether the running task holds a lock or initializes a class.
    fn holds_anything(&self, id: u32) -> bool {
        self.expected.objects.iter().any(|o| o.owner == Some(id))
            || self.expected.inits.values().any(|&(owner, _)| owner == id)
    }

    /// Every operation a correct caller can make now.
    fn enabled(&self) -> Vec<Op> {
        let mut ops = Vec::new();
        if self.over {
            return ops;
        }
        let x = &self.expected;
        ops.push(Op::Advance);
        // A poll or a wait of the backend ends a task's wait for I/O, whether a task runs or
        // none does.
        ops.extend(x.actors.keys().map(|&id| Op::IoReady(Target::Live(id))));
        ops.extend(x.ended.keys().map(|&id| Op::IoReady(Target::Ended(id))));
        let Some(me) = x.running else {
            ops.push(Op::Schedule);
            if x.began.is_none() {
                ops.push(Op::Begin(ShutdownCause::Signal(SIGNAL)));
                if x.actors.values().all(|a| a.daemon) {
                    ops.push(Op::Begin(ShutdownCause::Natural));
                }
            }
            return ops;
        };
        let actor = &x.actors[&me];
        // A poll or a wait that finds a signal begins the shutdown in the task that runs.
        if x.began.is_none() {
            ops.push(Op::Begin(ShutdownCause::Signal(SIGNAL)));
        }

        if x.actors.len() < TASKS {
            ops.extend([false, true].map(|daemon| Op::Spawn { daemon }));
        }
        ops.extend([Op::Yield, Op::TakeInterrupt]);
        ops.extend([Span::Never, Span::Past, Span::Short].map(Op::Park));
        ops.extend([Span::Past, Span::Short, Span::Long].map(Op::Sleep));
        for wait in [IoWait::Platform, IoWait::Virtual, IoWait::Queued] {
            ops.extend([Span::Never, Span::Past, Span::Short].map(|span| Op::IoBlock(wait, span)));
        }

        let live = x.actors.keys().map(|&id| Target::Live(id));
        let ended = x.ended.keys().map(|&id| Target::Ended(id));
        for target in live.chain(ended) {
            ops.extend([Op::Unpark(target), Op::Interrupt(target)]);
            ops.extend([Span::Never, Span::Short].map(|span| Op::Join(target, span)));
        }
        for (&id, other) in &x.actors {
            if !other.ran {
                ops.push(Op::InterruptUnstarted(Target::Live(id)));
            }
        }

        for obj in 0..OBJECTS {
            ops.extend([
                Op::Enter(obj),
                Op::Exit(obj),
                Op::Notify(obj),
                Op::NotifyAll(obj),
                Op::Hash(obj),
            ]);
            ops.extend([Span::Never, Span::Past, Span::Short].map(|span| Op::Wait(obj, span)));
            let word = self.h.word(obj);
            if word == 0 {
                ops.push(Op::InlineEnter(obj));
            }
            if word == super::monitor::tag_of(me) {
                ops.push(Op::InlineExit(obj));
            }
        }

        for class in 0..CLASSES {
            ops.push(Op::InitBegin(class));
            if x.inits.get(&class).is_some_and(|&(owner, _)| owner == me) {
                ops.push(Op::InitEnd(class));
            }
        }

        for hook in 1..=HOOKS {
            if !x.hooks.contains(&hook) {
                ops.push(Op::AddHook(hook));
            }
            ops.push(Op::RemoveHook(hook));
        }
        if actor.hook {
            ops.extend([false, true].map(|daemon| Op::StartHookThread { daemon }));
        }
        ops.extend([Op::ExitProcess, Op::Signal, Op::Halt]);
        if x.began.is_some() {
            ops.extend([Op::HooksFirst, Op::OthersReady, Op::HookAwaits]);
        }

        if !self.holds_anything(me) {
            ops.push(Op::Terminate { uncaught: false });
            if x.task_ref(me) == x.main {
                ops.push(Op::Terminate { uncaught: true });
            }
        }
        ops
    }

    /// Once the shutdown has begun, the process reaches its end when every task that runs
    /// finishes: with the first cause's status, or in a deadlock that a JVM would have too,
    /// where each hook left waits for something or called `System.exit`.
    fn assert_shutdown_reaches_exit(mut self) {
        let status = match self.expected.began.expect("the shutdown has begun") {
            ShutdownCause::Natural => None,
            ShutdownCause::Exit(status) => Some(status),
            ShutdownCause::Signal(signal) => Some(128 + signal),
        };
        for _ in 0..64 {
            let Some(me) = self.expected.running else {
                match self.apply(Op::Schedule) {
                    Some(Next::Run(_)) => {}
                    Some(Next::Idle(Some(deadline))) => self.h.set_time(deadline),
                    Some(Next::Poll) => {}
                    // What is left waits for I/O that may never come, as it may on a JVM.
                    Some(Next::Idle(None)) => {
                        self.assert_hooks_can_wait();
                        return;
                    }
                    Some(Next::Exit(got)) => {
                        assert!(
                            status.is_none_or(|status| got == status),
                            "the shutdown ends with status {got}, not its cause's"
                        );
                        return;
                    }
                    Some(Next::Deadlock) => {
                        self.assert_hooks_can_wait();
                        return;
                    }
                    other => panic!("the shutdown has begun, and then {other:?}"),
                }
                continue;
            };
            for obj in 0..OBJECTS {
                while self.expected.objects[obj].owner == Some(me) {
                    self.apply(Op::Exit(obj));
                }
            }
            for class in 0..CLASSES {
                if self.expected.inits.get(&class).is_some_and(|i| i.0 == me) {
                    self.apply(Op::InitEnd(class));
                }
            }
            self.apply(Op::Terminate { uncaught: false });
        }
        panic!("the shutdown does not reach its end");
    }

    /// Read from the model alone.
    fn assert_hooks_can_wait(&self) {
        for (id, task) in self.h.s.tasks.iter().filter(|(_, task)| task.hook) {
            let can = match task.state {
                State::Blocked(Block::Stopped(stop)) => {
                    stop == Stop::Exit && self.expected.exited.contains(&id)
                }
                State::Blocked(_) => true,
                State::Ready | State::Granted(_) | State::Running => false,
            };
            assert!(
                can,
                "the shutdown never reaches exit: hook task {id} is {:?}",
                task.state
            );
        }
    }
}

/// A call the model refuses by a panic.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
enum Refusal {
    EndHoldingALock,
    EndWhileInitializing,
    SecondRegistration,
    HookThreadFromNoHook,
    SignalOutOfRange,
}

impl Refusal {
    fn message(self) -> &'static str {
        match self {
            Refusal::EndHoldingALock => "a task that ends holds no lock",
            Refusal::EndWhileInitializing => "a task that ends initializes no class",
            Refusal::SecondRegistration => "the library registers a hook once",
            Refusal::HookThreadFromNoHook => "only a hook task starts a hook's thread",
            Refusal::SignalOutOfRange => "a signal number is between 1 and 64",
        }
    }

    fn applies(self, world: &World) -> bool {
        let x = &world.expected;
        let Some(me) = x.running else {
            return false;
        };
        match self {
            Refusal::EndHoldingALock => x.objects.iter().any(|o| o.owner == Some(me)),
            Refusal::EndWhileInitializing => {
                x.inits.values().any(|&(owner, _)| owner == me)
                    && x.objects.iter().all(|o| o.owner != Some(me))
            }
            Refusal::SecondRegistration => !x.hooks.is_empty(),
            Refusal::HookThreadFromNoHook => !x.actors[&me].hook,
            Refusal::SignalOutOfRange => x.began.is_none(),
        }
    }

    fn assert_refused(self, world: &World) {
        let mut h = world.h.clone();
        let hook = world.expected.hooks.first().copied();
        let refused = panic::catch_unwind(AssertUnwindSafe(|| match self {
            Refusal::EndHoldingALock | Refusal::EndWhileInitializing => h.terminate(),
            Refusal::SecondRegistration => h.add_hook(hook.expect("a hook is registered")),
            Refusal::HookThreadFromNoHook => {
                let _ = h.op(|s, _| s.start_hook_thread(false));
            }
            Refusal::SignalOutOfRange => {
                let _ = h.begin_shutdown(ShutdownCause::Signal(65));
            }
        }));
        let Err(payload) = refused else {
            panic!("{self:?} was not refused");
        };
        assert!(
            message(&*payload).contains(self.message()),
            "{self:?} failed another way: {}",
            message(&*payload)
        );
    }
}

fn message(payload: &(dyn Any + Send)) -> &str {
    payload
        .downcast_ref::<String>()
        .map(String::as_str)
        .or_else(|| payload.downcast_ref::<&str>().copied())
        .expect("a panic carries its message")
}

/// The operations of one search, printed if it fails.
struct Trace {
    scope: &'static str,
    ops: Vec<Op>,
}

impl Drop for Trace {
    fn drop(&mut self) {
        if std::thread::panicking() {
            eprintln!("scope {}, after its start: {:?}", self.scope, self.ops);
        }
    }
}

struct Scope {
    name: &'static str,
    /// The operations that lead from a new world to the start.
    start: fn(&mut World),
    /// The methods searched.
    methods: &'static [&'static str],
    depth: u8,
}

/// Each refusal is tried this often, because each try prints its panic.
const REFUSAL_TRIES: u8 = 2;

struct Search<'a> {
    scope: &'a Scope,
    /// Each state with the most operations that have been searched from it.
    seen: HashMap<Box<[u8]>, u8>,
    applied: BTreeSet<&'static str>,
    refusals: HashMap<Refusal, u8>,
    trace: Trace,
}

impl Search<'_> {
    fn from(&mut self, world: &World, left: u8) {
        for op in world.enabled() {
            if !self.scope.methods.contains(&op.method()) {
                continue;
            }
            self.trace.ops.push(op);
            let mut after = world.clone();
            after.apply(op);
            self.applied.insert(op.method());
            let deeper = left - 1;
            let key = key::of(&after);
            let searched = self.seen.get(&key).copied();
            if searched.is_none_or(|searched| searched < deeper) {
                self.seen.insert(key, deeper);
                if searched.is_none() {
                    self.check_state(&after);
                }
                if deeper > 0 {
                    self.from(&after, deeper);
                }
            }
            self.trace.ops.pop();
        }
    }

    /// What holds in a state, beyond what each operation checks.
    fn check_state(&mut self, world: &World) {
        if world.over {
            return;
        }
        if world.expected.began.is_some() && world.h.s.shutdown.halted.is_none() {
            world.clone().assert_shutdown_reaches_exit();
        }
        for refusal in [
            Refusal::EndHoldingALock,
            Refusal::EndWhileInitializing,
            Refusal::SecondRegistration,
            Refusal::HookThreadFromNoHook,
            Refusal::SignalOutOfRange,
        ] {
            let tries = self.refusals.entry(refusal).or_default();
            if *tries < REFUSAL_TRIES && refusal.applies(world) {
                *tries += 1;
                refusal.assert_refused(world);
            }
        }
    }
}

fn search(scope: &Scope) {
    let mut world = World::new();
    (scope.start)(&mut world);
    let mut search = Search {
        scope,
        seen: HashMap::new(),
        applied: BTreeSet::new(),
        refusals: HashMap::new(),
        trace: Trace {
            scope: scope.name,
            ops: Vec::new(),
        },
    };
    search.seen.insert(key::of(&world), scope.depth);
    search.from(&world, scope.depth);
    println!(
        "scope {}: depth {}, {} states",
        scope.name,
        scope.depth,
        search.seen.len()
    );
    let listed: BTreeSet<&str> = scope.methods.iter().copied().collect();
    assert_eq!(search.applied, listed, "the search applies what it lists");
}

/// Main and two tasks that have not run.
fn three_tasks(world: &mut World) {
    world.apply(Op::Spawn { daemon: false });
    world.apply(Op::Spawn { daemon: false });
}

/// Main yields to task 1 and task 2, which run `first` and `second` and block.
fn blocked(world: &mut World, first: Op, second: Op) {
    three_tasks(world);
    for op in [Op::Yield, Op::Schedule, first, Op::Schedule, second] {
        world.apply(op);
    }
    world.apply(Op::Schedule);
}

const MONITORS: Scope = Scope {
    name: "monitors",
    start: three_tasks,
    methods: &[
        "schedule",
        "advance",
        "yield_now",
        "monitor_enter",
        "monitor_exit",
        "wait",
        "notify",
        "notify_all",
        "interrupt",
        "terminate",
    ],
    depth: 9,
};

/// Task 1 and task 2 wait on object 0.
const WAITERS: Scope = Scope {
    name: "waiters",
    start: |world| {
        three_tasks(world);
        for op in [
            Op::Yield,
            Op::Schedule,
            Op::Enter(0),
            Op::Wait(0, Span::Short),
            Op::Schedule,
            Op::Enter(0),
            Op::Wait(0, Span::Never),
            Op::Schedule,
        ] {
            world.apply(op);
        }
    },
    methods: MONITORS.methods,
    depth: 8,
};

const WORDS: Scope = Scope {
    name: "words",
    start: three_tasks,
    methods: &[
        "schedule",
        "yield_now",
        "monitor_enter",
        "monitor_exit",
        "inline_enter",
        "inline_exit",
        "identity_hash",
        "wait",
        "notify",
    ],
    depth: 9,
};

/// Main holds object 0 one short of the deepest thin lock.
const THIN_LIMIT: Scope = Scope {
    name: "thin-limit",
    start: |world| {
        world.apply(Op::Spawn { daemon: false });
        for _ in 0..super::monitor::THIN_MAX - 1 {
            world.apply(Op::Enter(0));
        }
    },
    methods: WORDS.methods,
    depth: 7,
};

const WAKES: Scope = Scope {
    name: "wakes",
    start: three_tasks,
    methods: &[
        "schedule",
        "advance",
        "yield_now",
        "spawn",
        "park",
        "unpark",
        "sleep",
        "join",
        "interrupt",
        "interrupt_unstarted",
        "take_interrupt",
        "terminate",
    ],
    depth: 7,
};

/// Task 1 parks and task 2 sleeps.
const SLEEPERS: Scope = Scope {
    name: "sleepers",
    start: |world| blocked(world, Op::Park(Span::Short), Op::Sleep(Span::Short)),
    methods: WAKES.methods,
    depth: 7,
};

/// Task 1 sleeps beside 33 cancelled timers, as many stale entries as the heap may hold.
const TIMER_LIMIT: Scope = Scope {
    name: "timer-limit",
    start: |world| {
        blocked(world, Op::Sleep(Span::Short), Op::Park(Span::Far));
        for _ in 0..super::timers::STALE_SLACK {
            for op in [
                Op::Unpark(Target::Live(2)),
                Op::Yield,
                Op::Schedule,
                Op::Park(Span::Far),
                Op::Schedule,
            ] {
                world.apply(op);
            }
        }
        world.apply(Op::Unpark(Target::Live(2)));
        assert_eq!(world.h.s.timers.len(), super::timers::STALE_SLACK + 2);
    },
    methods: WAKES.methods,
    depth: 6,
};

const CLASS_INIT: Scope = Scope {
    name: "class-init",
    start: three_tasks,
    methods: &[
        "schedule",
        "yield_now",
        "init_begin",
        "init_end",
        "interrupt",
        "park",
        "terminate",
    ],
    depth: 10,
};

/// One hook is registered and a second task has not run.
const SHUTDOWN: Scope = Scope {
    name: "shutdown",
    start: |world| {
        world.apply(Op::AddHook(1));
        world.apply(Op::Spawn { daemon: false });
    },
    methods: &[
        "schedule",
        "yield_now",
        "spawn",
        "terminate",
        "add_hook",
        "remove_hook",
        "begin_shutdown",
        "start_hook_thread",
        "exit",
        "signal",
        "halt",
        "monitor_enter",
        "hooks_first",
        "others_ready",
        "signal_a_hook_awaits",
    ],
    depth: 8,
};

/// Every operation together, to a shallow depth. No hook task runs this soon.
const ALL: Scope = Scope {
    name: "all",
    start: three_tasks,
    methods: &[
        "schedule",
        "advance",
        "begin_shutdown",
        "spawn",
        "yield_now",
        "terminate",
        "park",
        "unpark",
        "sleep",
        "join",
        "interrupt",
        "interrupt_unstarted",
        "take_interrupt",
        "monitor_enter",
        "monitor_exit",
        "inline_enter",
        "inline_exit",
        "wait",
        "notify",
        "notify_all",
        "identity_hash",
        "init_begin",
        "init_end",
        "add_hook",
        "remove_hook",
        "exit",
        "signal",
        "halt",
        "io_block",
        "io_ready",
    ],
    depth: 5,
};

const IO: Scope = Scope {
    name: "io",
    start: three_tasks,
    methods: &[
        "schedule",
        "advance",
        "yield_now",
        "io_block",
        "io_ready",
        "interrupt",
        "take_interrupt",
        "sleep",
        "terminate",
    ],
    depth: 7,
};

const SCOPES: [&Scope; 11] = [
    &MONITORS,
    &WAITERS,
    &WORDS,
    &THIN_LIMIT,
    &WAKES,
    &SLEEPERS,
    &TIMER_LIMIT,
    &CLASS_INIT,
    &SHUTDOWN,
    &IO,
    &ALL,
];

#[cfg(test)]
mod tests;
