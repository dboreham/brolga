//! Tasks that wait in `ReferenceQueue.remove`.
//!
//! A waiter looks at its queue again whenever it wakes, so a wake is a hint. Its caller wakes the
//! waiters of a queue that something is added to, and all of them while cleared references wait
//! to be added: a state it tests at each decision, so a collection at any moment is seen.
//!
//! When no task can run, a collection may fill a queue, so one waiter is woken to make it. With
//! no timer or I/O to wake a task, only that can end the wait. Otherwise it is made only once
//! enough has been allocated for it to pay.

use super::{Block, Clock, List, ListId, ObjRef, Outcome, Scheduler, State, Timeout, Wake, mem};

/// What the scheduler keeps for reference queues.
#[derive(Clone, Copy, Default)]
#[cfg_attr(test, derive(Hash))]
pub(super) struct Queues {
    pub(super) waiters: List,
    /// A collection could fill a queue: some reference is registered.
    pub(super) registered: bool,
    /// Something was allocated since a waiter last collected.
    pub(super) allocated: bool,
    /// Enough was allocated since the last collection for one to pay while others will wake.
    pub(super) pays: bool,
    /// A waiter has collected with no task able to run, and nothing has happened since.
    pub(super) collected_at_rest: bool,
}

impl<C: Clock> Scheduler<C> {
    /// Blocks the running task until [`Scheduler::queue_filled`] names `queue`, every waiter is
    /// woken, `timeout` passes or it is interrupted. An interrupted task does not block, and its
    /// status is cleared, as in `Object.wait`.
    pub(crate) fn queue_wait(&mut self, queue: ObjRef, timeout: Timeout) -> Outcome {
        let id = self.me();
        if mem::take(&mut self.tasks[id].interrupted) {
            return Outcome::Done(Wake::Interrupted);
        }
        if self.expired(timeout) {
            return Outcome::Done(Wake::TimedOut);
        }
        self.queues
            .waiters
            .push_back(ListId::QueueWaiters, &mut self.tasks, id);
        self.block(id, Block::Queue(queue), timeout)
    }

    pub(crate) fn has_queue_waiters(&self) -> bool {
        !self.queues.waiters.is_empty()
    }

    /// Something was added to `queue`: wakes its waiters, in the order they began to wait.
    pub(crate) fn queue_filled(&mut self, queue: ObjRef) {
        self.queues.collected_at_rest = false;
        for _ in 0..self.queues.waiters.len() {
            let id = self
                .queues
                .waiters
                .head()
                .expect("the list is as long as its count");
            if self.tasks[id].state == State::Blocked(Block::Queue(queue)) {
                self.commit(id, Wake::Notified);
            } else {
                // To the tail, so that one pass sees each waiter once and keeps their order.
                self.queues
                    .waiters
                    .unlink(ListId::QueueWaiters, &mut self.tasks, id);
                self.queues
                    .waiters
                    .push_back(ListId::QueueWaiters, &mut self.tasks, id);
            }
        }
    }

    /// Wakes every waiter, so that they add the cleared references to their queues.
    pub(crate) fn wake_queue_waiters(&mut self) {
        while let Some(id) = self.queues.waiters.head() {
            self.commit(id, Wake::Notified);
        }
    }

    /// Tells what a collection could do now, for the next [`Scheduler::schedule`].
    pub(crate) fn set_collectable(&mut self, registered: bool, allocated: bool, pays: bool) {
        self.queues.registered = registered;
        self.queues.allocated = allocated;
        self.queues.pays = pays;
    }

    /// With no task ready and one waiting on a queue, wakes it to collect. While a timer or I/O
    /// will wake a task, that is when a collection pays. With neither, it is when anything was
    /// allocated since the last time, or, once, before the wait is reported as a deadlock.
    pub(super) fn wake_to_collect(&mut self) {
        if !self.ready.is_empty() || !self.queues.registered {
            return;
        }
        let Some(id) = self.queues.waiters.head() else {
            return;
        };
        let deadlocked = self.timers.live() == 0 && self.io_blocked == 0;
        let collects = if deadlocked {
            self.queues.allocated || !self.queues.collected_at_rest
        } else {
            self.queues.pays
        };
        if collects {
            self.queues.allocated = false;
            self.queues.pays = false;
            self.queues.collected_at_rest |= deadlocked;
            self.commit(id, Wake::Collect);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::super::{Next, Waiting, harness::Harness};
    use super::*;

    fn wait(h: &mut Harness, queue: usize, timeout: Timeout) -> Outcome {
        h.op(|s, _| s.queue_wait(ObjRef(queue), timeout))
    }

    #[test]
    fn an_add_wakes_only_the_waiters_of_its_queue_in_their_order() {
        let mut h = Harness::new();
        let main = h.me();
        let (a, b, c) = (h.spawn(), h.spawn(), h.spawn());
        assert!(h.yield_now());
        for (task, queue) in [(a, 1), (b, 2), (c, 1)] {
            h.run(task);
            assert_eq!(wait(&mut h, queue, Timeout::Never), Outcome::Blocked);
        }
        h.run(main);
        h.op(|s, _| s.queue_filled(ObjRef(1)));
        assert!(h.yield_now());
        h.resume(a, Wake::Notified);
        assert!(h.yield_now());
        h.resume(c, Wake::Notified);
    }

    #[test]
    fn a_waiter_collects_once_at_rest_and_again_after_an_allocation() {
        let mut h = Harness::new();
        let main = h.me();
        assert_eq!(wait(&mut h, 1, Timeout::Never), Outcome::Blocked);
        h.op(|s, _| s.set_collectable(true, false, false));
        h.resume(main, Wake::Collect);
        assert_eq!(wait(&mut h, 1, Timeout::Never), Outcome::Blocked);
        assert_eq!(h.next(), Next::Deadlock);
        assert_eq!(h.s.waits(), [(main, Waiting::Queue)]);
        h.op(|s, _| s.set_collectable(true, true, false));
        h.resume(main, Wake::Collect);
    }

    #[test]
    fn a_waiter_with_a_sleeper_beside_it_collects_only_when_it_pays() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        assert_eq!(wait(&mut h, 1, Timeout::Never), Outcome::Blocked);
        h.run(a);
        assert_eq!(h.sleep(10), Outcome::Blocked);
        h.op(|s, _| s.set_collectable(true, false, false));
        assert_eq!(h.next(), Next::Idle(Some(10)));
        // An allocation too small to pay collects nothing while the sleeper will wake.
        h.op(|s, _| s.set_collectable(true, true, false));
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.op(|s, _| s.set_collectable(true, true, true));
        h.resume(main, Wake::Collect);
    }

    #[test]
    fn a_wait_with_a_time_limit_counts_as_a_timer() {
        let mut h = Harness::new();
        assert_eq!(wait(&mut h, 1, Timeout::At(10)), Outcome::Blocked);
        h.op(|s, _| s.set_collectable(true, true, false));
        assert_eq!(h.next(), Next::Idle(Some(10)));
    }

    #[test]
    fn nothing_registered_means_no_collection() {
        let mut h = Harness::new();
        assert_eq!(wait(&mut h, 1, Timeout::Never), Outcome::Blocked);
        h.op(|s, _| s.set_collectable(false, true, true));
        assert_eq!(h.next(), Next::Deadlock);
    }

    #[test]
    fn a_queue_wait_ends_by_its_time_or_an_interrupt() {
        let mut h = Harness::new();
        let main = h.me();
        assert_eq!(wait(&mut h, 1, Timeout::At(10)), Outcome::Blocked);
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(
            wait(&mut h, 1, Timeout::At(10)),
            Outcome::Done(Wake::TimedOut)
        );
        let a = h.spawn();
        assert_eq!(wait(&mut h, 1, Timeout::Never), Outcome::Blocked);
        h.run(a);
        h.interrupt(main);
        assert!(h.yield_now());
        h.resume(main, Wake::Interrupted);
        assert!(!h.s.is_interrupted(main));
        h.interrupt(main);
        assert_eq!(
            wait(&mut h, 1, Timeout::Never),
            Outcome::Done(Wake::Interrupted)
        );
        assert!(!h.s.is_interrupted(main));
    }
}
