//! The backend for Linux: sockets that do not block, watched edge-triggered by one `epoll`
//! descriptor, and helper threads for the calls that have nothing to watch.
//!
//! A socket is added at the first operation on it that cannot finish, and every operation is
//! tried before anything waits. Adding reports what is ready already, and an edge that comes
//! between a try and the wait is kept by the system, so none is lost. An edge that finds no
//! operation is dropped: the next call tries first. The kernel holds no operation's memory, so a
//! cancel is over at once.

use std::{
    collections::BTreeMap,
    mem,
    net::SocketAddr,
    os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd},
    ptr,
    time::Duration,
};

use super::{
    Backend, Buffer, Cancel, Direction, Errno, Event, Handle, Job, OpId, Output, Request, Source,
    Step, Table, helper::Helpers,
};
use crate::{
    net::sys,
    sched::{Clock as _, Nanos},
    shutdown,
    tasks::Monotonic,
};

/// The token of the helpers' descriptor. A handle's is never negative as an `i64`.
const HELPERS: u64 = u64::MAX;

enum Work {
    Accept,
    Connect,
    Read(Buffer),
    Write {
        /// What is left to write, copied.
        rest: Vec<u8>,
        flags: i32,
        sent: usize,
        total: usize,
    },
}

enum Op {
    Socket {
        on: Source,
        direction: Direction,
        work: Work,
    },
    Job {
        over: bool,
    },
}

/// The operations of a socket that was added.
#[derive(Default)]
struct Watch {
    input: Option<OpId>,
    output: Option<OpId>,
}

impl Watch {
    fn slot(&mut self, direction: Direction) -> &mut Option<OpId> {
        match direction {
            Direction::In => &mut self.input,
            Direction::Out => &mut self.output,
        }
    }
}

pub(crate) struct Epoll {
    epoll: OwnedFd,
    watched: BTreeMap<Handle, Watch>,
    ops: Table<Op>,
    helpers: Option<Helpers>,
}

/// The system's error, unless it says that the call would block.
fn pending<T>(result: Result<T, Errno>) -> Option<Result<T, Errno>> {
    match result {
        Err(libc::EAGAIN | libc::EINPROGRESS) => None,
        result => Some(result),
    }
}

fn accept(fd: RawFd) -> Option<Result<Output<OwnedFd>, Errno>> {
    let accepted: Result<(OwnedFd, SocketAddr), Errno> = sys::accept(fd, libc::SOCK_NONBLOCK);
    pending(accepted).map(|result| result.map(|(new, peer)| Output::Accepted(new, peer)))
}

fn read(fd: RawFd, into: Buffer) -> Option<Result<Output<OwnedFd>, Errno>> {
    // SAFETY: The buffer is valid for its length while an operation can use it.
    let read = unsafe { sys::receive(fd, into.as_ptr(), into.len()) };
    pending(read).map(|result| result.map(Output::Count))
}

/// Sends `bytes` from `sent` on, moving `sent`, until all are sent or the socket takes no more.
fn write_on(fd: RawFd, bytes: &[u8], flags: i32, sent: &mut usize) -> Option<Result<(), Errno>> {
    while *sent < bytes.len() {
        match pending(sys::send(fd, &bytes[*sent..], flags))? {
            Ok(count) => *sent += count,
            Err(error) => return Some(Err(error)),
        }
    }
    Some(Ok(()))
}

impl Epoll {
    pub(crate) fn new() -> Result<Self, Errno> {
        // SAFETY: `epoll_create1` has no preconditions.
        let fd = unsafe { libc::epoll_create1(libc::EPOLL_CLOEXEC) };
        if fd < 0 {
            return Err(sys::errno());
        }
        // SAFETY: The descriptor is new and nothing else owns it.
        let epoll = sys::above_standard(unsafe { OwnedFd::from_raw_fd(fd) })?;
        Ok(Self {
            epoll,
            watched: BTreeMap::new(),
            ops: Table::new(),
            helpers: None,
        })
    }

    fn add(&self, fd: RawFd, events: i32, token: u64) -> Result<(), Errno> {
        let mut event = libc::epoll_event {
            events: events.cast_unsigned(),
            u64: token,
        };
        // SAFETY: The event is live for the call.
        let added =
            unsafe { libc::epoll_ctl(self.epoll.as_raw_fd(), libc::EPOLL_CTL_ADD, fd, &mut event) };
        if added < 0 {
            return Err(sys::errno());
        }
        Ok(())
    }

    /// Keeps `work` as an operation of `on`, which is added to the watched set when it is not in
    /// it.
    fn keep(&mut self, on: Source, direction: Direction, work: Work) -> Step<OwnedFd> {
        if !self.watched.contains_key(&on.handle) {
            let events = libc::EPOLLIN | libc::EPOLLOUT | libc::EPOLLRDHUP | libc::EPOLLET;
            if let Err(error) = self.add(on.fd, events, on.handle.0.to_bits().cast_unsigned()) {
                return Step::Done(Err(error));
            }
        }
        let op = OpId(self.ops.insert(Op::Socket {
            on,
            direction,
            work,
        }));
        let slot = self.watched.entry(on.handle).or_default().slot(direction);
        assert!(slot.is_none(), "only the head of a queue has an operation");
        *slot = Some(op);
        Step::Pending(op)
    }

    /// Frees the operation's place in its socket's entry.
    fn end(&mut self, op: OpId) {
        if let Some(Op::Socket { on, direction, .. }) = self.ops.remove(op.0)
            && let Some(watch) = self.watched.get_mut(&on.handle)
        {
            *watch.slot(direction) = None;
        }
    }

    /// The helpers, made with the descriptor they report on.
    fn helpers(&mut self) -> Result<&Helpers, Errno> {
        if self.helpers.is_none() {
            // SAFETY: `eventfd` has no preconditions.
            let fd = unsafe { libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK) };
            if fd < 0 {
                return Err(sys::errno());
            }
            // SAFETY: The descriptor is new and nothing else owns it.
            let ready = sys::above_standard(unsafe { OwnedFd::from_raw_fd(fd) })?;
            self.add(ready.as_raw_fd(), libc::EPOLLIN, HELPERS)?;
            self.helpers = Some(Helpers::new(ready));
        }
        Ok(self.helpers.as_ref().expect("just made"))
    }

    /// Takes the events that are there.
    fn collect(&mut self, events: &mut Vec<Event>) {
        // SAFETY: All zeroes is an `epoll_event`.
        let mut ready: [libc::epoll_event; 64] = unsafe { mem::zeroed() };
        // SAFETY: The array holds as many entries as it is said to.
        let count = unsafe {
            libc::epoll_wait(
                self.epoll.as_raw_fd(),
                ready.as_mut_ptr(),
                i32::try_from(ready.len()).expect("a short array"),
                0,
            )
        };
        let count = taken(count, || std::io::Error::last_os_error().raw_os_error());
        for event in &ready[..count] {
            let (token, got) = (event.u64, event.events.cast_signed());
            if token == HELPERS {
                self.helpers_done(events);
                continue;
            }
            let handle = Handle(super::Key::from_bits(token.cast_signed()));
            let Some(watch) = self.watched.get(&handle) else {
                continue;
            };
            let both = libc::EPOLLHUP | libc::EPOLLERR;
            if got & (libc::EPOLLIN | libc::EPOLLRDHUP | both) != 0 {
                events.extend(watch.input.map(Event::Progress));
            }
            if got & (libc::EPOLLOUT | both) != 0 {
                events.extend(watch.output.map(Event::Progress));
            }
        }
    }

    fn helpers_done(&mut self, events: &mut Vec<Event>) {
        let helpers = self.helpers.as_ref().expect("their descriptor was added");
        let mut count = 0_u64;
        // SAFETY: An `eventfd` gives eight bytes. It is read before the list, so a job that ends
        // after the list is taken leaves it readable.
        let _ = unsafe {
            libc::read(
                helpers.ready_fd().as_raw_fd(),
                ptr::from_mut(&mut count).cast(),
                8,
            )
        };
        for op in helpers.take_done() {
            if let Some(Op::Job { over }) = self.ops.get_mut(op.0) {
                *over = true;
                events.push(Event::Progress(op));
            }
        }
    }
}

/// How many events a collection that does not wait took, from what `epoll_wait` returned. An
/// interrupted one took none, and is not tried again: the scheduler has a signal to see to, and
/// the events stay for the next collection.
fn taken(returned: i32, error: impl FnOnce() -> Option<i32>) -> usize {
    usize::try_from(returned).unwrap_or_else(|_| {
        assert_eq!(
            error(),
            Some(libc::EINTR),
            "epoll_wait on a live descriptor succeeds"
        );
        0
    })
}

impl Backend for Epoll {
    type Socket = OwnedFd;

    fn start(&mut self, on: Source, request: Request) -> Step<OwnedFd> {
        let (direction, work) = match request {
            Request::Accept => {
                if let Some(result) = accept(on.fd) {
                    return Step::Done(result);
                }
                (Direction::In, Work::Accept)
            }
            Request::Connect(address) => {
                if let Some(result) = pending(sys::connect(on.fd, address)) {
                    return Step::Done(result.map(|()| Output::Done));
                }
                (Direction::Out, Work::Connect)
            }
            Request::Read(into) => {
                if let Some(result) = read(on.fd, into) {
                    return Step::Done(result);
                }
                (Direction::In, Work::Read(into))
            }
            Request::Write(from) | Request::Urgent(from) => {
                let flags = if matches!(request, Request::Urgent(_)) {
                    libc::MSG_OOB
                } else {
                    0
                };
                let mut sent = 0;
                // SAFETY: The buffer is valid for its length, and the task that owns the array
                // is here, so nothing writes it.
                let bytes = unsafe { from.bytes(0) };
                if let Some(result) = write_on(on.fd, bytes, flags, &mut sent) {
                    return Step::Done(result.map(|()| Output::Count(bytes.len())));
                }
                let mut rest = Vec::new();
                if rest.try_reserve_exact(bytes.len() - sent).is_err() {
                    return Step::Done(Err(libc::ENOMEM));
                }
                rest.extend_from_slice(&bytes[sent..]);
                let work = Work::Write {
                    rest,
                    flags,
                    sent: 0,
                    total: bytes.len(),
                };
                (Direction::Out, work)
            }
        };
        self.keep(on, direction, work)
    }

    fn finish(&mut self, op: OpId) -> Option<Result<Output<OwnedFd>, Errno>> {
        let result = match self.ops.get_mut(op.0).expect("an operation under way") {
            Op::Job { over } => over.then_some(Ok(Output::Done)),
            Op::Socket { on, work, .. } => match work {
                Work::Accept => accept(on.fd),
                Work::Connect => {
                    sys::connect_result(on.fd).map(|result| result.map(|()| Output::Done))
                }
                Work::Read(into) => read(on.fd, *into),
                Work::Write {
                    rest,
                    flags,
                    sent,
                    total,
                } => write_on(on.fd, rest, *flags, sent)
                    .map(|result| result.map(|()| Output::Count(*total))),
            },
        };
        if result.is_some() {
            self.end(op);
        }
        result
    }

    fn cancel(&mut self, op: OpId) -> Cancel {
        self.end(op);
        Cancel::Now
    }

    fn submit(&mut self, job: Job<OwnedFd>) -> Result<OpId, Job<OwnedFd>> {
        if self.helpers().is_err() {
            return Err(job);
        }
        let op = OpId(self.ops.insert(Op::Job { over: false }));
        let helpers = self.helpers.as_ref().expect("just made");
        match helpers.submit(op, job) {
            Ok(()) => Ok(op),
            Err(job) => {
                self.ops.remove(op.0);
                Err(job)
            }
        }
    }

    fn forget(&mut self, on: Source) {
        if self.watched.remove(&on.handle).is_some() {
            // SAFETY: A deletion reads no event.
            let deleted = unsafe {
                libc::epoll_ctl(
                    self.epoll.as_raw_fd(),
                    libc::EPOLL_CTL_DEL,
                    on.fd,
                    ptr::null_mut(),
                )
            };
            assert_eq!(deleted, 0, "a watched descriptor is open");
        }
    }

    fn wait(&mut self, until: Option<Nanos>, events: &mut Vec<Event>) {
        if until.is_none_or(|until| until > Monotonic.now()) {
            // An `epoll` descriptor is readable while it has events (epoll(7)), so the wait that
            // every other wait of the runtime makes, which takes the signals atomically, serves.
            let mut source = [crate::waits::Source {
                fd: self.epoll.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            }];
            let signal = shutdown::wait_unless_signalled(&mut source, || {
                until.map(|until| {
                    let left = Duration::from_nanos(until.saturating_sub(Monotonic.now()));
                    shutdown::sleep_left(left, Duration::ZERO)
                })
            });
            events.extend(signal.map(|signal| Event::Signal(i32::from(signal))));
        }
        self.collect(events);
    }
}

#[cfg(all(test, not(miri)))]
mod tests {
    use std::{
        io::{Read as _, Write as _},
        net::{Ipv4Addr, TcpListener, TcpStream},
        os::fd::IntoRawFd as _,
        ptr::NonNull,
        sync::MutexGuard,
        thread,
    };

    use super::*;
    use crate::{gc::TEST_LOCK, poller::Key};

    /// A backend, and the lock that keeps other tests from leaving a signal pending.
    fn backend() -> (Epoll, MutexGuard<'static, ()>) {
        let lock = TEST_LOCK
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        (Epoll::new().expect("epoll"), lock)
    }

    fn source(slot: i64, fd: &impl AsRawFd) -> Source {
        Source {
            handle: Handle(Key::from_bits(slot)),
            fd: fd.as_raw_fd(),
        }
    }

    /// A connected pair: the end under test, which does not block, and its peer.
    fn pair() -> (TcpStream, TcpStream) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("a port");
        let peer = TcpStream::connect(listener.local_addr().expect("bound")).expect("connects");
        let (near, _) = listener.accept().expect("accepts");
        near.set_nonblocking(true).expect("a socket");
        (near, peer)
    }

    fn buffer(bytes: &mut [u8]) -> Buffer {
        let len = bytes.len();
        // SAFETY: Each test keeps the memory until its operation is over.
        unsafe { Buffer::new(NonNull::from(bytes).cast(), len) }
    }

    fn pending(step: Step<OwnedFd>) -> OpId {
        match step {
            Step::Pending(op) => op,
            Step::Done(result) => panic!("done at once: {result:?}"),
        }
    }

    /// Waits until `op` has a result. `events` keeps what was reported for other operations,
    /// since the system reports an edge once.
    fn complete(
        epoll: &mut Epoll,
        events: &mut Vec<Event>,
        op: OpId,
    ) -> Result<Output<OwnedFd>, Errno> {
        loop {
            if let Some(at) = events
                .iter()
                .position(|&event| event == Event::Progress(op))
            {
                events.remove(at);
                if let Some(result) = epoll.finish(op) {
                    return result;
                }
            } else {
                epoll.wait(None, events);
            }
        }
    }

    #[test]
    fn an_interrupted_collection_takes_no_events_and_is_not_repeated() {
        assert_eq!(taken(-1, || Some(libc::EINTR)), 0);
        assert_eq!(taken(3, || panic!("a success has no error")), 3);
    }

    #[test]
    fn a_read_that_found_nothing_is_told_of_the_data() {
        let (mut epoll, _lock) = backend();
        let (near, mut peer) = pair();
        let mut bytes = [0; 4];
        let on = source(1, &near);
        for round in 0..3 {
            let op = pending(epoll.start(on, Request::Read(buffer(&mut bytes))));
            // The data comes before the wait, so the edge is one the system has kept.
            peer.write_all(&[round]).expect("sends");
            let got = complete(&mut epoll, &mut Vec::new(), op);
            assert!(matches!(got, Ok(Output::Count(1))), "{got:?}");
            assert_eq!(bytes[0], round);
        }
        epoll.forget(on);
    }

    #[test]
    fn an_accept_and_a_connect_finish() {
        let (mut epoll, _lock) = backend();
        let mut events = Vec::new();
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("a port");
        listener.set_nonblocking(true).expect("a socket");
        let address = listener.local_addr().expect("bound");
        let listening = source(1, &listener);
        let accept = pending(epoll.start(listening, Request::Accept));
        let client = sys::socket(libc::AF_INET, libc::SOCK_NONBLOCK).expect("a socket");
        let connecting = source(2, &client);
        match epoll.start(connecting, Request::Connect(address)) {
            Step::Done(result) => assert!(matches!(result, Ok(Output::Done)), "{result:?}"),
            Step::Pending(op) => assert!(matches!(
                complete(&mut epoll, &mut events, op),
                Ok(Output::Done)
            )),
        }
        let accepted = complete(&mut epoll, &mut events, accept);
        assert!(matches!(accepted, Ok(Output::Accepted(..))), "{accepted:?}");
        epoll.forget(listening);
        epoll.forget(connecting);
    }

    #[test]
    fn a_write_sends_every_byte_from_a_copy() {
        let (mut epoll, _lock) = backend();
        let (near, mut peer) = pair();
        let mut bytes: Vec<u8> = (0..16 << 20).map(|at: u32| at.to_le_bytes()[0]).collect();
        let expected = bytes.clone();
        let on = source(1, &near);
        let op = pending(epoll.start(on, Request::Write(buffer(&mut bytes))));
        bytes.fill(0);
        let reader = thread::spawn(move || {
            let mut got = vec![0; 16 << 20];
            peer.read_exact(&mut got).expect("receives");
            got
        });
        let sent = complete(&mut epoll, &mut Vec::new(), op);
        assert!(matches!(sent, Ok(Output::Count(count)) if count == expected.len()));
        assert!(reader.join().expect("the reader") == expected);
        epoll.forget(on);
    }

    #[test]
    fn a_cancelled_read_hears_no_more() {
        let (mut epoll, _lock) = backend();
        let (near, mut peer) = pair();
        let mut bytes = [0; 4];
        let on = source(1, &near);
        let op = pending(epoll.start(on, Request::Read(buffer(&mut bytes))));
        assert_eq!(epoll.cancel(op), Cancel::Now);
        peer.write_all(b"x").expect("sends");
        let mut events = Vec::new();
        epoll.wait(Some(0), &mut events);
        assert_eq!(events, []);
        assert_eq!(bytes, [0; 4]);
        epoll.forget(on);
    }

    #[test]
    fn a_wait_ends_at_its_deadline() {
        let (mut epoll, _lock) = backend();
        let deadline = Monotonic.now() + 2_000_000;
        let mut events = Vec::new();
        epoll.wait(Some(deadline), &mut events);
        assert!(Monotonic.now() >= deadline);
        assert_eq!(events, []);
    }

    #[test]
    fn a_helper_closes_and_reports_it() {
        let (mut epoll, _lock) = backend();
        for _ in 0..3 {
            let (near, mut peer) = pair();
            // SAFETY: The descriptor comes from a socket that gives it up.
            let near = unsafe { OwnedFd::from_raw_fd(near.into_raw_fd()) };
            sys::set_linger(near.as_raw_fd(), Some(5)).expect("a socket");
            let op = epoll.submit(Job::Close(near)).expect("a thread");
            let got = complete(&mut epoll, &mut Vec::new(), op);
            assert!(matches!(got, Ok(Output::Done)), "{got:?}");
            let mut rest = Vec::new();
            peer.read_to_end(&mut rest).expect("the end of the stream");
            assert_eq!(rest, []);
        }
    }
}
