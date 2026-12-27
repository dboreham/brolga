use std::collections::BTreeSet;

use super::{
    ALL, CLASS_INIT, IO, MONITORS, Op, SCOPES, SHUTDOWN, SLEEPERS, Span, THIN_LIMIT, TIMER_LIMIT,
    Target, WAITERS, WAKES, WORDS, World, key, search, three_tasks,
};
use crate::sched::{LockWord, ObjRef, ShutdownCause, State, Wake};

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_on_monitors() {
    search(&MONITORS);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_beside_waiters() {
    search(&WAITERS);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_on_lock_words() {
    search(&WORDS);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_at_the_thin_lock_limit() {
    search(&THIN_LIMIT);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_of_wakes() {
    search(&WAKES);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_beside_sleepers() {
    search(&SLEEPERS);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_at_the_timer_heap_limit() {
    search(&TIMER_LIMIT);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_of_class_initialization() {
    search(&CLASS_INIT);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_of_shutdown() {
    search(&SHUTDOWN);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_of_io_waits() {
    search(&IO);
}

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_sequence_of_all_operations() {
    search(&ALL);
}

/// The names of the functions in `source`, outside its tests, that are declared `visibility`
/// and take `&mut self`.
fn mutators(source: &str, visibility: &str) -> Vec<String> {
    let code = source.split("\n#[cfg(test)]\nmod tests").next().unwrap();
    code.split(&format!("{visibility} fn "))
        .skip(1)
        .filter_map(|rest| {
            let (head, parameters) = rest.split_once('(')?;
            let name = head.split('<').next()?;
            parameters
                .trim_start()
                .starts_with("&mut self")
                .then(|| name.to_owned())
        })
        .collect()
}

/// The scheduler's operations that no scope lists, and where they run.
const ELSEWHERE: [(&str, &str); 2] = [
    (
        "load_thin_locks",
        "inline_enter and inline_exit write the count it loads",
    ),
    ("take_wake", "schedule reads the wake of the task it runs"),
];

/// The harness's methods that make no operation of their own.
const HARNESS_HELPERS: [&str; 2] = ["op", "object"];

/// The harness's methods that are named otherwise than the operation they make.
const HARNESS_NAMES: [(&str, &str); 9] = [
    ("set_time", "advance"),
    ("next", "schedule"),
    ("run", "schedule"),
    ("resume", "schedule"),
    ("spawn_daemon", "spawn"),
    ("enter", "monitor_enter"),
    ("exit", "monitor_exit"),
    ("exit_process", "exit"),
    ("hash", "identity_hash"),
];

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_operation_is_searched() {
    let listed: BTreeSet<&str> = SCOPES.iter().flat_map(|s| s.methods).copied().collect();
    let runs = |name: &str| listed.contains(name) || ELSEWHERE.iter().any(|&(n, _)| n == name);

    let scheduler: Vec<String> = [
        include_str!("../mod.rs"),
        include_str!("../monitor.rs"),
        include_str!("../init.rs"),
        include_str!("../shutdown.rs"),
    ]
    .iter()
    .flat_map(|source| mutators(source, "pub(crate)"))
    .collect();
    for name in &scheduler {
        assert!(runs(name), "no scope searches the scheduler's `{name}`");
    }

    for name in mutators(include_str!("../harness.rs"), "pub(super)") {
        if HARNESS_HELPERS.contains(&name.as_str()) {
            continue;
        }
        let operation = HARNESS_NAMES
            .iter()
            .find(|&&(harness, _)| harness == name)
            .map_or(name.as_str(), |&(_, operation)| operation);
        assert!(runs(operation), "no scope searches the harness's `{name}`");
    }

    // The scan sees every method the scopes list, so it is not passing on an empty set.
    for &name in &listed {
        let clock_or_inline = matches!(name, "advance" | "inline_enter" | "inline_exit");
        assert!(
            clock_or_inline || scheduler.iter().any(|n| n == name),
            "`{name}` is listed but is no scheduler method"
        );
    }
}

/// Each `(file::Struct, field)` declared in `source`, outside its tests.
fn fields(file: &str, source: &str) -> Vec<(String, String)> {
    let code = source.split("\n#[cfg(test)]\nmod tests").next().unwrap();
    let mut found = Vec::new();
    let mut within: Option<String> = None;
    for line in code.lines() {
        let line = line.trim();
        let declaration = line.trim_start_matches("pub(super) ");
        let declaration = declaration.trim_start_matches("pub(crate) ");
        if let Some(rest) = declaration.strip_prefix("struct ") {
            if line.ends_with('{') {
                let name = rest.split(['<', ' ']).next().unwrap();
                within = Some(format!("{file}::{name}"));
            }
        } else if line == "}" {
            within = None;
        } else if let Some(name) = &within
            && !line.starts_with("//")
            && let Some((field, _)) = declaration.split_once(':')
        {
            found.push((name.clone(), field.to_owned()));
        }
    }
    found
}

/// A state with a record, an entrant, a live and a stale timer, an initialization with a waiter,
/// a registered hook and a hashed object.
fn rich() -> World {
    let mut world = World::new();
    three_tasks(&mut world);
    for op in [
        Op::AddHook(1),
        Op::Hash(1),
        Op::InitBegin(0),
        Op::Enter(0),
        Op::Yield,
        Op::Schedule,
        Op::Park(Span::Short),
        Op::Schedule,
        Op::InitBegin(0),
        Op::Schedule,
        Op::Unpark(Target::Live(1)),
        Op::Yield,
        Op::Schedule,
        Op::Enter(0),
        Op::Schedule,
        Op::Sleep(Span::Long),
    ] {
        world.apply(op);
    }
    world
}

/// Whether changing the field changes the key.
#[derive(Clone, Copy, PartialEq)]
enum Key {
    Changes,
    /// The field only counts up, and the search compares what it counted by other means.
    Ignores,
}

type Perturb = fn(&mut World);

macro_rules! task {
    ($w:ident) => {
        $w.h.s.tasks[0]
    };
}

macro_rules! monitor {
    ($w:ident) => {
        *$w.h.s.monitors.values_mut().next().expect("a record")
    };
}

macro_rules! init {
    ($w:ident) => {
        $w.h.s.inits.values_mut().next().expect("an initialization")
    };
}

#[rustfmt::skip]
const PERTURBATIONS: &[(&str, &str, Key, Perturb)] = &[
    ("mod::TaskRef", "id", Key::Changes, |w| w.h.s.main.id = 3),
    ("mod::TaskRef", "generation", Key::Changes, |w| w.h.s.main.generation = 99),

    ("mod::Scheduler", "clock", Key::Changes, |w| w.h.set_time(w.h.now() + 1)),
    ("mod::Scheduler", "tasks", Key::Changes, |w| { w.h.s.tasks.values_mut().last().unwrap().permit = true }),
    ("mod::Scheduler", "next_generation", Key::Ignores, |w| w.h.s.next_generation += 1),
    ("mod::Scheduler", "running", Key::Changes, |w| w.h.s.running = Some(w.h.s.main)),
    ("mod::Scheduler", "main", Key::Changes, |w| w.h.s.main.id = 1),
    ("mod::Scheduler", "ready", Key::Changes, |w| w.h.s.ready.perturb("len")),
    ("mod::Scheduler", "timers", Key::Changes, |w| w.h.s.timers.perturb("heap")),
    ("mod::Scheduler", "monitors", Key::Changes, |w| w.h.s.monitors.perturb("slots")),
    ("mod::Scheduler", "inits", Key::Changes, |w| w.h.s.inits.clear()),
    ("mod::Scheduler", "non_daemons", Key::Changes, |w| w.h.s.non_daemons += 1),
    ("mod::Scheduler", "shutdown", Key::Changes, |w| w.h.s.shutdown.hooks.clear()),
    ("mod::Scheduler", "io_blocked", Key::Changes, |w| w.h.s.io_blocked += 1),
    ("mod::Scheduler", "round", Key::Changes, |w| w.h.s.round += 1),
    ("mod::Scheduler", "slept", Key::Changes, |w| w.h.s.slept = true),
    ("mod::Scheduler", "queues", Key::Changes, |w| w.h.s.queues.registered = true),

    ("queue::Queues", "waiters", Key::Changes, |w| w.h.s.queues.waiters.perturb("len")),
    ("queue::Queues", "registered", Key::Changes, |w| w.h.s.queues.registered = true),
    ("queue::Queues", "allocated", Key::Changes, |w| w.h.s.queues.allocated = true),
    ("queue::Queues", "pays", Key::Changes, |w| w.h.s.queues.pays = true),
    ("queue::Queues", "collected_at_rest", Key::Changes, |w| w.h.s.queues.collected_at_rest = true),

    ("mod::Task", "generation", Key::Changes, |w| task!(w).generation = 99),
    ("mod::Task", "daemon", Key::Changes, |w| task!(w).daemon = true),
    ("mod::Task", "hook", Key::Changes, |w| task!(w).hook = true),
    ("mod::Task", "state", Key::Changes, |w| task!(w).state = State::Ready),
    ("mod::Task", "timer", Key::Changes, |w| task!(w).timer = None),
    ("mod::Task", "wake", Key::Changes, |w| task!(w).wake = Some(Wake::Joined)),
    ("mod::Task", "clear_interrupt", Key::Changes, |w| task!(w).clear_interrupt = true),
    ("mod::Task", "interrupted", Key::Changes, |w| task!(w).interrupted = true),
    ("mod::Task", "permit", Key::Changes, |w| task!(w).permit = true),
    ("mod::Task", "ends_park", Key::Changes, |w| task!(w).ends_park = true),
    ("mod::Task", "interruptible_wake", Key::Changes, |w| task!(w).interruptible_wake = true),
    ("mod::Task", "link", Key::Changes, |w| task!(w).link.perturb("prev")),
    ("mod::Task", "joiners", Key::Changes, |w| task!(w).joiners.perturb("len")),
    ("mod::Task", "owned_monitors", Key::Changes, |w| task!(w).owned_monitors += 1),
    ("mod::Task", "thin_locks", Key::Changes, |w| task!(w).thin_locks += 1),
    ("mod::Task", "owned_inits", Key::Changes, |w| task!(w).owned_inits += 1),

    ("monitor::Monitor", "obj", Key::Changes, |w| (monitor!(w)).obj = ObjRef(9)),
    ("monitor::Monitor", "hash", Key::Changes, |w| (monitor!(w)).hash = 9),
    ("monitor::Monitor", "owner", Key::Changes, |w| (monitor!(w)).owner = None),
    ("monitor::Monitor", "count", Key::Changes, |w| (monitor!(w)).count += 1),
    ("monitor::Monitor", "grant", Key::Changes, |w| (monitor!(w)).grant = true),
    ("monitor::Monitor", "entry", Key::Changes, |w| (monitor!(w)).entry.perturb("head")),
    ("monitor::Monitor", "waiters", Key::Changes, |w| (monitor!(w)).waiters.perturb("tail")),

    ("slab::Slab", "slots", Key::Changes, |w| w.h.s.tasks.perturb("slots")),
    ("slab::Slab", "free", Key::Changes, |w| w.h.s.tasks.perturb("free")),
    ("slab::Slab", "limit", Key::Changes, |w| w.h.s.tasks.perturb("limit")),

    ("list::List", "head", Key::Changes, |w| w.h.s.ready.perturb("head")),
    ("list::List", "tail", Key::Changes, |w| w.h.s.ready.perturb("tail")),
    ("list::List", "len", Key::Changes, |w| w.h.s.ready.perturb("len")),
    ("list::Link", "prev", Key::Changes, |w| task!(w).link.perturb("prev")),
    ("list::Link", "next", Key::Changes, |w| task!(w).link.perturb("next")),
    ("list::Link", "list", Key::Changes, |w| task!(w).link.perturb("list")),

    ("timers::Entry", "deadline", Key::Changes, |w| w.h.s.timers.perturb("deadline")),
    ("timers::Entry", "seq", Key::Changes, |w| w.h.s.timers.perturb("seq")),
    ("timers::Entry", "task", Key::Changes, |w| w.h.s.timers.perturb("task")),
    ("timers::Timers", "heap", Key::Changes, |w| w.h.s.timers.perturb("heap")),
    ("timers::Timers", "live", Key::Changes, |w| w.h.s.timers.perturb("live")),
    ("timers::Timers", "next_seq", Key::Ignores, |w| w.h.s.timers.perturb("next_seq")),

    ("init::Entry", "owner", Key::Changes, |w| (init!(w)).owner.id = 3),
    ("init::Entry", "waiters", Key::Changes, |w| (init!(w)).waiters.perturb("len")),

    ("shutdown::State", "hooks", Key::Changes, |w| w.h.s.shutdown.hooks.clear()),
    ("shutdown::State", "began", Key::Changes, |w| w.h.s.shutdown.began = Some(ShutdownCause::Natural)),
    ("shutdown::State", "hooks_running", Key::Changes, |w| w.h.s.shutdown.hooks_running += 1),
    ("shutdown::State", "halted", Key::Changes, |w| w.h.s.shutdown.halted = Some(1)),
    ("shutdown::State", "main_failed", Key::Changes, |w| w.h.s.shutdown.main_failed = true),

    ("harness::Harness", "s", Key::Changes, |w| w.h.s.non_daemons += 1),
    ("harness::Harness", "clock", Key::Changes, |w| w.h.set_time(w.h.now() + 1)),
    ("harness::Harness", "words", Key::Changes, |w| w.h.words[0] = LockWord::Unlocked.encode()),
    ("harness::Harness", "last_hash", Key::Ignores, |w| w.h.last_hash += 1),
];

#[test]
#[cfg_attr(miri, ignore = "safe code only, and slow to interpret")]
fn every_field_of_the_model_reaches_the_key() {
    let declared: BTreeSet<(String, String)> = [
        ("mod", include_str!("../mod.rs")),
        ("monitor", include_str!("../monitor.rs")),
        ("slab", include_str!("../slab.rs")),
        ("list", include_str!("../list.rs")),
        ("timers", include_str!("../timers.rs")),
        ("init", include_str!("../init.rs")),
        ("shutdown", include_str!("../shutdown.rs")),
        ("harness", include_str!("../harness.rs")),
        ("queue", include_str!("../queue.rs")),
    ]
    .iter()
    .flat_map(|&(file, source)| fields(file, source))
    .collect();
    let perturbed: BTreeSet<(String, String)> = PERTURBATIONS
        .iter()
        .map(|&(name, field, ..)| (name.to_owned(), field.to_owned()))
        .collect();
    assert_eq!(declared, perturbed, "every field has a perturbation");

    let base = rich();
    assert!(!base.h.s.inits.is_empty() && base.h.s.monitors.live() == 1);
    assert!(base.h.s.tasks[0].timer.is_some() && base.h.s.timers.len() > 1);
    assert!(
        !base.h.s.monitors[0].entry.is_empty(),
        "the record has an entrant"
    );
    let before = key::of(&base);
    assert_eq!(before, key::of(&base.clone()), "a copy has the same key");
    for &(name, field, expected, perturb) in PERTURBATIONS {
        let mut world = base.clone();
        perturb(&mut world);
        let changed = key::of(&world) != before;
        assert_eq!(changed, expected == Key::Changes, "{name}.{field}");
    }
}
