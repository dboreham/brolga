//! A backend that makes no system call, for the tests of the layer above: a test says what
//! arrives, and when a cancelled operation or a job is over.

use std::{
    cell::Cell,
    collections::{BTreeMap, VecDeque},
    net::{Ipv4Addr, SocketAddr},
    os::fd::RawFd,
    rc::Rc,
};

use super::{
    Backend, Buffer, Cancel, Direction, Errno, Event, Job, OpId, Output, Request, Source, Step,
    Table,
};
use crate::sched::Nanos;

/// A socket the backend made, which counts its close.
#[derive(Debug)]
pub(crate) struct FakeSocket(Rc<Cell<usize>>);

impl Drop for FakeSocket {
    fn drop(&mut self) {
        self.0.set(self.0.get() + 1);
    }
}

#[derive(Debug)]
struct Op {
    fd: RawFd,
    direction: Direction,
    request: Request,
    /// How many bytes of a write are accepted, from the copy made when it could not finish.
    rest: Vec<u8>,
    sent: usize,
    cancelled: bool,
    /// The result of a cancelled operation or a job that is over.
    settled: Option<Result<(), Errno>>,
}

#[derive(Default)]
pub(crate) struct Fake {
    ops: Table<Op>,
    pub(crate) starts: usize,
    pub(crate) finishes: usize,
    pub(crate) cancels: usize,
    connect_results: BTreeMap<RawFd, Result<(), Errno>>,
    /// What can be read from each descriptor.
    incoming: BTreeMap<RawFd, VecDeque<u8>>,
    /// How many connections wait at each.
    connections: BTreeMap<RawFd, usize>,
    /// How many bytes each still takes, and what it has taken.
    room: BTreeMap<RawFd, usize>,
    pub(crate) written: BTreeMap<RawFd, Vec<u8>>,
    events: Vec<Event>,
    /// Whether a cancel is over only when the test settles the operation.
    pub(crate) slow_cancel: bool,
    pub(crate) refuse_jobs: bool,
    jobs: Vec<(OpId, Job<FakeSocket>)>,
    /// How many sockets the backend made and how many of them are closed.
    pub(crate) made: usize,
    pub(crate) closed: Rc<Cell<usize>>,
}

impl Default for Table<Op> {
    fn default() -> Self {
        Self::new()
    }
}

impl Fake {
    pub(crate) fn socket(&mut self) -> FakeSocket {
        self.made += 1;
        FakeSocket(Rc::clone(&self.closed))
    }

    fn waiting(&self, fd: RawFd, direction: Direction) -> Option<OpId> {
        self.ops
            .keys()
            .find(|&(_, op)| op.fd == fd && op.direction == direction && !op.cancelled)
            .map(|(key, _)| OpId(key))
    }

    fn ready(&mut self, fd: RawFd, direction: Direction) {
        if let Some(op) = self.waiting(fd, direction) {
            self.events.push(Event::Progress(op));
        }
    }

    /// Bytes that arrive, which an operation waiting for them is told about.
    pub(crate) fn arrive(&mut self, fd: RawFd, bytes: &[u8]) {
        self.incoming.entry(fd).or_default().extend(bytes);
        self.ready(fd, Direction::In);
    }

    pub(crate) fn connected(&mut self, fd: RawFd, result: Result<(), Errno>) {
        self.connect_results.insert(fd, result);
        self.ready(fd, Direction::Out);
    }

    pub(crate) fn offer(&mut self, fd: RawFd) {
        *self.connections.entry(fd).or_default() += 1;
        self.ready(fd, Direction::In);
    }

    pub(crate) fn open_room(&mut self, fd: RawFd, bytes: usize) {
        *self.room.entry(fd).or_default() += bytes;
        self.ready(fd, Direction::Out);
    }

    pub(crate) fn has_events(&self) -> bool {
        !self.events.is_empty()
    }

    pub(crate) fn signal(&mut self, signal: i32) {
        self.events.push(Event::Signal(signal));
    }

    /// The operations that were cancelled and are not over, and the jobs not yet run.
    pub(crate) fn unsettled(&self) -> Vec<OpId> {
        self.ops
            .keys()
            .filter(|(_, op)| op.cancelled && op.settled.is_none())
            .map(|(key, _)| OpId(key))
            .chain(self.jobs.iter().map(|&(op, _)| op))
            .collect()
    }

    /// Ends a cancelled operation: with what it would have done when `late` and the descriptor
    /// has that, and as cancelled otherwise.
    pub(crate) fn settle(&mut self, id: OpId, late: bool) {
        let op = self.ops.get_mut(id.0).expect("an operation");
        assert!(op.cancelled, "only a cancelled operation is settled");
        op.settled = Some(if late { Ok(()) } else { Err(libc::ECANCELED) });
        self.events.push(Event::Progress(id));
    }

    pub(crate) fn run_job(&mut self, id: OpId) {
        let at = self
            .jobs
            .iter()
            .position(|&(op, _)| op == id)
            .expect("a job");
        drop(self.jobs.remove(at));
        self.ops.get_mut(id.0).expect("a job's operation").settled = Some(Ok(()));
        self.events.push(Event::Progress(id));
    }

    fn attempt(
        &mut self,
        fd: RawFd,
        request: Request,
    ) -> Option<Result<Output<FakeSocket>, Errno>> {
        match request {
            Request::Accept => {
                let waiting = self.connections.get_mut(&fd).filter(|count| **count > 0)?;
                *waiting -= 1;
                let peer = SocketAddr::from((Ipv4Addr::LOCALHOST, 1));
                Some(Ok(Output::Accepted(self.socket(), peer)))
            }
            Request::Readable => {
                self.incoming.get(&fd).filter(|w| !w.is_empty())?;
                Some(Ok(Output::Done))
            }
            Request::Read(into) => {
                let waiting = self.incoming.get_mut(&fd).filter(|w| !w.is_empty())?;
                let count = waiting.len().min(into.len());
                for (at, byte) in waiting.drain(..count).enumerate() {
                    fill(into, at, byte);
                }
                Some(Ok(Output::Count(count)))
            }
            Request::Connect(_) => self
                .connect_results
                .remove(&fd)
                .map(|r| r.map(|()| Output::Done)),
            Request::Write(_) | Request::Urgent(_) => None,
        }
    }

    /// Writes what there is room for. Returns whether nothing is left.
    fn drain(&mut self, fd: RawFd, bytes: &[u8], sent: &mut usize) -> bool {
        let room = self.room.entry(fd).or_default();
        let count = (bytes.len() - *sent).min(*room);
        *room -= count;
        self.written
            .entry(fd)
            .or_default()
            .extend_from_slice(&bytes[*sent..*sent + count]);
        *sent += count;
        *sent == bytes.len()
    }
}

fn fill(into: Buffer, at: usize, byte: u8) {
    assert!(at < into.len());
    // SAFETY: The buffer is valid for its length while an operation can use it, which Miri
    // checks for each caller of the tests.
    unsafe { into.as_ptr().add(at).write(byte) };
}

impl Backend for Fake {
    type Socket = FakeSocket;

    fn start(&mut self, on: Source, request: Request) -> Step<FakeSocket> {
        self.starts += 1;
        let mut rest = Vec::new();
        let mut sent = 0;
        let direction = match request {
            Request::Accept | Request::Read(_) | Request::Readable => Direction::In,
            Request::Connect(_) | Request::Write(_) | Request::Urgent(_) => Direction::Out,
        };
        if let Request::Write(from) | Request::Urgent(from) = request {
            // SAFETY: The buffer is valid for its length, and nothing writes it now.
            rest = unsafe { from.bytes(0) }.to_vec();
            if self.drain(on.fd, &rest, &mut sent) {
                return Step::Done(Ok(Output::Count(sent)));
            }
        } else if let Some(result) = self.attempt(on.fd, request) {
            return Step::Done(result);
        }
        assert!(
            self.waiting(on.fd, direction).is_none(),
            "only the head of a queue has an operation"
        );
        Step::Pending(OpId(self.ops.insert(Op {
            fd: on.fd,
            direction,
            request,
            rest,
            sent,
            cancelled: false,
            settled: None,
        })))
    }

    fn finish(&mut self, id: OpId) -> Option<Result<Output<FakeSocket>, Errno>> {
        self.finishes += 1;
        let mut op = self.ops.remove(id.0).expect("an operation under way");
        let result = if self.jobs.iter().any(|&(job, _)| job == id) {
            None
        } else if op.cancelled {
            match op.settled {
                None => None,
                Some(Err(error)) => Some(Err(error)),
                Some(Ok(())) => Some(
                    self.attempt(op.fd, op.request)
                        .unwrap_or(Err(libc::ECANCELED)),
                ),
            }
        } else if op.settled.is_some() {
            Some(Ok(Output::Done))
        } else if let Request::Write(_) | Request::Urgent(_) = op.request {
            self.drain(op.fd, &op.rest, &mut op.sent)
                .then(|| Ok(Output::Count(op.sent)))
        } else {
            self.attempt(op.fd, op.request)
        };
        if result.is_none() {
            // The operation goes on under the same name.
            self.ops.restore(id.0, op);
        }
        result
    }

    fn cancel(&mut self, id: OpId) -> Cancel {
        self.cancels += 1;
        if self.slow_cancel {
            self.ops.get_mut(id.0).expect("an operation").cancelled = true;
            Cancel::Later
        } else {
            self.ops.remove(id.0).expect("an operation");
            Cancel::Now
        }
    }

    fn submit(&mut self, job: Job<FakeSocket>) -> Result<OpId, Job<FakeSocket>> {
        if self.refuse_jobs {
            return Err(job);
        }
        let id = OpId(self.ops.insert(Op {
            fd: -1,
            direction: Direction::Out,
            request: Request::Accept,
            rest: Vec::new(),
            sent: 0,
            cancelled: false,
            settled: None,
        }));
        self.jobs.push((id, job));
        Ok(id)
    }

    fn forget(&mut self, _: Source) {}

    fn wait(&mut self, _: Option<Nanos>, events: &mut Vec<Event>) {
        events.append(&mut self.events);
    }
}
