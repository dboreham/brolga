//! Class initialization while another task initializes the same class.
//!
//! An entry exists only while an initializer runs. It names the task running it and the tasks
//! waiting for it. Every way an initialization ends goes through [`Scheduler::init_end`], which
//! wakes every waiter, so none is left behind by an early return.

use super::{Block, Clock, ListId, Scheduler, TaskRef, Timeout, list::List};

/// A class, as the scheduler names it: the address of its initialization record. `Debug` prints no
/// address, since the record lies in the program's data and would give its load base.
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
#[cfg_attr(test, derive(Hash))]
pub(crate) struct InitKey(pub(crate) usize);

impl std::fmt::Debug for InitKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("InitKey")
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[must_use]
pub(crate) enum InitStart {
    /// The running task now initializes the class.
    Owner,
    /// The running task is already initializing it.
    Recursive,
    /// Another task is initializing it. The running task is blocked; when it reads
    /// `InitEnded`, it tests the class's state again.
    Blocked,
}

#[cfg_attr(test, derive(Clone, Hash))]
pub(super) struct Entry {
    pub(super) owner: TaskRef,
    pub(super) waiters: List,
}

impl<C: Clock> Scheduler<C> {
    /// Called for a class that is neither initialized nor erroneous. A waiter cannot be
    /// interrupted, and keeps its interrupt status.
    pub(crate) fn init_begin(&mut self, key: InitKey) -> InitStart {
        let me = self.me();
        let Some(entry) = self.inits.get_mut(&key) else {
            let owner = self.task_ref(me);
            self.inits.insert(
                key,
                Entry {
                    owner,
                    waiters: List::default(),
                },
            );
            self.tasks[me].owned_inits += 1;
            return InitStart::Owner;
        };
        if entry.owner.id == me {
            return InitStart::Recursive;
        }
        entry
            .waiters
            .push_back(ListId::ClassInit(key), &mut self.tasks, me);
        let _ = self.block(me, Block::ClassInit(key), Timeout::Never);
        InitStart::Blocked
    }

    /// The running task has published the class's final state, initialized or erroneous.
    /// Wakes every waiter in the order they arrived and forgets the entry.
    pub(crate) fn init_end(&mut self, key: InitKey) {
        let me = self.me();
        let mut entry = self
            .inits
            .remove(&key)
            .expect("an initialization that ends has begun");
        assert_eq!(
            entry.owner.id, me,
            "the initializing task ends its initialization"
        );
        self.tasks[me].owned_inits -= 1;
        while let Some(waiter) = entry
            .waiters
            .pop_front(ListId::ClassInit(key), &mut self.tasks)
        {
            self.make_ready(waiter, super::Wake::InitEnded);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{InitKey, InitStart};
    use crate::sched::{Next, Outcome, Waiting, Wake, harness::Harness};

    #[test]
    fn the_first_task_owns_an_initialization_and_its_recursion_returns() {
        let mut h = Harness::new();
        assert_eq!(h.init_begin(1), InitStart::Owner);
        assert_eq!(h.init_begin(1), InitStart::Recursive);
        assert_eq!(h.init_begin(2), InitStart::Owner, "a predecessor nests");
        h.init_end(2);
        h.init_end(1);
        assert_eq!(
            h.init_begin(1),
            InitStart::Owner,
            "an ended entry is forgotten"
        );
        h.init_end(1);
    }

    #[test]
    fn waiters_block_until_the_owner_ends_and_then_wake_in_order() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        let b = h.spawn();
        assert_eq!(h.init_begin(7), InitStart::Owner);
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.init_begin(7), InitStart::Blocked);
        h.run(b);
        assert_eq!(h.init_begin(7), InitStart::Blocked);
        h.run(main);
        assert!(
            !h.yield_now(),
            "the waiters stay blocked while main initializes"
        );
        h.init_end(7);
        assert!(h.yield_now());
        h.resume(a, Wake::InitEnded);
        h.terminate();
        h.resume(b, Wake::InitEnded);
    }

    #[test]
    fn an_interrupted_waiter_keeps_waiting_and_keeps_its_status() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        assert_eq!(h.init_begin(7), InitStart::Owner);
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.init_begin(7), InitStart::Blocked);
        h.run(main);
        h.interrupt(a);
        h.unpark(a);
        assert_eq!(h.s.waits(), [(a, Waiting::ClassInit(InitKey(7)))]);
        h.init_end(7);
        assert!(h.yield_now());
        h.resume(a, Wake::InitEnded);
        assert!(h.s.is_interrupted(a));
    }

    #[test]
    fn an_owner_that_sleeps_keeps_its_waiters_blocked() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        assert_eq!(h.init_begin(7), InitStart::Owner);
        assert_eq!(h.sleep(10), Outcome::Blocked);
        h.run(a);
        assert_eq!(h.init_begin(7), InitStart::Blocked);
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        h.init_end(7);
        assert!(h.yield_now());
        h.resume(a, Wake::InitEnded);
    }

    #[test]
    fn a_cross_task_initialization_cycle_is_a_deadlock() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        assert_eq!(h.init_begin(1), InitStart::Owner);
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.init_begin(2), InitStart::Owner);
        assert!(h.yield_now());
        h.run(main);
        assert_eq!(h.init_begin(2), InitStart::Blocked);
        h.run(a);
        assert_eq!(h.init_begin(1), InitStart::Blocked);
        assert_eq!(h.next(), Next::Deadlock);
        assert_eq!(
            h.s.waits(),
            [
                (main, Waiting::ClassInit(InitKey(2))),
                (a, Waiting::ClassInit(InitKey(1)))
            ]
        );
    }
}
