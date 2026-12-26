//! What the scheduler must do, kept from the operations alone.
//!
//! It holds tasks, monitors and queues as plain vectors and follows the rules of the module
//! documentation and `Object.wait` with none of the model's words, records, links or timer heap.
//! [`Expected::assert_matches`] compares the two after each operation, so a wrong return value,
//! wake, order or owner fails even when the model is consistent with itself.

use std::{
    collections::{BTreeMap, BTreeSet},
    mem,
};

use super::super::{
    Block, IdsExhausted, InitKey, InitStart, IoWait, ListId, LockWord, Nanos, Next, NotOwner,
    Outcome, ShutdownCause, State, Stop, TaskRef, Timeout, Wake,
    harness::Harness,
    shutdown::{HookId, HookStart, ShutdownStarted},
};

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
pub(super) enum On {
    Park,
    Sleep,
    Join(TaskRef),
    Wait { obj: usize, saved: u32 },
    Enter { obj: usize, saved: u32 },
    Init(usize),
    Io(IoWait),
    Stopped(Stop),
}

/// A block a task has not returned from.
#[derive(Clone, Copy, Hash)]
pub(super) struct Pending {
    pub(super) on: On,
    /// What the task reads when it returns. A queued entrant has it before its grant.
    pub(super) wake: Option<Wake>,
    pub(super) deadline: Option<Nanos>,
    /// Orders timers with one deadline and joiners of one task.
    pub(super) order: u64,
}

#[derive(Clone, Hash)]
pub(super) struct Actor {
    pub(super) generation: u64,
    pub(super) daemon: bool,
    pub(super) hook: bool,
    pub(super) ran: bool,
    pub(super) interrupted: bool,
    pub(super) permit: bool,
    pub(super) pending: Option<Pending>,
}

#[derive(Clone, Default, Hash)]
pub(super) struct Object {
    pub(super) owner: Option<u32>,
    pub(super) count: u32,
    pub(super) entry: Vec<u32>,
    pub(super) waiters: Vec<u32>,
    /// The identity hash, 0 until one is asked for.
    pub(super) hash: u32,
}

#[derive(Clone, Hash)]
pub(super) struct Expected {
    ids: u32,
    pub(super) actors: BTreeMap<u32, Actor>,
    /// The last task to end under each id.
    pub(super) ended: BTreeMap<u32, u64>,
    pub(super) ready: Vec<u32>,
    pub(super) running: Option<u32>,
    pub(super) objects: Vec<Object>,
    /// Each class being initialized, with its initializer and its waiters.
    pub(super) inits: BTreeMap<usize, (u32, Vec<u32>)>,
    pub(super) hooks: Vec<u64>,
    pub(super) began: Option<ShutdownCause>,
    halted: Option<i32>,
    pub(super) main: TaskRef,
    main_failed: bool,
    /// The tasks that called `System.exit`, by id.
    pub(super) exited: BTreeSet<u32>,
    pub(super) next_generation: u64,
    pub(super) next_order: u64,
    /// How many ready tasks run before the next poll.
    round: usize,
    /// The last answer was [`Next::Idle`].
    slept: bool,
}

impl Expected {
    /// A scheduler with `ids` task ids whose main task runs, and `objects` unlocked objects.
    pub(super) fn new(ids: u32, objects: usize) -> Self {
        let mut expected = Self {
            ids,
            actors: BTreeMap::new(),
            ended: BTreeMap::new(),
            ready: Vec::new(),
            running: None,
            objects: vec![Object::default(); objects],
            inits: BTreeMap::new(),
            hooks: Vec::new(),
            began: None,
            halted: None,
            main: TaskRef {
                id: 0,
                generation: 0,
            },
            main_failed: false,
            exited: BTreeSet::new(),
            next_generation: 0,
            next_order: 0,
            round: 0,
            slept: false,
        };
        expected.spawn(false).expect("main has an id");
        assert_eq!(expected.schedule(0), Next::Run(expected.main));
        expected
    }

    pub(super) fn task_ref(&self, id: u32) -> TaskRef {
        TaskRef {
            id,
            generation: self.actors[&id].generation,
        }
    }

    fn live(&self, task: TaskRef) -> Option<u32> {
        self.actors
            .get(&task.id)
            .is_some_and(|a| a.generation == task.generation)
            .then_some(task.id)
    }

    fn me(&self) -> u32 {
        self.running.expect("a task is running")
    }

    fn actor(&mut self, id: u32) -> &mut Actor {
        self.actors.get_mut(&id).expect("the task is live")
    }

    pub(super) fn spawn(&mut self, daemon: bool) -> Result<TaskRef, IdsExhausted> {
        let id = (0..self.ids)
            .find(|id| !self.actors.contains_key(id))
            .ok_or(IdsExhausted)?;
        let generation = self.next_generation;
        self.next_generation += 1;
        self.actors.insert(
            id,
            Actor {
                generation,
                daemon,
                hook: false,
                ran: false,
                interrupted: false,
                permit: false,
                pending: None,
            },
        );
        self.ready.push(id);
        Ok(TaskRef { id, generation })
    }

    fn spawn_hook(&mut self, daemon: bool) -> Result<TaskRef, IdsExhausted> {
        let task = self.spawn(daemon)?;
        self.actor(task.id).hook = true;
        Ok(task)
    }

    fn block(&mut self, on: On, wake: Option<Wake>, timeout: Timeout) -> Outcome {
        let id = self.me();
        let order = self.next_order;
        self.next_order += 1;
        let deadline = match timeout {
            Timeout::Never => None,
            Timeout::At(deadline) => Some(deadline),
        };
        self.actor(id).pending = Some(Pending {
            on,
            wake,
            deadline,
            order,
        });
        self.running = None;
        Outcome::Blocked
    }

    /// Ends the block of task `id`, which has no wake yet, with `cause`.
    fn wake(&mut self, id: u32, cause: Wake) {
        let pending = self.actor(id).pending.as_mut().expect("the task blocks");
        assert!(pending.wake.is_none(), "a block ends once");
        pending.deadline = None;
        pending.wake = Some(cause);
        let On::Wait { obj, saved } = pending.on else {
            self.ready.push(id);
            return;
        };
        pending.on = On::Enter { obj, saved };
        let object = &mut self.objects[obj];
        object.waiters.retain(|&w| w != id);
        if object.owner.is_none() {
            object.owner = Some(id);
            object.count = saved;
            self.ready.push(id);
        } else {
            object.entry.push(id);
        }
    }

    fn expire(&mut self, now: Nanos) {
        let mut due: Vec<(Nanos, u64, u32)> = self
            .actors
            .iter()
            .filter_map(|(&id, a)| {
                let p = a.pending?;
                let deadline = p.deadline.filter(|&d| d <= now)?;
                Some((deadline, p.order, id))
            })
            .collect();
        due.sort_unstable();
        for (_, _, id) in due {
            self.wake(id, Wake::TimedOut);
        }
    }

    fn status(&self) -> Option<i32> {
        let cause = self.began?;
        if self.actors.values().any(|a| a.hook) {
            return None;
        }
        Some(match cause {
            ShutdownCause::Natural => i32::from(self.main_failed),
            ShutdownCause::Exit(status) => status,
            ShutdownCause::Signal(signal) => 128 + signal,
        })
    }

    pub(super) fn schedule(&mut self, now: Nanos) -> Next {
        if let Some(status) = self.halted {
            return Next::Exit(status);
        }
        self.expire(now);
        if let Some(status) = self.status() {
            return Next::Exit(status);
        }
        if self.began.is_none() && self.actors.values().all(|a| a.daemon) {
            return Next::BeginShutdown;
        }
        let in_io = self.actors.values().any(|a| {
            a.pending
                .is_some_and(|p| p.wake.is_none() && matches!(p.on, On::Io(_)))
        });
        let slept = std::mem::take(&mut self.slept);
        if !in_io {
            self.round = 0;
        } else if slept {
            self.round = self.ready.len();
        } else if self.round == 0 && !self.ready.is_empty() {
            self.round = self.ready.len();
            return Next::Poll;
        }
        if !self.ready.is_empty() {
            self.round = self.round.saturating_sub(1);
            let id = self.ready.remove(0);
            self.running = Some(id);
            self.actor(id).ran = true;
            return Next::Run(self.task_ref(id));
        }
        let deadline = self
            .actors
            .values()
            .filter_map(|a| a.pending?.deadline)
            .min();
        self.slept = deadline.is_some() || in_io;
        match deadline {
            Some(deadline) => Next::Idle(Some(deadline)),
            None if in_io => Next::Idle(None),
            None => Next::Deadlock,
        }
    }

    pub(super) fn io_block(&mut self, wait: IoWait, timeout: Timeout, now: Nanos) -> Outcome {
        let id = self.me();
        if wait == IoWait::Virtual && self.actor(id).interrupted {
            Outcome::Done(Wake::Interrupted)
        } else if expired(timeout, now) {
            Outcome::Done(Wake::TimedOut)
        } else {
            self.block(On::Io(wait), None, timeout)
        }
    }

    pub(super) fn io_ready(&mut self, task: TaskRef) {
        let Some(id) = self.live(task) else {
            return;
        };
        if let Some(Pending {
            on: On::Io(_),
            wake: None,
            ..
        }) = self.actor(id).pending
        {
            self.wake(id, Wake::Io);
        }
    }

    /// The running task returns from the block it was woken from, if it was in one.
    pub(super) fn returns(&mut self) -> Option<Wake> {
        let id = self.me();
        let actor = self.actor(id);
        let pending = actor.pending.take()?;
        let wake = pending.wake.expect("a task that runs was woken");
        match pending.on {
            On::Park => actor.permit = false,
            // The library closes the socket of an interrupted wait and leaves the status.
            On::Io(_) => {}
            _ if wake == Wake::Interrupted => actor.interrupted = false,
            _ => {}
        }
        Some(wake)
    }

    pub(super) fn yield_now(&mut self, now: Nanos) -> bool {
        let id = self.me();
        self.expire(now);
        let in_io = self.actors.values().any(|a| {
            a.pending
                .is_some_and(|p| p.wake.is_none() && matches!(p.on, On::Io(_)))
        });
        if self.ready.is_empty() && !in_io {
            return false;
        }
        self.ready.push(id);
        self.running = None;
        true
    }

    /// Unless a hook runs, the ready hooks move ahead of the other ready tasks, each group in
    /// its order. Returns whether a hook now heads the ready tasks.
    pub(super) fn hooks_first(&mut self, now: Nanos) -> bool {
        let id = self.me();
        self.expire(now);
        if self.actors[&id].hook {
            return false;
        }
        let (hooks, others): (Vec<u32>, Vec<u32>) =
            self.ready.iter().partition(|&&id| self.actors[&id].hook);
        let hook_ready = !hooks.is_empty();
        self.ready = hooks.into_iter().chain(others).collect();
        hook_ready
    }

    pub(super) fn others_ready(&mut self, now: Nanos) -> bool {
        self.expire(now);
        !self.ready.is_empty()
    }

    /// The signal of a signal shutdown, when the running task is not a hook and a hook is ready.
    pub(super) fn signal_a_hook_awaits(&mut self, now: Nanos) -> Option<i32> {
        let Some(ShutdownCause::Signal(signal)) = self.began else {
            return None;
        };
        if self.actors[&self.me()].hook {
            return None;
        }
        self.expire(now);
        let ready = self.ready.iter().any(|id| self.actors[id].hook);
        ready.then_some(signal)
    }

    pub(super) fn park(&mut self, timeout: Timeout, now: Nanos) -> Outcome {
        let id = self.me();
        let actor = self.actor(id);
        if mem::take(&mut actor.permit) {
            Outcome::Done(Wake::Unparked)
        } else if actor.interrupted {
            Outcome::Done(Wake::Interrupted)
        } else if expired(timeout, now) {
            Outcome::Done(Wake::TimedOut)
        } else {
            self.block(On::Park, None, timeout)
        }
    }

    /// A permit given while `task` is in a park is spent when it returns, so it is not kept.
    pub(super) fn unpark(&mut self, task: TaskRef) {
        let Some(id) = self.live(task) else {
            return;
        };
        let actor = self.actor(id);
        match actor.pending {
            Some(Pending {
                on: On::Park,
                wake: None,
                ..
            }) => self.wake(id, Wake::Unparked),
            Some(Pending { on: On::Park, .. }) => {}
            _ => actor.permit = true,
        }
    }

    pub(super) fn sleep(&mut self, deadline: Nanos, now: Nanos) -> Outcome {
        let id = self.me();
        if mem::take(&mut self.actor(id).interrupted) {
            Outcome::Done(Wake::Interrupted)
        } else if deadline <= now {
            Outcome::Done(Wake::TimedOut)
        } else {
            self.block(On::Sleep, None, Timeout::At(deadline))
        }
    }

    pub(super) fn join(&mut self, target: TaskRef, timeout: Timeout, now: Nanos) -> Outcome {
        let id = self.me();
        if self.live(target).is_none() {
            Outcome::Done(Wake::Joined)
        } else if mem::take(&mut self.actor(id).interrupted) {
            Outcome::Done(Wake::Interrupted)
        } else if expired(timeout, now) {
            Outcome::Done(Wake::TimedOut)
        } else {
            self.block(On::Join(target), None, timeout)
        }
    }

    /// An interrupt ends a park, sleep, join or wait that has no wake yet, and replaces the
    /// wake of a sleep or join that has not returned.
    pub(super) fn interrupt(&mut self, task: TaskRef) {
        let Some(id) = self.live(task) else {
            return;
        };
        let actor = self.actor(id);
        actor.interrupted = true;
        let Some(pending) = actor.pending.as_mut() else {
            return;
        };
        match (pending.on, pending.wake) {
            (
                On::Park | On::Sleep | On::Join(_) | On::Wait { .. } | On::Io(IoWait::Virtual),
                None,
            ) => {
                self.wake(id, Wake::Interrupted);
            }
            (On::Sleep | On::Join(_), Some(_)) => pending.wake = Some(Wake::Interrupted),
            _ => {}
        }
    }

    pub(super) fn interrupt_unstarted(&mut self, task: TaskRef) {
        let id = self.live(task).expect("the task is live");
        self.actor(id).interrupted = true;
    }

    pub(super) fn take_interrupt(&mut self) -> bool {
        let id = self.me();
        mem::take(&mut self.actor(id).interrupted)
    }

    pub(super) fn terminate(&mut self, uncaught: bool) {
        let id = self.me();
        let me = self.task_ref(id);
        let mut joiners: Vec<(u64, u32)> = self
            .actors
            .iter()
            .filter_map(|(&joiner, a)| {
                let p = a.pending?;
                (p.on == On::Join(me) && p.wake.is_none()).then_some((p.order, joiner))
            })
            .collect();
        joiners.sort_unstable();
        for (_, joiner) in joiners {
            self.wake(joiner, Wake::Joined);
        }
        self.actors.remove(&id);
        self.ended.insert(id, me.generation);
        self.exited.remove(&id);
        self.running = None;
        if me == self.main {
            self.main_failed = uncaught;
        }
    }

    pub(super) fn enter(&mut self, obj: usize) -> Outcome {
        let id = self.me();
        let object = &mut self.objects[obj];
        match object.owner {
            None => {
                object.owner = Some(id);
                object.count = 1;
            }
            Some(owner) if owner == id => object.count += 1,
            Some(_) => {
                object.entry.push(id);
                let on = On::Enter { obj, saved: 1 };
                return self.block(on, Some(Wake::Granted), Timeout::Never);
            }
        }
        Outcome::Done(Wake::Granted)
    }

    fn owned(&self, obj: usize) -> Result<(), NotOwner> {
        if self.objects[obj].owner == Some(self.me()) {
            Ok(())
        } else {
            Err(NotOwner)
        }
    }

    fn release(&mut self, obj: usize) {
        let object = &mut self.objects[obj];
        object.owner = None;
        object.count = 0;
        if object.entry.is_empty() {
            return;
        }
        let next = object.entry.remove(0);
        let Some(Pending {
            on: On::Enter { saved, .. },
            ..
        }) = self.actors[&next].pending
        else {
            panic!("an entrant is blocked entering");
        };
        self.objects[obj].owner = Some(next);
        self.objects[obj].count = saved;
        self.ready.push(next);
    }

    pub(super) fn exit(&mut self, obj: usize) -> Result<(), NotOwner> {
        self.owned(obj)?;
        self.objects[obj].count -= 1;
        if self.objects[obj].count == 0 {
            self.release(obj);
        }
        Ok(())
    }

    pub(super) fn wait(&mut self, obj: usize, timeout: Timeout) -> Result<Outcome, NotOwner> {
        self.owned(obj)?;
        let id = self.me();
        if mem::take(&mut self.actor(id).interrupted) {
            return Ok(Outcome::Done(Wake::Interrupted));
        }
        let saved = self.objects[obj].count;
        self.objects[obj].waiters.push(id);
        let blocked = self.block(On::Wait { obj, saved }, None, timeout);
        self.release(obj);
        Ok(blocked)
    }

    pub(super) fn notify(&mut self, obj: usize, all: bool) -> Result<(), NotOwner> {
        self.owned(obj)?;
        while let Some(&waiter) = self.objects[obj].waiters.first() {
            self.wake(waiter, Wake::Notified);
            if !all {
                break;
            }
        }
        Ok(())
    }

    /// Takes the hash the model gave, which must be the one the object already has.
    pub(super) fn hash(&mut self, obj: usize, got: u32) {
        let hash = &mut self.objects[obj].hash;
        assert_ne!(got, 0, "a hash is never 0");
        if *hash == 0 {
            *hash = got;
        }
        assert_eq!(got, *hash, "object {obj} keeps its hash");
    }

    pub(super) fn init_begin(&mut self, key: usize) -> InitStart {
        let id = self.me();
        let Some((owner, waiters)) = self.inits.get_mut(&key) else {
            self.inits.insert(key, (id, Vec::new()));
            return InitStart::Owner;
        };
        if *owner == id {
            return InitStart::Recursive;
        }
        waiters.push(id);
        let _ = self.block(On::Init(key), None, Timeout::Never);
        InitStart::Blocked
    }

    pub(super) fn init_end(&mut self, key: usize) {
        let (_, waiters) = self.inits.remove(&key).expect("the class is initializing");
        for waiter in waiters {
            self.wake(waiter, Wake::InitEnded);
        }
    }

    pub(super) fn add_hook(&mut self, hook: u64) -> Result<(), ShutdownStarted> {
        if self.began.is_some() {
            return Err(ShutdownStarted);
        }
        self.hooks.push(hook);
        Ok(())
    }

    pub(super) fn remove_hook(&mut self, hook: u64) -> Result<bool, ShutdownStarted> {
        if self.began.is_some() {
            return Err(ShutdownStarted);
        }
        let before = self.hooks.len();
        self.hooks.retain(|&h| h != hook);
        Ok(self.hooks.len() < before)
    }

    pub(super) fn begin_shutdown(&mut self, cause: ShutdownCause) -> Option<Vec<HookStart>> {
        if self.began.is_some() {
            return None;
        }
        self.began = Some(cause);
        let hooks = mem::take(&mut self.hooks);
        Some(
            hooks
                .into_iter()
                .map(|hook| (HookId(hook), self.spawn_hook(false)))
                .collect(),
        )
    }

    pub(super) fn start_hook_thread(&mut self, daemon: bool) -> Result<TaskRef, IdsExhausted> {
        self.spawn_hook(daemon)
    }

    fn stop(&mut self, stop: Stop) {
        let _ = self.block(On::Stopped(stop), None, Timeout::Never);
    }

    pub(super) fn exit_process(&mut self, status: i32) -> Option<Vec<HookStart>> {
        self.exited.insert(self.me());
        let started = self.begin_shutdown(ShutdownCause::Exit(status));
        self.stop(Stop::Exit);
        started
    }

    /// A signal that loses to a shutdown under way changes nothing.
    pub(super) fn signal(&mut self, signal: i32) -> Option<Vec<HookStart>> {
        let started = self.begin_shutdown(ShutdownCause::Signal(signal))?;
        self.stop(Stop::Signal);
        Some(started)
    }

    pub(super) fn halt(&mut self, status: i32) {
        self.halted = Some(status);
        self.stop(Stop::Halt);
    }

    /// Drops what only counts up, as [`super::key`] does for the model.
    pub(super) fn canonicalize(&mut self, now: Nanos, canon: impl Fn(TaskRef) -> TaskRef) {
        let mut orders: Vec<u64> = self
            .actors
            .values()
            .filter_map(|a| a.pending.map(|p| p.order))
            .collect();
        orders.sort_unstable();
        for actor in self.actors.values_mut() {
            actor.generation = 0;
            if let Some(pending) = &mut actor.pending {
                pending.order = orders.partition_point(|&o| o < pending.order) as u64;
                pending.deadline = pending.deadline.map(|d| d.saturating_sub(now));
                if let On::Join(target) = &mut pending.on {
                    *target = canon(*target);
                }
            }
        }
        for generation in self.ended.values_mut() {
            *generation = 1;
        }
        for object in &mut self.objects {
            object.hash = u32::from(object.hash != 0);
        }
        self.main = canon(self.main);
        self.next_generation = 0;
        self.next_order = 0;
    }

    /// Compares everything the model holds with this account.
    pub(super) fn assert_matches(&self, h: &Harness) {
        let s = &h.s;
        assert_eq!(s.running.map(|t| t.id), self.running, "the running task");
        assert_eq!(
            s.ready.members(ListId::Ready, &s.tasks),
            self.ready,
            "the ready queue"
        );
        let ids: Vec<u32> = s.tasks.iter().map(|(id, _)| id).collect();
        assert_eq!(
            ids,
            self.actors.keys().copied().collect::<Vec<_>>(),
            "the live tasks"
        );
        for (&id, actor) in &self.actors {
            self.assert_task(h, id, actor);
        }
        for (obj, expected) in self.objects.iter().enumerate() {
            assert_object(h, obj, expected);
        }
        let inits: BTreeMap<usize, (u32, Vec<u32>)> = s
            .inits
            .iter()
            .map(|(&key, entry)| {
                let waiters = entry.waiters.members(ListId::ClassInit(key), &s.tasks);
                (key.0, (entry.owner.id, waiters))
            })
            .collect();
        assert_eq!(inits, self.inits, "the initializations");
        let hooks: Vec<u64> = s.shutdown.hooks.iter().map(|hook| hook.0).collect();
        assert_eq!(hooks, self.hooks, "the registered hooks");
        assert_eq!(s.shutdown.began, self.began, "the shutdown's cause");
        assert_eq!(s.shutdown.halted, self.halted, "the halt status");
        assert_eq!(
            s.shutdown.main_failed, self.main_failed,
            "whether main failed"
        );
    }

    fn assert_task(&self, h: &Harness, id: u32, actor: &Actor) {
        let task = &h.s.tasks[id];
        assert_eq!(
            (task.generation, task.daemon, task.hook),
            (actor.generation, actor.daemon, actor.hook),
            "task {id}"
        );
        assert_eq!(
            task.interrupted, actor.interrupted,
            "task {id}'s interrupt status"
        );
        // The model may hold a permit that the return from a park is about to spend.
        if actor.pending.is_none_or(|p| p.on != On::Park) {
            assert_eq!(task.permit, actor.permit, "task {id}'s permit");
        }
        let woken = self.ready.contains(&id) || self.running == Some(id);
        let Some(pending) = actor.pending else {
            assert!(woken, "task {id} with nothing pending runs or is ready");
            assert_eq!(task.wake, None, "task {id} has no wake to read");
            return;
        };
        if woken {
            assert_eq!(task.wake, pending.wake, "why task {id} woke");
            assert!(!matches!(task.state, State::Blocked(_)), "task {id} woke");
            return;
        }
        let State::Blocked(block) = task.state else {
            panic!("task {id} is blocked, not {:?}", task.state);
        };
        let matches = match (pending.on, block) {
            (On::Park, Block::Park) | (On::Sleep, Block::Sleep) => true,
            (On::Join(a), Block::Join(b)) => a == b,
            (On::Wait { saved, .. }, Block::Wait { saved: held, .. }) => saved == held,
            (
                On::Enter { saved, .. },
                Block::Enter {
                    saved: held, cause, ..
                },
            ) => saved == held && pending.wake == Some(cause),
            (On::Init(a), Block::ClassInit(b)) => InitKey(a) == b,
            (On::Io(a), Block::Io(b)) => a == b,
            (On::Stopped(a), Block::Stopped(b)) => a == b,
            _ => false,
        };
        assert!(matches, "task {id}'s block {block:?}");
    }
}

fn assert_object(h: &Harness, obj: usize, expected: &Object) {
    let s = &h.s;
    let none = Vec::new;
    let (owner, count, hash, entry, waiters) = match LockWord::decode(h.word(obj)) {
        LockWord::Unlocked => (None, 0, 0, none(), none()),
        LockWord::Hashed(hash) => (None, 0, hash, none(), none()),
        LockWord::Thin { owner, count } => (Some(owner), count, 0, none(), none()),
        LockWord::Inflated(index) => {
            let rec = &s.monitors[index];
            (
                rec.owner.map(|t| t.id),
                rec.count,
                rec.hash,
                rec.entry.members(ListId::Entry(index), &s.tasks),
                rec.waiters.members(ListId::WaitSet(index), &s.tasks),
            )
        }
    };
    assert_eq!(
        (owner, count, hash),
        (expected.owner, expected.count, expected.hash),
        "object {obj}'s owner, count and hash"
    );
    assert_eq!(entry, expected.entry, "object {obj}'s entry queue");
    assert_eq!(waiters, expected.waiters, "object {obj}'s wait set");
}

fn expired(timeout: Timeout, now: Nanos) -> bool {
    match timeout {
        Timeout::Never => false,
        Timeout::At(deadline) => deadline <= now,
    }
}
