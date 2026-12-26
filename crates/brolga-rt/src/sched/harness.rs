//! A scheduler with a fake clock and a table of lock words, which checks every invariant after
//! each call.

use std::{cell::Cell, collections::BTreeMap, rc::Rc};

use super::{
    Clock, HookId, HookStart, InitKey, InitStart, IoWait, LockWord, Nanos, Next, NotOwner, ObjRef,
    Outcome, Scheduler, ShutdownCause, TaskRef, Timeout, WaitFor, Wake,
};

#[derive(Clone, Default)]
pub(super) struct FakeClock(Rc<Cell<Nanos>>);

/// The time is not part of a scheduler's state: the explorer's key counts deadlines from it.
impl std::hash::Hash for FakeClock {
    fn hash<H: std::hash::Hasher>(&self, _: &mut H) {}
}

impl Clock for FakeClock {
    fn now(&self) -> Nanos {
        self.0.get()
    }
}

pub(super) struct Harness {
    pub(super) s: Scheduler<FakeClock>,
    clock: FakeClock,
    pub(super) words: Vec<u32>,
    pub(super) last_hash: u32,
}

/// A copy with its own clock, so that the two run apart.
impl Clone for Harness {
    fn clone(&self) -> Self {
        let clock = FakeClock(Rc::new(Cell::new(self.now())));
        let mut s = self.s.clone();
        s.clock = clock.clone();
        Self {
            s,
            clock,
            words: self.words.clone(),
            last_hash: self.last_hash,
        }
    }
}

impl Harness {
    pub(super) fn new() -> Self {
        Self::with_id_bits(super::ID_BITS)
    }

    pub(super) fn with_id_bits(bits: u32) -> Self {
        let clock = FakeClock::default();
        let h = Self {
            s: Scheduler::with_id_bits(clock.clone(), bits),
            clock,
            words: Vec::new(),
            last_hash: 0,
        };
        h.check();
        h
    }

    pub(super) fn check(&self) {
        self.s.check();
        let mut thin = BTreeMap::<u32, u32>::new();
        for (index, &word) in self.words.iter().enumerate() {
            self.s.check_word(ObjRef(index), word);
            if let LockWord::Thin { owner, .. } = LockWord::decode(word) {
                *thin.entry(owner).or_default() += 1;
            }
        }
        for (id, task) in self.s.tasks.iter() {
            assert_eq!(
                task.thin_locks,
                thin.get(&id).copied().unwrap_or(0),
                "task {id}'s thin locks"
            );
        }
    }

    /// Runs `f` on the scheduler and the lock words, then checks every invariant.
    pub(super) fn op<R>(
        &mut self,
        f: impl FnOnce(&mut Scheduler<FakeClock>, &mut [u32]) -> R,
    ) -> R {
        let result = f(&mut self.s, &mut self.words);
        self.check();
        result
    }

    pub(super) fn object(&mut self) -> usize {
        self.words.push(0);
        self.words.len() - 1
    }

    pub(super) fn word(&self, obj: usize) -> u32 {
        self.words[obj]
    }

    /// `System.identityHashCode`, as the collector answers it: from an unlocked word, or from
    /// the scheduler's record for a lock word. Hashes count up from 1.
    pub(super) fn hash(&mut self, obj: usize) -> u32 {
        let mut last = self.last_hash;
        let mut next = || {
            last += 1;
            last
        };
        let word = &mut self.words[obj];
        let hash = match super::monitor::unlocked_hash(word, &mut next) {
            Some(hash) => hash,
            None => self.s.identity_hash(ObjRef(obj), word, next),
        };
        self.last_hash = last;
        self.check();
        hash
    }

    pub(super) fn now(&self) -> Nanos {
        self.clock.0.get()
    }

    pub(super) fn set_time(&mut self, now: Nanos) {
        assert!(now >= self.now(), "the clock is monotonic");
        self.clock.0.set(now);
    }

    pub(super) fn me(&self) -> TaskRef {
        self.s.running()
    }

    pub(super) fn spawn(&mut self) -> TaskRef {
        self.op(|s, _| s.spawn(false)).expect("ids are free")
    }

    pub(super) fn spawn_daemon(&mut self) -> TaskRef {
        self.op(|s, _| s.spawn(true)).expect("ids are free")
    }

    pub(super) fn next(&mut self) -> Next {
        self.op(|s, _| s.schedule())
    }

    /// Schedules and expects `task` to run, with no wake to read.
    pub(super) fn run(&mut self, task: TaskRef) {
        assert_eq!(self.next(), Next::Run(task));
    }

    /// Schedules and expects `task` to run and read `wake`.
    pub(super) fn resume(&mut self, task: TaskRef, wake: Wake) {
        self.run(task);
        assert_eq!(self.op(|s, _| s.take_wake()), wake);
    }

    /// The first entry compiled code makes without a call: it writes the thin word and counts
    /// the lock in the running task's count.
    pub(super) fn inline_enter(&mut self, obj: usize) {
        assert_eq!(
            self.words[obj], 0,
            "the inline path takes only an unlocked word"
        );
        let me = self.s.me();
        self.words[obj] = LockWord::Thin {
            owner: me,
            count: 1,
        }
        .encode();
        self.s.tasks[me].thin_locks += 1;
        self.check();
    }

    /// The final exit compiled code makes without a call: it clears a thin word held once and
    /// uncounts the lock.
    pub(super) fn inline_exit(&mut self, obj: usize) {
        let me = self.s.me();
        assert_eq!(
            LockWord::decode(self.words[obj]),
            LockWord::Thin {
                owner: me,
                count: 1
            }
        );
        self.words[obj] = 0;
        self.s.tasks[me].thin_locks -= 1;
        self.check();
    }

    pub(super) fn yield_now(&mut self) -> bool {
        self.op(|s, _| s.yield_now())
    }

    pub(super) fn park(&mut self, timeout: Timeout) -> Outcome {
        self.op(|s, _| s.park(timeout))
    }

    pub(super) fn unpark(&mut self, task: TaskRef) {
        self.op(|s, _| s.unpark(task));
    }

    pub(super) fn sleep(&mut self, deadline: Nanos) -> Outcome {
        self.op(|s, _| s.sleep(deadline))
    }

    pub(super) fn join(&mut self, target: TaskRef, timeout: Timeout) -> Outcome {
        self.op(|s, _| s.join(target, timeout))
    }

    pub(super) fn interrupt(&mut self, task: TaskRef) {
        self.op(|s, _| s.interrupt(task));
    }

    pub(super) fn terminate(&mut self) {
        self.op(|s, _| s.terminate(false));
    }

    pub(super) fn io_block(&mut self, wait: IoWait, timeout: Timeout) -> Outcome {
        self.op(|s, _| s.io_block(wait, timeout))
    }

    pub(super) fn io_ready(&mut self, task: TaskRef) {
        self.op(|s, _| s.io_ready(task));
    }

    pub(super) fn enter(&mut self, obj: usize) -> Outcome {
        self.op(|s, words| s.monitor_enter(ObjRef(obj), &mut words[obj]))
    }

    pub(super) fn exit(&mut self, obj: usize) -> Result<(), NotOwner> {
        self.op(|s, words| s.monitor_exit(ObjRef(obj), &mut words[obj]))
    }

    pub(super) fn wait(&mut self, obj: usize, timeout: Timeout) -> Result<Outcome, NotOwner> {
        self.op(|s, words| s.wait(ObjRef(obj), &mut words[obj], timeout, WaitFor::Notification))
    }

    pub(super) fn notify(&mut self, obj: usize) -> Result<(), NotOwner> {
        self.op(|s, words| s.notify(ObjRef(obj), words[obj]))
    }

    pub(super) fn notify_all(&mut self, obj: usize) -> Result<(), NotOwner> {
        self.op(|s, words| s.notify_all(ObjRef(obj), words[obj]))
    }

    pub(super) fn holds(&self, obj: usize) -> bool {
        self.s.holds_lock(ObjRef(obj), self.words[obj])
    }

    pub(super) fn init_begin(&mut self, key: usize) -> InitStart {
        self.op(|s, _| s.init_begin(InitKey(key)))
    }

    pub(super) fn init_end(&mut self, key: usize) {
        self.op(|s, _| s.init_end(InitKey(key)));
    }

    pub(super) fn add_hook(&mut self, hook: u64) {
        self.op(|s, _| s.add_hook(HookId(hook)))
            .expect("registration is open");
    }

    pub(super) fn begin_shutdown(&mut self, cause: ShutdownCause) -> Option<Vec<HookStart>> {
        self.op(|s, _| s.begin_shutdown(cause))
    }

    pub(super) fn exit_process(&mut self, status: i32) -> Option<Vec<HookStart>> {
        self.op(|s, _| s.exit(status))
    }
}

/// The hook tasks a winning shutdown started.
pub(super) fn hook_tasks(started: Option<Vec<HookStart>>) -> Vec<TaskRef> {
    started
        .expect("this call wins the shutdown")
        .into_iter()
        .map(|(_, task)| task.expect("the hook's task starts"))
        .collect()
}
