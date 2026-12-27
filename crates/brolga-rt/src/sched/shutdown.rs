//! The shutdown transition.
//!
//! The natural end, `System.exit` and a signal race for one transition, and the first wins. The
//! winner freezes hook registration, takes the hooks in registration order and starts each as a
//! task. The process ends when every hook task has ended, while every other task keeps
//! running. A task that calls `exit` blocks for good, keeping what it holds; a later `exit`
//! blocks only its caller. A later signal changes nothing, as on the JVM,
//! whose signal handler thread is the one that would block. `halt` ends the process at the next
//! decision.

use super::{Block, Clock, IdsExhausted, Scheduler, Stop, TaskRef, Timeout, list::ListId};

/// A registered shutdown hook, as the scheduler names it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(test, derive(Hash))]
pub(crate) struct HookId(pub(crate) u64);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(test, derive(Hash))]
pub(crate) enum ShutdownCause {
    /// The last non-daemon task ended.
    Natural,
    Exit(i32),
    Signal(i32),
}

/// Hooks can no longer be added or removed: `IllegalStateException`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct ShutdownStarted;

/// A hook and the task that runs it.
pub(crate) type HookStart = (HookId, Result<TaskRef, IdsExhausted>);

#[derive(Default)]
#[cfg_attr(test, derive(Clone, Hash))]
pub(super) struct State {
    pub(super) hooks: Vec<HookId>,
    pub(super) began: Option<ShutdownCause>,
    pub(super) hooks_running: usize,
    pub(super) halted: Option<i32>,
    pub(super) main_failed: bool,
}

impl State {
    /// The exit status, once the shutdown has begun and every hook task has ended.
    pub(super) fn finished(&self) -> Option<i32> {
        let cause = self.began?;
        if self.hooks_running > 0 {
            return None;
        }
        Some(match cause {
            ShutdownCause::Natural => i32::from(self.main_failed),
            ShutdownCause::Exit(status) => status,
            ShutdownCause::Signal(signal) => 128 + signal,
        })
    }
}

impl<C: Clock> Scheduler<C> {
    /// Whether all application hooks ended in a non-halt shutdown.
    pub(crate) fn shutdown_completed(&self) -> bool {
        self.shutdown.halted.is_none() && self.shutdown.finished().is_some()
    }

    /// Whether the next decision ends the process.
    pub(crate) fn ends_now(&self) -> bool {
        self.shutdown.halted.is_some() || self.shutdown.finished().is_some()
    }

    /// Registers `hook`, which is not registered. `Runtime.addShutdownHook` refuses a hook
    /// that is, before it gets here.
    pub(crate) fn add_hook(&mut self, hook: HookId) -> Result<(), ShutdownStarted> {
        if self.shutdown.began.is_some() {
            return Err(ShutdownStarted);
        }
        assert!(
            !self.shutdown.hooks.contains(&hook),
            "the library registers a hook once"
        );
        self.shutdown.hooks.push(hook);
        Ok(())
    }

    /// Returns whether `hook` was registered.
    #[cfg_attr(
        not(test),
        expect(
            dead_code,
            reason = "hooks are registered with the scheduler only as the shutdown begins"
        )
    )]
    pub(crate) fn remove_hook(&mut self, hook: HookId) -> Result<bool, ShutdownStarted> {
        if self.shutdown.began.is_some() {
            return Err(ShutdownStarted);
        }
        let before = self.shutdown.hooks.len();
        self.shutdown.hooks.retain(|&h| h != hook);
        Ok(self.shutdown.hooks.len() < before)
    }

    /// Begins the shutdown, unless it has begun. The winner gets the hooks, each started as a
    /// task at the tail of the ready queue; a hook whose task could not start is reported with
    /// the error.
    ///
    /// The tasks are ready when this returns, and nothing withdraws one. So the caller gives
    /// each a stack before the next decision, or ends the process.
    pub(crate) fn begin_shutdown(&mut self, cause: ShutdownCause) -> Option<Vec<HookStart>> {
        if let ShutdownCause::Signal(signal) = cause {
            assert!(
                (1..=64).contains(&signal),
                "a signal number is between 1 and 64"
            );
        }
        if self.shutdown.began.is_some() {
            return None;
        }
        self.shutdown.began = Some(cause);
        let hooks = std::mem::take(&mut self.shutdown.hooks);
        let started = hooks
            .into_iter()
            .map(|hook| (hook, self.spawn_hook(false)))
            .collect();
        Some(started)
    }

    /// The running hook task starts one hook's `Thread` as a hook task of its own, at the tail
    /// of the ready queue, as the JVM runs each hook on a thread of its own. The process ends
    /// when it has ended too.
    pub(crate) fn start_hook_thread(&mut self, daemon: bool) -> Result<TaskRef, IdsExhausted> {
        assert!(
            self.tasks[self.me()].hook,
            "only a hook task starts a hook's thread"
        );
        self.spawn_hook(daemon)
    }

    /// Whether `task`, which is alive, runs a hook.
    #[cfg(test)]
    pub(crate) fn is_hook(&self, task: TaskRef) -> bool {
        self.tasks[task.id()].hook
    }

    fn spawn_hook(&mut self, daemon: bool) -> Result<TaskRef, IdsExhausted> {
        let task = self.spawn(daemon)?;
        self.tasks[task.id()].hook = true;
        self.shutdown.hooks_running += 1;
        Ok(task)
    }

    /// `System.exit` from the running task, which blocks for good.
    pub(crate) fn exit(&mut self, status: i32) -> Option<Vec<HookStart>> {
        let started = self.begin_shutdown(ShutdownCause::Exit(status));
        self.stop(Stop::Exit);
        started
    }

    /// A signal that came when no hook was left to run it. When it begins the shutdown, the task
    /// blocks for good and the process ends. When the shutdown has begun, it returns `None` and
    /// the task keeps running.
    pub(crate) fn signal(&mut self, signal: i32) -> Option<Vec<HookStart>> {
        let started = self.begin_shutdown(ShutdownCause::Signal(signal))?;
        self.stop(Stop::Signal);
        Some(started)
    }

    /// `Runtime.halt` from the running task: the next decision ends the process.
    pub(crate) fn halt(&mut self, status: i32) {
        self.shutdown.halted = Some(status);
        self.stop(Stop::Halt);
    }

    fn stop(&mut self, stop: Stop) {
        let me = self.me();
        let _ = self.block(me, Block::Stopped(stop), Timeout::Never);
    }

    /// Fires every timer that has passed, then, when the running task is not a hook, moves the
    /// ready hook tasks ahead of the other ready tasks, each group in its order. Called as the
    /// running task gives way during the shutdown. A hook that gives way goes behind every ready
    /// task, so one that never blocks still lets the program's threads run.
    ///
    /// Returns whether a ready hook now heads the queue, which it never does while a hook runs.
    pub(crate) fn hooks_first(&mut self) -> bool {
        self.fire_expired();
        if self.tasks[self.me()].hook {
            return false;
        }
        let mut hooks = Vec::new();
        let mut others = Vec::new();
        while let Some(id) = self.ready.pop_front(ListId::Ready, &mut self.tasks) {
            if self.tasks[id].hook {
                hooks.push(id);
            } else {
                others.push(id);
            }
        }
        let hook_ready = !hooks.is_empty();
        for id in hooks.into_iter().chain(others) {
            self.ready.push_back(ListId::Ready, &mut self.tasks, id);
        }
        hook_ready
    }

    /// Whether another task is ready, once every timer that has passed has fired.
    pub(crate) fn others_ready(&mut self) -> bool {
        self.fire_expired();
        !self.ready.is_empty()
    }

    /// The signal of a signal shutdown under way, when the running task is not a hook and a hook
    /// is ready. It fires every timer that has passed first, and leaves the queue's order.
    pub(crate) fn signal_a_hook_awaits(&mut self) -> Option<i32> {
        let Some(ShutdownCause::Signal(signal)) = self.shutdown.began else {
            return None;
        };
        if self.tasks[self.me()].hook {
            return None;
        }
        self.fire_expired();
        self.tasks
            .iter()
            .any(|(_, task)| {
                task.hook && matches!(task.state, super::State::Ready | super::State::Granted(_))
            })
            .then_some(signal)
    }
}

#[cfg(test)]
mod tests {
    use super::{HookId, ShutdownCause, ShutdownStarted};
    use crate::sched::{
        Next, Outcome, Stop, Timeout, Waiting, Wake,
        harness::{Harness, hook_tasks},
    };

    #[test]
    fn the_natural_end_waits_for_non_daemons_then_runs_hooks_beside_daemons() {
        let mut h = Harness::new();
        let d = h.spawn_daemon();
        let w = h.spawn();
        h.add_hook(1);
        h.add_hook(2);
        h.terminate();
        h.run(d);
        assert!(h.yield_now());
        h.run(w);
        h.terminate();
        assert_eq!(h.next(), Next::BeginShutdown);
        let hooks = hook_tasks(h.begin_shutdown(ShutdownCause::Natural));
        assert_eq!(
            h.begin_shutdown(ShutdownCause::Natural),
            None,
            "one transition"
        );
        h.run(d);
        assert!(h.yield_now(), "the daemon keeps running while hooks run");
        h.run(hooks[0]);
        h.terminate();
        h.run(hooks[1]);
        h.terminate();
        assert_eq!(
            h.next(),
            Next::Exit(0),
            "the daemon does not keep the process alive"
        );
    }

    #[test]
    fn at_a_slice_end_ready_hooks_go_first_and_a_hook_that_gives_way_goes_last() {
        let mut h = Harness::new();
        let main = h.me();
        let w = h.spawn();
        h.add_hook(1);
        h.add_hook(2);
        assert!(!h.op(|s, _| s.hooks_first()), "no hook is ready");
        let hooks = hook_tasks(h.begin_shutdown(ShutdownCause::Signal(15)));
        assert!(h.op(|s, _| s.others_ready()));
        assert!(h.op(|s, _| s.hooks_first()));
        assert!(h.yield_now());
        assert_eq!(h.next(), Next::Run(hooks[0]));
        assert!(!h.op(|s, _| s.hooks_first()), "a hook runs");
        assert!(h.yield_now(), "a hook keeps its place behind the others");
        for task in [hooks[1], w, main, hooks[0]] {
            assert_eq!(h.next(), Next::Run(task));
            assert!(h.yield_now());
        }
    }

    #[test]
    fn only_a_signal_shutdown_has_a_hook_that_awaits_its_turn() {
        for cause in [
            ShutdownCause::Signal(15),
            ShutdownCause::Exit(3),
            ShutdownCause::Natural,
        ] {
            let mut h = Harness::new();
            h.add_hook(1);
            h.begin_shutdown(cause);
            let awaits = h.op(|s, _| s.signal_a_hook_awaits());
            assert_eq!(
                awaits,
                matches!(cause, ShutdownCause::Signal(_)).then_some(15),
                "{cause:?}"
            );
        }
    }

    #[test]
    fn a_hook_awaits_its_turn_only_from_a_task_that_is_no_hook() {
        let mut h = Harness::new();
        let main = h.me();
        h.add_hook(1);
        h.add_hook(2);
        let hooks = hook_tasks(h.begin_shutdown(ShutdownCause::Signal(15)));
        assert!(h.yield_now());
        h.run(hooks[0]);
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), None, "a hook runs");
        // The other hook ends. The first, which yielded, is still ready.
        assert!(h.yield_now());
        h.run(hooks[1]);
        h.terminate();
        h.run(main);
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), Some(15));
    }

    #[test]
    fn a_hook_that_waits_awaits_no_turn_until_it_can_run() {
        let mut h = Harness::new();
        let main = h.me();
        let w = h.spawn();
        let o = h.object();
        h.add_hook(1);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        let hook = hook_tasks(h.begin_shutdown(ShutdownCause::Signal(15)))[0];
        assert!(h.yield_now());
        h.run(w);
        assert!(h.yield_now());
        h.run(hook);
        assert_eq!(h.sleep(5), Outcome::Blocked);
        h.run(main);
        assert!(h.op(|s, _| s.others_ready()), "an ordinary task is ready");
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), None);
        h.set_time(5);
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), Some(15));

        assert!(h.yield_now());
        h.run(w);
        assert!(h.yield_now());
        h.resume(hook, Wake::TimedOut);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(main);
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), None);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.op(|s, _| s.signal_a_hook_awaits()), Some(15), "granted");
    }

    #[test]
    fn others_ready_fires_the_timers_that_have_passed() {
        let mut h = Harness::new();
        let main = h.me();
        let w = h.spawn();
        assert!(h.yield_now());
        h.run(w);
        assert_eq!(h.sleep(5), Outcome::Blocked);
        assert_eq!(h.next(), Next::Run(main));
        assert!(!h.op(|s, _| s.others_ready()));
        h.set_time(5);
        assert!(h.op(|s, _| s.others_ready()));
    }

    #[test]
    fn an_uncaught_exception_in_main_gives_status_1_and_no_hooks_end_at_once() {
        let mut h = Harness::new();
        h.op(|s, _| s.terminate(true));
        assert_eq!(h.next(), Next::BeginShutdown);
        assert_eq!(
            h.begin_shutdown(ShutdownCause::Natural).map(|v| v.len()),
            Some(0)
        );
        assert_eq!(h.next(), Next::Exit(1));
    }

    #[test]
    fn hooks_registered_in_order_start_in_order_and_registration_then_closes() {
        let mut h = Harness::new();
        h.add_hook(1);
        h.add_hook(2);
        h.add_hook(3);
        assert_eq!(h.op(|s, _| s.remove_hook(HookId(2))), Ok(true));
        assert_eq!(h.op(|s, _| s.remove_hook(HookId(2))), Ok(false));
        let started = h.exit_process(4).expect("the first exit wins");
        let ids: Vec<_> = started.iter().map(|(hook, _)| *hook).collect();
        assert_eq!(ids, [HookId(1), HookId(3)]);
        h.run(started[0].1.unwrap());
        assert_eq!(h.op(|s, _| s.add_hook(HookId(5))), Err(ShutdownStarted));
        assert_eq!(h.op(|s, _| s.remove_hook(HookId(1))), Err(ShutdownStarted));
    }

    #[test]
    fn exit_from_a_task_wins_once_and_a_later_exit_blocks_only_its_caller() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        h.add_hook(1);
        assert!(h.yield_now());
        h.run(a);
        let hooks = hook_tasks(h.exit_process(3));
        h.run(main);
        assert_eq!(h.exit_process(5), None);
        h.run(hooks[0]);
        assert_eq!(
            h.s.waits(),
            [
                (main, Waiting::Stopped(Stop::Exit)),
                (a, Waiting::Stopped(Stop::Exit))
            ]
        );
        h.interrupt(a);
        h.unpark(a);
        assert_eq!(h.sleep(10), Outcome::Blocked);
        assert_eq!(
            h.next(),
            Next::Idle(Some(10)),
            "the stopped tasks stay stopped"
        );
        h.set_time(10);
        h.resume(hooks[0], Wake::TimedOut);
        h.terminate();
        assert_eq!(h.next(), Next::Exit(3));
    }

    #[test]
    fn a_task_that_exits_keeps_its_monitor_and_a_hook_that_needs_it_deadlocks() {
        let mut h = Harness::new();
        let o = h.object();
        h.add_hook(1);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        let hooks = hook_tasks(h.exit_process(0));
        h.run(hooks[0]);
        assert_eq!(h.enter(o), Outcome::Blocked);
        assert_eq!(h.next(), Next::Deadlock);
    }

    #[test]
    fn a_hook_that_calls_exit_blocks_and_reaches_the_deadlock_report() {
        let mut h = Harness::new();
        h.add_hook(1);
        h.terminate();
        assert_eq!(h.next(), Next::BeginShutdown);
        let hooks = hook_tasks(h.begin_shutdown(ShutdownCause::Natural));
        h.run(hooks[0]);
        assert_eq!(h.exit_process(7), None);
        assert_eq!(h.next(), Next::Deadlock);
    }

    /// The hook task starts each hook's thread as a hook task and ends. The process waits for
    /// every hook thread, but not for a non-daemon one a hook starts. A hook thread that calls
    /// `exit` stays stopped and counted, so the process then ends by `halt` from another hook,
    /// or reaches the deadlock report once the others end.
    #[test]
    fn hook_threads_end_the_process_and_one_that_calls_exit_blocks_for_good() {
        for halts in [true, false] {
            let mut h = Harness::new();
            h.add_hook(1);
            h.terminate();
            assert_eq!(h.next(), Next::BeginShutdown);
            let starter = hook_tasks(h.begin_shutdown(ShutdownCause::Natural))[0];
            h.run(starter);
            let a = h
                .op(|s, _| s.start_hook_thread(false))
                .expect("an id is free");
            let b = h
                .op(|s, _| s.start_hook_thread(true))
                .expect("an id is free");
            h.terminate();
            h.run(a);
            let worker = h.spawn();
            assert_eq!(h.exit_process(7), None);
            h.run(b);
            if halts {
                h.op(|s, _| s.halt(27));
                assert_eq!(h.next(), Next::Exit(27));
            } else {
                h.terminate();
                h.run(worker);
                h.terminate();
                assert_eq!(h.next(), Next::Deadlock, "the caller still blocks for good");
            }
        }
    }

    #[test]
    fn the_process_ends_when_the_hook_threads_end_with_a_non_daemon_still_running() {
        let mut h = Harness::new();
        h.add_hook(1);
        h.terminate();
        assert_eq!(h.next(), Next::BeginShutdown);
        let starter = hook_tasks(h.begin_shutdown(ShutdownCause::Natural))[0];
        h.run(starter);
        let a = h
            .op(|s, _| s.start_hook_thread(false))
            .expect("an id is free");
        h.terminate();
        h.run(a);
        let worker = h.spawn();
        assert!(!h.op(|s, _| s.is_hook(worker)));
        h.terminate();
        assert_eq!(h.next(), Next::Exit(0));
    }

    #[test]
    #[should_panic(expected = "only a hook task starts a hook's thread")]
    fn only_a_hook_task_starts_a_hook_s_thread() {
        let mut h = Harness::new();
        h.add_hook(1);
        let _ = h.op(|s, _| s.start_hook_thread(false));
    }

    #[test]
    fn halt_ends_the_process_at_the_next_decision_even_while_hooks_run() {
        let mut h = Harness::new();
        let a = h.spawn();
        h.add_hook(1);
        h.add_hook(2);
        let hooks = hook_tasks(h.exit_process(3));
        h.run(a);
        assert!(h.yield_now());
        h.run(hooks[0]);
        h.op(|s, _| s.halt(9));
        assert_eq!(h.next(), Next::Exit(9));
    }

    #[test]
    fn a_signal_stops_its_task_and_ends_with_128_plus_the_signal() {
        let mut h = Harness::new();
        let main = h.me();
        let a = h.spawn();
        h.add_hook(1);
        assert_eq!(h.park(Timeout::Never), Outcome::Blocked);
        h.run(a);
        let hooks = hook_tasks(h.op(|s, _| s.signal(15)));
        h.run(hooks[0]);
        h.unpark(main);
        h.terminate();
        assert_eq!(
            h.next(),
            Next::Exit(143),
            "the process ends with its hooks, main ready or not"
        );
    }

    #[test]
    fn a_hook_that_cannot_get_a_task_id_is_reported_and_the_others_run() {
        let mut h = Harness::with_id_bits(1);
        h.add_hook(1);
        h.add_hook(2);
        let a = h.spawn();
        assert!(h.yield_now());
        h.run(a);
        h.terminate();
        let main = h.s.main();
        h.run(main);
        let started = h.exit_process(2).expect("the first exit wins");
        assert!(started[0].1.is_ok());
        assert!(
            started[1].1.is_err(),
            "main and the first hook use both ids"
        );
        h.run(started[0].1.unwrap());
        h.terminate();
        assert_eq!(h.next(), Next::Exit(2));
    }

    /// A signal that loses to a shutdown already under way changes nothing: the polled hook
    /// finishes and the first status stands. A later `exit` still blocks its caller for good.
    #[test]
    fn a_signal_after_the_shutdown_began_leaves_the_polled_task_running() {
        for first in [
            ShutdownCause::Exit(3),
            ShutdownCause::Signal(2),
            ShutdownCause::Natural,
        ] {
            let mut h = Harness::new();
            h.add_hook(1);
            let started = match first {
                ShutdownCause::Exit(status) => h.exit_process(status),
                ShutdownCause::Signal(signal) => h.op(|s, _| s.signal(signal)),
                ShutdownCause::Natural => {
                    h.terminate();
                    assert_eq!(h.next(), Next::BeginShutdown);
                    h.begin_shutdown(ShutdownCause::Natural)
                }
            };
            let hook = hook_tasks(started)[0];
            h.run(hook);
            assert_eq!(h.op(|s, _| s.signal(15)), None, "the signal loses");
            assert_eq!(h.me(), hook, "the hook keeps running");
            h.terminate();
            let status = match first {
                ShutdownCause::Exit(status) => status,
                ShutdownCause::Signal(signal) => 128 + signal,
                ShutdownCause::Natural => 0,
            };
            assert_eq!(h.next(), Next::Exit(status));
        }
    }

    #[test]
    #[should_panic(expected = "the library registers a hook once")]
    fn a_hook_is_registered_once() {
        let mut h = Harness::new();
        h.add_hook(1);
        h.add_hook(1);
    }

    /// A hook removed and added again starts once.
    #[test]
    fn a_hook_added_again_after_its_removal_starts_once() {
        let mut h = Harness::new();
        h.add_hook(1);
        assert_eq!(h.op(|s, _| s.remove_hook(HookId(1))), Ok(true));
        assert_eq!(h.op(|s, _| s.remove_hook(HookId(1))), Ok(false));
        h.add_hook(1);
        let hooks = hook_tasks(h.exit_process(4));
        assert_eq!(hooks.len(), 1);
        h.run(hooks[0]);
        h.terminate();
        assert_eq!(h.next(), Next::Exit(4));
    }

    /// The last hook removed after the signal came and before the poll that sees it: the poll
    /// stops its task with the signal, the shutdown begins with no hook, and the next decision
    /// ends the process with 128 plus the signal, ahead of any task that is ready.
    #[test]
    fn a_signal_with_no_hook_left_ends_the_process_at_the_next_decision() {
        for other_ready in [false, true] {
            let mut h = Harness::new();
            if other_ready {
                let _ = h.spawn_daemon();
            }
            h.add_hook(1);
            assert_eq!(h.op(|s, _| s.remove_hook(HookId(1))), Ok(true));
            let started = h.op(|s, _| s.signal(15));
            assert!(hook_tasks(started).is_empty());
            assert_eq!(h.next(), Next::Exit(143));
        }
    }

    #[test]
    #[should_panic(expected = "a signal number is between 1 and 64")]
    fn a_signal_number_is_checked_where_it_enters() {
        let mut h = Harness::new();
        let _ = h.op(|s, _| s.signal(i32::MAX));
    }
}
