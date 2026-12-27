//! The calls under way: one queue for each handle and direction, and what each call waits for.
//! It switches no task. The caller parks where a [`Turn`] says to, and asks again with why the
//! task woke ([`Calls::resume`]).
//!
//! Only the head of a queue has an operation, so one call's bytes are never mixed with
//! another's, and whoever becomes the head tries its request before anything sleeps: what the
//! call before it did not take is already there.
//!
//! A call whose operation is cancelled ([`Cancel::Later`]) stays parked, and keeps its place,
//! until the operation is over.

use std::collections::{BTreeMap, VecDeque};

use super::{Backend, Cancel, Direction, Event, Handle, Job, OpId, Output, Request, Source, Step};
use crate::{
    platform::RawFd,
    sched::{Nanos, TaskRef, Wake},
};

/// Why a call ended without a result.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Failure {
    /// The handle was closed.
    Closed,
    TimedOut,
    Interrupted,
    Os(super::Errno),
}

/// Where a call stands.
#[derive(Debug)]
pub(crate) enum Turn<S> {
    Done(Result<Output<S>, Failure>),
    /// Behind another call: park until the call is woken or its time passes. An interrupt does
    /// not end this wait.
    Queue,
    /// Park until the call is woken, or its time passes, or it is interrupted.
    Park,
    /// Park until the call is woken and by nothing else: its cancelled operation can still use
    /// its memory.
    Drain,
}

#[derive(Clone, Copy, Debug)]
enum State {
    /// Behind another call.
    Queued(Request),
    Waiting(OpId),
    /// Ends with the failure once the operation is over.
    Cancelling(OpId, Failure),
    Cancelled(Failure),
}

#[derive(Debug)]
struct Call {
    task: TaskRef,
    fd: RawFd,
    state: State,
}

pub(crate) struct Calls<B: Backend> {
    pub(crate) backend: B,
    queues: BTreeMap<(Handle, Direction), VecDeque<Call>>,
    /// The task that waits for each operation.
    owners: BTreeMap<OpId, TaskRef>,
    events: Vec<Event>,
}

impl<B: Backend> Calls<B> {
    pub(crate) fn new(backend: B) -> Self {
        Self {
            backend,
            queues: BTreeMap::new(),
            owners: BTreeMap::new(),
            events: Vec::new(),
        }
    }

    /// Makes `task`'s call: tries it at once when no other call is ahead of it.
    pub(crate) fn begin(
        &mut self,
        task: TaskRef,
        on: Source,
        direction: Direction,
        request: Request,
    ) -> Turn<B::Socket> {
        let queue = self.queues.entry((on.handle, direction)).or_default();
        let turn = if queue.is_empty() {
            Turn::Park
        } else {
            Turn::Queue
        };
        let state = if queue.is_empty() {
            match self.backend.start(on, request) {
                Step::Done(result) => {
                    self.queues.remove(&(on.handle, direction));
                    return Turn::Done(result.map_err(Failure::Os));
                }
                Step::Pending(op) => {
                    self.owners.insert(op, task);
                    State::Waiting(op)
                }
            }
        } else {
            State::Queued(request)
        };
        queue.push_back(Call {
            task,
            fd: on.fd,
            state,
        });
        turn
    }

    /// Goes on with `task`'s parked call, which woke by `why`. `wake` readies the task whose
    /// turn it is when this call leaves its queue.
    pub(crate) fn resume(
        &mut self,
        task: TaskRef,
        handle: Handle,
        direction: Direction,
        why: Wake,
        wake: &mut dyn FnMut(TaskRef),
    ) -> Turn<B::Socket> {
        let cause = match why {
            Wake::Io => None,
            Wake::TimedOut => Some(Failure::TimedOut),
            Wake::Interrupted => Some(Failure::Interrupted),
            other => panic!("a wait for I/O does not end by {other:?}"),
        };
        let queue = self
            .queues
            .get_mut(&(handle, direction))
            .expect("a parked call is in its queue");
        let at = queue
            .iter()
            .position(|call| call.task == task)
            .expect("a parked call is in its queue");
        let call = &mut queue[at];
        let result = match (call.state, cause) {
            (State::Cancelled(failure), _) | (State::Queued(_), Some(failure)) => Err(failure),
            (State::Queued(_), None) if at > 0 => return Turn::Queue,
            (State::Queued(request), None) => {
                let on = Source {
                    handle,
                    fd: call.fd,
                };
                match self.backend.start(on, request) {
                    Step::Done(result) => result.map_err(Failure::Os),
                    Step::Pending(op) => {
                        call.state = State::Waiting(op);
                        self.owners.insert(op, task);
                        return Turn::Park;
                    }
                }
            }
            (State::Waiting(op), None) => match self.backend.finish(op) {
                Some(result) => {
                    self.owners.remove(&op);
                    result.map_err(Failure::Os)
                }
                None => return Turn::Park,
            },
            (State::Waiting(op), Some(failure)) => {
                // A deadline ends the wait, but a ready operation still owns its result.
                let ready = if failure == Failure::TimedOut {
                    self.backend.finish(op)
                } else {
                    None
                };
                if let Some(result) = ready {
                    self.owners.remove(&op);
                    result.map_err(Failure::Os)
                } else {
                    match self.backend.cancel(op) {
                        Cancel::Now => {
                            self.owners.remove(&op);
                            Err(failure)
                        }
                        Cancel::Later => {
                            call.state = State::Cancelling(op, failure);
                            return Turn::Drain;
                        }
                    }
                }
            }
            (State::Cancelling(op, failure), _) => match self.backend.finish(op) {
                Some(result) => {
                    self.owners.remove(&op);
                    match result {
                        // The operation finished before the cancel reached it, and its bytes
                        // or its connection are gone from the socket. A closed handle's are
                        // dropped, and a new socket with them.
                        Ok(output) if failure != Failure::Closed => Ok(output),
                        _ => Err(failure),
                    }
                }
                None => return Turn::Drain,
            },
        };
        queue.remove(at);
        if at == 0
            && let Some(next) = queue.front()
        {
            wake(next.task);
        }
        if queue.is_empty() {
            self.queues.remove(&(handle, direction));
        }
        Turn::Done(result)
    }

    /// Ends every call on a handle that is being closed, and stops watching it. The caller closes
    /// the descriptor after this, at once: no task is inside a system call on it.
    pub(crate) fn close(&mut self, on: Source, wake: &mut dyn FnMut(TaskRef)) {
        for direction in [Direction::In, Direction::Out] {
            let Some(queue) = self.queues.get_mut(&(on.handle, direction)) else {
                continue;
            };
            for call in queue {
                call.state = match call.state {
                    State::Waiting(op) => match self.backend.cancel(op) {
                        Cancel::Now => {
                            self.owners.remove(&op);
                            State::Cancelled(Failure::Closed)
                        }
                        Cancel::Later => State::Cancelling(op, Failure::Closed),
                    },
                    State::Cancelling(op, _) => State::Cancelling(op, Failure::Closed),
                    State::Queued(_) | State::Cancelled(_) => State::Cancelled(Failure::Closed),
                };
                wake(call.task);
            }
        }
        self.backend.forget(on);
    }

    /// Hands `job` to a helper for `task`, which parks until [`Calls::job_over`] says so.
    pub(crate) fn submit(
        &mut self,
        task: TaskRef,
        job: Job<B::Socket>,
    ) -> Result<OpId, Job<B::Socket>> {
        let op = self.backend.submit(job)?;
        self.owners.insert(op, task);
        Ok(op)
    }

    /// Whether the job has finished, which ends its operation.
    pub(crate) fn job_over(&mut self, op: OpId) -> bool {
        let over = self.backend.finish(op).is_some();
        if over {
            self.owners.remove(&op);
        }
        over
    }

    /// Waits as [`Backend::wait`] does, readies the tasks whose operations may have finished, and
    /// returns a pending stop signal.
    pub(crate) fn wait(
        &mut self,
        until: Option<Nanos>,
        ready: &mut dyn FnMut(TaskRef),
    ) -> Option<i32> {
        self.events.clear();
        self.backend.wait(until, &mut self.events);
        let mut signal = None;
        for &event in &self.events {
            match event {
                // An operation that has ended since its event was taken has no owner.
                Event::Progress(op) => {
                    if let Some(&task) = self.owners.get(&op) {
                        ready(task);
                    }
                }
                Event::Signal(number) => signal = Some(number),
            }
        }
        signal
    }

    /// Whether no call is under way.
    #[cfg(test)]
    pub(crate) fn is_idle(&self) -> bool {
        self.queues.is_empty() && self.owners.is_empty()
    }
}

#[cfg(test)]
mod tests {
    use std::{cell::Cell, ptr::NonNull, rc::Rc};

    use super::*;
    use crate::{
        poller::{
            Buffer, Key,
            fake::{Fake, FakeSocket},
        },
        sched::{Clock, IoWait, Next, Outcome, Scheduler, ThreadState, Timeout},
    };

    #[derive(Clone, Default)]
    struct Now(Rc<Cell<Nanos>>);

    impl Clock for Now {
        fn now(&self) -> Nanos {
            self.0.get()
        }
    }

    /// Memory a call reads or writes through a raw pointer, as it does a Java array.
    struct Memory(NonNull<[u8]>);

    impl Memory {
        fn new(bytes: &[u8]) -> Self {
            let raw = Box::into_raw(Box::<[u8]>::from(bytes));
            Self(NonNull::new(raw).expect("a box is not null"))
        }

        fn buffer(&self) -> Buffer {
            // SAFETY: The memory lives until the test drops it, after its calls end.
            unsafe { Buffer::new(self.0.cast(), self.0.len()) }
        }

        fn bytes(&self) -> Vec<u8> {
            // SAFETY: No call writes while the test looks.
            unsafe { self.0.as_ref() }.to_vec()
        }

        fn fill(&mut self, byte: u8) {
            // SAFETY: No call uses a slice of the memory while the test writes it.
            unsafe { self.0.as_mut() }.fill(byte);
        }
    }

    impl Drop for Memory {
        fn drop(&mut self) {
            // SAFETY: The pointer came from `Box::into_raw`.
            drop(unsafe { Box::from_raw(self.0.as_ptr()) });
        }
    }

    const IN: Direction = Direction::In;
    const OUT: Direction = Direction::Out;

    fn on(fd: RawFd) -> Source {
        Source {
            handle: Handle(Key::from_bits(i64::from(fd))),
            fd,
        }
    }

    #[derive(Clone, Copy)]
    struct How {
        wait: IoWait,
        deadline: Timeout,
    }

    const PLATFORM: How = How {
        wait: IoWait::Platform,
        deadline: Timeout::Never,
    };

    const VIRTUAL: How = How {
        wait: IoWait::Virtual,
        deadline: Timeout::Never,
    };

    fn until(deadline: Nanos) -> How {
        How {
            wait: IoWait::Platform,
            deadline: Timeout::At(deadline),
        }
    }

    type Ended = Result<Output<FakeSocket>, Failure>;

    /// A scheduler and the calls on a fake backend, driven as the runtime drives them. The test
    /// acts as the main task.
    struct World {
        calls: Calls<Fake>,
        sched: Scheduler<Now>,
        clock: Now,
        parked: BTreeMap<TaskRef, (Handle, Direction, How)>,
        ended: BTreeMap<TaskRef, Ended>,
        signals: Vec<i32>,
        resumes: usize,
    }

    impl World {
        fn new() -> Self {
            let clock = Now::default();
            let sched = Scheduler::new(clock.clone());
            Self {
                calls: Calls::new(Fake::default()),
                sched,
                clock,
                parked: BTreeMap::new(),
                ended: BTreeMap::new(),
                signals: Vec::new(),
                resumes: 0,
            }
        }

        fn fake(&mut self) -> &mut Fake {
            &mut self.calls.backend
        }

        /// Takes the running task's call as far as it goes without another task running.
        fn follow(
            &mut self,
            handle: Handle,
            direction: Direction,
            how: How,
            mut turn: Turn<FakeSocket>,
        ) {
            let task = self.sched.running();
            loop {
                let outcome = match turn {
                    Turn::Done(result) => {
                        self.ended.insert(task, result);
                        self.sched.terminate(false);
                        return;
                    }
                    Turn::Queue => self.sched.io_block(IoWait::Queued, how.deadline),
                    Turn::Park => self.sched.io_block(how.wait, how.deadline),
                    Turn::Drain => self.sched.io_block(IoWait::Platform, Timeout::Never),
                };
                let Outcome::Done(why) = outcome else {
                    self.parked.insert(task, (handle, direction, how));
                    return;
                };
                turn = self.resume(task, handle, direction, why);
            }
        }

        fn resume(
            &mut self,
            task: TaskRef,
            handle: Handle,
            direction: Direction,
            why: Wake,
        ) -> Turn<FakeSocket> {
            let sched = &mut self.sched;
            self.calls
                .resume(task, handle, direction, why, &mut |t| sched.io_ready(t))
        }

        fn poll(&mut self, until: Option<Nanos>) {
            let sched = &mut self.sched;
            let signal = self.calls.wait(until, &mut |t| sched.io_ready(t));
            self.signals.extend(signal);
        }

        /// Schedules until `stop` runs, or until nothing can happen.
        fn run(&mut self, stop: TaskRef) -> bool {
            for _ in 0..200 {
                match self.sched.schedule() {
                    Next::Run(task) => {
                        if let Some((handle, direction, how)) = self.parked.remove(&task) {
                            self.resumes += 1;
                            let why = self.sched.take_wake();
                            let turn = self.resume(task, handle, direction, why);
                            self.follow(handle, direction, how, turn);
                        } else if task == stop {
                            return true;
                        } else {
                            panic!("{task:?} has nothing to do");
                        }
                    }
                    Next::Poll => self.poll(Some(0)),
                    Next::Idle(until) => {
                        if self.calls.backend.has_events() {
                            self.poll(until);
                        } else if let Some(until) = until {
                            self.clock.0.set(until);
                        } else {
                            return false;
                        }
                    }
                    Next::Deadlock => return false,
                    other => panic!("{other:?}"),
                }
            }
            panic!("the tasks never come to rest");
        }

        /// Lets every other task go as far as it can while the main task keeps yielding.
        fn settle(&mut self) {
            let main = self.sched.main();
            // A poll at the end of a round readies tasks that the next round runs, so one round
            // that resumes nothing does not say that everything is at rest.
            let mut quiet = 0;
            for _ in 0..200 {
                let before = self.resumes;
                if self.sched.yield_now() {
                    assert!(self.run(main), "the main task is ready");
                }
                // A last look can finish before the readiness event is collected.
                if self.calls.backend.has_events() {
                    self.poll(Some(0));
                }
                let rested = self.resumes == before && !self.calls.backend.has_events();
                quiet = if rested { quiet + 1 } else { 0 };
                if quiet == 2 {
                    return;
                }
            }
            panic!("the tasks never settle");
        }

        /// Parks the main task for good, so that the scheduler has to wait for the others.
        fn leave(&mut self) {
            let main = self.sched.main();
            assert_eq!(self.sched.park(Timeout::Never), Outcome::Blocked);
            assert!(!self.run(main));
        }

        /// Runs what a test did to the calls after [`World::leave`].
        fn leave_again(&mut self) {
            let main = self.sched.main();
            assert!(!self.run(main));
        }

        /// A new task that makes a call. `between` runs after the call was tried and before the
        /// task sleeps.
        fn call_beside(
            &mut self,
            source: Source,
            direction: Direction,
            request: Request,
            how: How,
            between: impl FnOnce(&mut Fake),
        ) -> TaskRef {
            let main = self.sched.main();
            let task = self.sched.spawn(false).expect("an id");
            assert!(self.sched.yield_now());
            assert!(self.run(task), "the new task runs");
            let turn = self.calls.begin(task, source, direction, request);
            between(self.fake());
            self.follow(source.handle, direction, how, turn);
            assert!(self.run(main), "the main task runs again");
            task
        }

        fn call(
            &mut self,
            source: Source,
            direction: Direction,
            request: Request,
            how: How,
        ) -> TaskRef {
            self.call_beside(source, direction, request, how, |_| {})
        }

        fn close(&mut self, source: Source) {
            let sched = &mut self.sched;
            self.calls.close(source, &mut |t| sched.io_ready(t));
        }

        fn count(&self, task: TaskRef) -> usize {
            match self.ended.get(&task) {
                Some(Ok(Output::Count(count))) => *count,
                other => panic!("{task:?} ended as {other:?}"),
            }
        }

        fn failure(&self, task: TaskRef) -> Failure {
            match self.ended.get(&task) {
                Some(Err(failure)) => *failure,
                other => panic!("{task:?} ended as {other:?}"),
            }
        }

        fn is_parked(&self, task: TaskRef) -> bool {
            self.parked.contains_key(&task)
        }

        /// Every call has ended and every socket made for a call is closed.
        fn finish(mut self) {
            assert!(self.parked.is_empty(), "a call is still parked");
            assert!(self.calls.is_idle());
            self.ended.clear();
            let made = self.calls.backend.made;
            assert_eq!(self.calls.backend.closed.get(), made);
        }
    }

    #[test]
    fn a_waiting_call_is_no_deadlock() {
        let mut w = World::new();
        let task = w.call(on(3), IN, Request::Accept, PLATFORM);
        let main = w.sched.main();
        assert_eq!(w.sched.park(Timeout::Never), Outcome::Blocked);
        assert_eq!(w.sched.schedule(), Next::Idle(None));
        assert!(!w.run(main));
        assert!(w.is_parked(task));
        w.fake().offer(3);
        assert!(!w.run(main));
        assert!(matches!(w.ended[&task], Ok(Output::Accepted(..))));
        w.finish();
    }

    /// The things that can happen to a read that found no data.
    #[derive(Clone, Copy, Debug, PartialEq)]
    enum Happens {
        Data,
        Close,
        Signal,
    }

    /// Before the try, between the try and the sleep, or once the task is parked.
    #[derive(Clone, Copy, Debug, PartialEq, PartialOrd)]
    enum When {
        Before,
        Between,
        Parked,
    }

    fn orders(rest: &[Happens]) -> Vec<Vec<(Happens, When)>> {
        if rest.is_empty() {
            return vec![Vec::new()];
        }
        let mut all = Vec::new();
        for (at, &first) in rest.iter().enumerate() {
            let mut others = rest.to_vec();
            others.remove(at);
            for when in [When::Before, When::Between, When::Parked] {
                // Only another task closes, and none runs until this one has parked.
                if first == Happens::Close && when != When::Parked {
                    continue;
                }
                for mut tail in orders(&others) {
                    if tail.first().is_none_or(|&(_, next)| when <= next) {
                        tail.insert(0, (first, when));
                        all.push(tail);
                    }
                }
            }
        }
        all
    }

    #[test]
    fn nothing_between_the_try_and_the_sleep_is_lost() {
        use Happens::{Close, Data, Signal};
        let mut tried = 0;
        for set in [
            &[Data][..],
            &[Close],
            &[Data, Close],
            &[Data, Signal],
            &[Close, Signal],
            &[Data, Close, Signal],
        ] {
            for order in orders(set) {
                tried += 1;
                let mut w = World::new();
                let memory = Memory::new(&[0; 4]);
                let at = |when| order.iter().filter(move |&&(_, w)| w == when);
                let act = |fake: &mut Fake, what| match what {
                    Data => fake.arrive(3, b"x"),
                    Signal => fake.signal(15),
                    Close => panic!("a close is another task's call"),
                };
                for &(what, _) in at(When::Before) {
                    act(w.fake(), what);
                }
                let task = w.call_beside(
                    on(3),
                    IN,
                    Request::Read(memory.buffer()),
                    PLATFORM,
                    |fake| {
                        for &(what, _) in at(When::Between) {
                            act(fake, what);
                        }
                    },
                );
                for &(what, _) in at(When::Parked) {
                    match what {
                        Close => w.close(on(3)),
                        what => act(w.fake(), what),
                    }
                }
                w.leave();
                let data = order.iter().position(|&(what, _)| what == Data);
                let close = order.iter().position(|&(what, _)| what == Close);
                // Data that was there at the call's try is read. So is data that no close comes
                // to; a close that comes before the woken call has run ends it, and the data
                // stays unread.
                let read = match (data, close) {
                    (Some(data), Some(_)) => order[data].1 == When::Before,
                    (data, _) => data.is_some(),
                };
                if read {
                    assert_eq!(w.count(task), 1, "{order:?}");
                } else if close.is_some() {
                    assert_eq!(w.failure(task), Failure::Closed, "{order:?}");
                } else {
                    assert!(w.is_parked(task), "{order:?}");
                    w.close(on(3));
                    w.leave_again();
                }
                // A signal that no call slept through is still there for the next wait.
                w.poll(Some(0));
                let signals = if order.iter().any(|&(what, _)| what == Signal) {
                    vec![15]
                } else {
                    Vec::new()
                };
                assert_eq!(w.signals, signals, "{order:?}");
                w.finish();
            }
        }
        assert!(tried > 40, "{tried} orders");
    }

    #[test]
    fn the_next_reader_tries_before_it_sleeps() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let a = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let b = w.call(on(3), IN, Request::Read(second.buffer()), PLATFORM);
        // One event for two bytes: only the first reader is told.
        w.fake().arrive(3, b"ab");
        w.settle();
        assert_eq!((w.count(a), first.bytes()), (1, b"a".to_vec()));
        assert_eq!((w.count(b), second.bytes()), (1, b"b".to_vec()));
        w.finish();
    }

    #[test]
    fn a_timeout_looks_once_for_a_read_before_cancelling() {
        for ready in [false, true] {
            for slow in [false, true] {
                let mut w = World::new();
                w.fake().slow_cancel = slow;
                let memory = Memory::new(&[0]);
                let task = w.call(on(3), IN, Request::Read(memory.buffer()), until(10));
                if ready {
                    w.fake().arrive(3, b"ab");
                }
                let before = w.fake().finishes;
                w.clock.0.set(10);
                w.settle();
                assert_eq!(w.fake().finishes - before, 1);
                assert_eq!(w.fake().starts, 1);
                assert_eq!(w.fake().cancels, usize::from(!ready));
                if ready {
                    assert_eq!((w.count(task), memory.bytes()), (1, b"a".to_vec()));
                    let next = Memory::new(&[0]);
                    let after = w.call(on(3), IN, Request::Read(next.buffer()), PLATFORM);
                    assert_eq!((w.count(after), next.bytes()), (1, b"b".to_vec()));
                } else if slow {
                    assert!(w.is_parked(task));
                    let op = w.fake().unsettled()[0];
                    w.fake().settle(op, false);
                    w.settle();
                    assert_eq!(w.failure(task), Failure::TimedOut);
                } else {
                    assert_eq!(w.failure(task), Failure::TimedOut);
                }
                w.finish();
            }
        }
    }

    #[test]
    fn a_timeout_returns_an_accepted_connection_exactly_once() {
        for slow in [false, true] {
            let mut w = World::new();
            w.fake().slow_cancel = slow;
            let task = w.call(on(3), IN, Request::Accept, until(10));
            w.fake().offer(3);
            w.clock.0.set(10);
            w.settle();
            assert!(matches!(w.ended[&task], Ok(Output::Accepted(_, _))));
            assert_eq!((w.fake().made, w.fake().cancels), (1, 0));
            let next = w.call(on(3), IN, Request::Accept, until(20));
            w.clock.0.set(20);
            w.settle();
            if slow {
                let op = w.fake().unsettled()[0];
                w.fake().settle(op, false);
                w.settle();
            }
            assert_eq!(w.failure(next), Failure::TimedOut);
            w.finish();
        }
    }

    #[test]
    fn a_timeout_returns_a_connect_result_including_its_error() {
        for result in [Ok(()), Err(libc::ECONNREFUSED)] {
            let mut w = World::new();
            let task = w.call(
                on(3),
                OUT,
                Request::Connect("127.0.0.1:1".parse().unwrap()),
                until(10),
            );
            w.fake().connected(3, result);
            w.clock.0.set(10);
            w.settle();
            match result {
                Ok(()) => assert!(matches!(w.ended[&task], Ok(Output::Done))),
                Err(error) => assert_eq!(w.failure(task), Failure::Os(error)),
            }
            assert_eq!((w.fake().finishes, w.fake().cancels), (1, 0));
            w.finish();
        }
    }

    #[test]
    fn a_timeout_finishes_a_ready_write_and_cancels_an_incomplete_one() {
        for room in [1, 2] {
            let mut w = World::new();
            let memory = Memory::new(b"ab");
            let task = w.call(on(3), OUT, Request::Write(memory.buffer()), until(10));
            w.fake().open_room(3, room);
            w.clock.0.set(10);
            w.settle();
            if room == 2 {
                assert_eq!(w.count(task), 2);
            } else {
                assert_eq!(w.failure(task), Failure::TimedOut);
            }
            assert_eq!(&w.fake().written[&3], &b"ab"[..room]);
            assert_eq!(w.fake().finishes, 1);
            w.finish();
        }
    }

    #[test]
    fn close_and_interrupt_do_not_take_a_ready_result_on_timeout() {
        for close in [false, true] {
            let mut w = World::new();
            let memory = Memory::new(&[0]);
            let task = w.call(
                on(3),
                IN,
                Request::Read(memory.buffer()),
                How {
                    wait: IoWait::Virtual,
                    deadline: Timeout::At(10),
                },
            );
            w.fake().arrive(3, b"q");
            if close {
                w.close(on(3));
            } else {
                w.sched.interrupt(task);
            }
            w.clock.0.set(10);
            w.settle();
            assert_eq!(
                w.failure(task),
                if close {
                    Failure::Closed
                } else {
                    Failure::Interrupted
                }
            );
            assert_eq!(w.fake().finishes, 0);
            assert_eq!(memory.bytes(), [0]);
            w.finish();
        }
    }

    #[test]
    fn a_signal_does_not_hide_a_result_at_the_deadline() {
        let mut w = World::new();
        let memory = Memory::new(&[0]);
        let task = w.call(on(3), IN, Request::Read(memory.buffer()), until(10));
        w.fake().arrive(3, b"s");
        w.fake().signal(15);
        w.clock.0.set(10);
        w.settle();
        assert_eq!((w.count(task), memory.bytes()), (1, b"s".to_vec()));
        w.poll(Some(0));
        assert_eq!(w.signals, [15]);
        w.finish();
    }

    #[test]
    fn a_queued_timeout_leaves_ready_bytes_for_the_head() {
        let mut w = World::new();
        let first = Memory::new(&[0]);
        let second = Memory::new(&[0]);
        let head = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let behind = w.call(on(3), IN, Request::Read(second.buffer()), until(10));
        w.fake().arrive(3, b"ab");
        w.clock.0.set(10);
        w.settle();
        assert_eq!(w.failure(behind), Failure::TimedOut);
        assert_eq!((w.count(head), first.bytes()), (1, b"a".to_vec()));
        assert_eq!(second.bytes(), [0]);
        assert_eq!(
            (w.fake().starts, w.fake().finishes, w.fake().cancels),
            (1, 1, 0)
        );
        let third = Memory::new(&[0]);
        let next = w.call(on(3), IN, Request::Read(third.buffer()), PLATFORM);
        assert_eq!((w.count(next), third.bytes()), (1, b"b".to_vec()));
        w.finish();
    }

    #[test]
    fn two_timed_readers_and_acceptors_keep_the_queued_timeout() {
        for accepting in [false, true] {
            let mut w = World::new();
            let first = Memory::new(&[0]);
            let second = Memory::new(&[0]);
            let request = |buffer| {
                if accepting {
                    Request::Accept
                } else {
                    Request::Read(buffer)
                }
            };
            let head = w.call(on(3), IN, request(first.buffer()), until(10));
            let queued = w.call(on(3), IN, request(second.buffer()), until(10));
            if accepting {
                w.fake().offer(3);
                w.fake().offer(3);
            } else {
                w.fake().arrive(3, b"ab");
            }
            w.clock.0.set(10);
            w.settle();
            assert_eq!(w.failure(queued), Failure::TimedOut);
            assert_eq!((w.fake().starts, w.fake().finishes), (1, 1));
            if accepting {
                assert!(matches!(w.ended[&head], Ok(Output::Accepted(_, _))));
            } else {
                assert_eq!((w.count(head), first.bytes()), (1, b"a".to_vec()));
                assert_eq!(second.bytes(), [0]);
            }
            let next = w.call(on(3), IN, request(second.buffer()), PLATFORM);
            if accepting {
                assert!(matches!(w.ended[&next], Ok(Output::Accepted(_, _))));
                assert_eq!(w.fake().made, 2);
            } else {
                assert_eq!((w.count(next), second.bytes()), (1, b"b".to_vec()));
            }
            w.finish();
        }
    }

    #[test]
    fn a_close_after_the_timeout_wake_still_wins_over_ready_data() {
        let mut w = World::new();
        let memory = Memory::new(&[0]);
        let task = w.call(on(3), IN, Request::Read(memory.buffer()), until(10));
        w.fake().arrive(3, b"c");
        w.clock.0.set(10);
        assert!(w.sched.yield_now());
        w.close(on(3));
        assert!(w.run(w.sched.main()));
        w.settle();
        assert_eq!(w.failure(task), Failure::Closed);
        assert_eq!(w.fake().finishes, 0);
        assert_eq!(memory.bytes(), [0]);
        w.finish();
    }

    #[test]
    fn a_reader_that_times_out_leaves_its_turn_to_the_next() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let a = w.call(on(3), IN, Request::Read(first.buffer()), until(10));
        let b = w.call(on(3), IN, Request::Read(second.buffer()), PLATFORM);
        w.clock.0.set(10);
        w.settle();
        assert_eq!(w.failure(a), Failure::TimedOut);
        assert!(w.is_parked(b));
        w.fake().arrive(3, b"z");
        w.settle();
        assert_eq!((w.count(b), second.bytes()), (1, b"z".to_vec()));
        w.finish();
    }

    #[test]
    fn a_queued_reader_that_times_out_keeps_the_head_waiting() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let a = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let b = w.call(on(3), IN, Request::Read(second.buffer()), until(10));
        w.clock.0.set(10);
        w.settle();
        assert_eq!(w.failure(b), Failure::TimedOut);
        w.fake().arrive(3, b"q");
        w.settle();
        assert_eq!(w.count(a), 1);
        w.finish();
    }

    #[test]
    fn a_close_ends_every_call_on_the_handle() {
        let mut w = World::new();
        let (first, second, out) = (Memory::new(&[0]), Memory::new(&[0]), Memory::new(b"abc"));
        let a = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let b = w.call(on(3), IN, Request::Read(second.buffer()), VIRTUAL);
        let c = w.call(on(3), OUT, Request::Write(out.buffer()), PLATFORM);
        let other = w.call(on(4), IN, Request::Accept, PLATFORM);
        w.close(on(3));
        w.settle();
        for task in [a, b, c] {
            assert_eq!(w.failure(task), Failure::Closed);
        }
        assert!(w.is_parked(other));
        w.close(on(4));
        w.settle();
        w.finish();
    }

    #[test]
    fn an_interrupt_ends_a_virtual_threads_call_and_no_platform_threads() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let platform = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let virtual_ = w.call(on(4), IN, Request::Read(second.buffer()), VIRTUAL);
        w.sched.interrupt(platform);
        w.sched.interrupt(virtual_);
        w.settle();
        assert_eq!(w.failure(virtual_), Failure::Interrupted);
        assert!(w.is_parked(platform));
        w.fake().arrive(3, b"p");
        w.settle();
        assert_eq!(w.count(platform), 1);
        w.finish();
    }

    #[test]
    fn an_interrupt_does_not_end_a_call_behind_another() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let head = w.call(on(3), IN, Request::Read(first.buffer()), VIRTUAL);
        let behind = w.call(on(3), IN, Request::Read(second.buffer()), VIRTUAL);
        w.sched.interrupt(behind);
        w.settle();
        assert!(w.is_parked(behind));
        // Its thread waits, also a platform thread's, while the head's is in the system.
        assert_eq!(w.sched.thread_state(behind), Some(ThreadState::Waiting));
        // Its turn comes, and there is something for it.
        w.fake().arrive(3, b"ab");
        w.settle();
        assert_eq!((w.count(head), w.count(behind)), (1, 1));
        w.finish();
    }

    #[test]
    fn a_time_limit_ends_a_call_behind_another_and_leaves_the_head() {
        let mut w = World::new();
        let (first, second) = (Memory::new(&[0]), Memory::new(&[0]));
        let head = w.call(on(3), IN, Request::Read(first.buffer()), PLATFORM);
        let behind = w.call(on(3), IN, Request::Read(second.buffer()), until(10));
        w.clock.0.set(10);
        w.settle();
        assert_eq!(w.failure(behind), Failure::TimedOut);
        assert!(w.is_parked(head));
        w.fake().arrive(3, b"a");
        w.settle();
        assert_eq!(w.count(head), 1);
        w.finish();
    }

    /// Ways for a parked call to be cancelled.
    #[derive(Clone, Copy, Debug)]
    enum Ends {
        Timeout,
        Interrupt,
        Close,
    }

    /// Parks a call, ends it by `ends` on a backend whose cancel is over later, and returns the
    /// world with the call still parked.
    fn cancelled(request: Request, ends: Ends) -> (World, TaskRef) {
        let mut w = World::new();
        w.fake().slow_cancel = true;
        let how = match ends {
            Ends::Timeout => until(10),
            Ends::Interrupt => VIRTUAL,
            Ends::Close => PLATFORM,
        };
        let task = w.call(on(3), IN, request, how);
        match ends {
            Ends::Timeout => w.clock.0.set(10),
            Ends::Interrupt => w.sched.interrupt(task),
            Ends::Close => w.close(on(3)),
        }
        w.settle();
        assert!(w.is_parked(task), "the operation is not over");
        // Nothing but the operation's end wakes it.
        w.sched.interrupt(task);
        w.clock.0.set(1_000);
        w.settle();
        assert!(w.is_parked(task));
        (w, task)
    }

    #[test]
    fn a_cancelled_read_waits_for_its_operation_and_its_result_counts() {
        for ends in [Ends::Timeout, Ends::Interrupt, Ends::Close] {
            for late in [false, true] {
                let memory = Memory::new(&[0]);
                let (mut w, task) = cancelled(Request::Read(memory.buffer()), ends);
                w.fake().arrive(3, b"l");
                let id = w.fake().unsettled()[0];
                w.fake().settle(id, late);
                w.settle();
                match (ends, late) {
                    (Ends::Close, _) => assert_eq!(w.failure(task), Failure::Closed),
                    // The operation read the byte, so the call returns it.
                    (_, true) => assert_eq!((w.count(task), memory.bytes()), (1, b"l".to_vec())),
                    (Ends::Timeout, false) => assert_eq!(w.failure(task), Failure::TimedOut),
                    (Ends::Interrupt, false) => {
                        assert_eq!(w.failure(task), Failure::Interrupted);
                    }
                }
                w.finish();
            }
        }
    }

    #[test]
    fn a_connection_that_arrives_for_a_closed_listener_is_closed() {
        let (mut w, task) = cancelled(Request::Accept, Ends::Close);
        w.fake().offer(3);
        let id = w.fake().unsettled()[0];
        w.fake().settle(id, true);
        w.settle();
        assert_eq!(w.failure(task), Failure::Closed);
        assert_eq!((w.fake().made, w.fake().closed.get()), (1, 1));
        w.finish();
    }

    #[test]
    fn a_write_that_waits_sends_the_bytes_it_was_given() {
        let mut w = World::new();
        let mut memory = Memory::new(b"abcdef");
        w.fake().open_room(3, 2);
        let task = w.call(on(3), OUT, Request::Write(memory.buffer()), PLATFORM);
        let second = Memory::new(b"XY");
        let after = w.call(on(3), OUT, Request::Write(second.buffer()), PLATFORM);
        memory.fill(b'!');
        w.fake().open_room(3, 3);
        w.settle();
        assert!(w.is_parked(task));
        w.fake().open_room(3, 3);
        w.settle();
        assert_eq!((w.count(task), w.count(after)), (6, 2));
        assert_eq!(w.fake().written[&3], b"abcdefXY");
        w.finish();
    }

    #[test]
    fn a_job_parks_its_task_until_it_has_run() {
        let mut w = World::new();
        let main = w.sched.main();
        let socket = w.fake().socket();
        let task = w.sched.running();
        let op = w.calls.submit(task, Job::Close(socket)).expect("a helper");
        assert_eq!(
            w.sched.io_block(IoWait::Platform, Timeout::Never),
            Outcome::Blocked
        );
        assert_eq!(w.sched.schedule(), Next::Idle(None));
        assert_eq!(w.fake().closed.get(), 0);
        w.fake().run_job(op);
        w.poll(None);
        assert_eq!(w.sched.schedule(), Next::Run(main));
        assert!(w.calls.job_over(op));
        w.finish();
    }

    #[test]
    fn a_job_that_gets_no_helper_is_given_back() {
        let mut w = World::new();
        w.fake().refuse_jobs = true;
        let socket = w.fake().socket();
        let task = w.sched.running();
        let back = w.calls.submit(task, Job::Close(socket));
        assert!(back.is_err());
        drop(back);
        w.finish();
    }
}
