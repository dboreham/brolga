//! Threads that make the calls with nothing to watch. A helper runs no Java: it takes a [`Job`],
//! which owns all it touches, reports the operation and writes the descriptor the poller watches.
//! It has every signal blocked, so no handler runs on it, and it ends with the process.

use std::{
    collections::VecDeque,
    mem::MaybeUninit,
    os::fd::{AsRawFd, OwnedFd},
    ptr,
    sync::{Arc, Condvar, Mutex, MutexGuard},
};

use super::{Job, OpId};
use crate::net::sys;

/// Enough for a system call and the C library's name lookup.
const STACK: usize = 256 * 1024;

#[derive(Default)]
struct State {
    jobs: VecDeque<(OpId, Job<OwnedFd>)>,
    done: Vec<OpId>,
    /// How many threads wait for a job.
    idle: usize,
    /// Set when the backend is dropped, which ends the threads.
    ending: bool,
}

struct Shared {
    state: Mutex<State>,
    more: Condvar,
    /// An `eventfd`, written after each job.
    ready: OwnedFd,
}

impl Shared {
    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().expect("a helper does not panic")
    }
}

pub(crate) struct Helpers(Arc<Shared>);

impl Helpers {
    /// `ready` is an `eventfd` that the caller watches.
    pub(crate) fn new(ready: OwnedFd) -> Self {
        // Here no helper has started, and `setlocale` may not run beside one.
        crate::stdio::locale_codeset();
        Self(Arc::new(Shared {
            state: Mutex::default(),
            more: Condvar::new(),
            ready,
        }))
    }

    pub(crate) fn ready_fd(&self) -> &OwnedFd {
        &self.0.ready
    }

    /// Gives `job` to an idle thread, or to a new one. A job never waits for another to end,
    /// which could be waiting for it.
    pub(crate) fn submit(&self, op: OpId, job: Job<OwnedFd>) -> Result<(), Job<OwnedFd>> {
        let mut state = self.0.state();
        if state.idle <= state.jobs.len() && !start_thread(&self.0) {
            return Err(job);
        }
        state.jobs.push_back((op, job));
        self.0.more.notify_one();
        Ok(())
    }

    /// The operations whose jobs have ended since the last call.
    pub(crate) fn take_done(&self) -> Vec<OpId> {
        std::mem::take(&mut self.0.state().done)
    }
}

impl Drop for Helpers {
    fn drop(&mut self) {
        self.0.state().ending = true;
        self.0.more.notify_all();
    }
}

/// Starts a detached thread that works for `shared`, or returns false when the system refuses it.
fn start_thread(shared: &Arc<Shared>) -> bool {
    let argument = Arc::into_raw(Arc::clone(shared));
    let mut all = MaybeUninit::<libc::sigset_t>::uninit();
    let mut before = MaybeUninit::<libc::sigset_t>::uninit();
    let mut attributes = MaybeUninit::<libc::pthread_attr_t>::uninit();
    let mut thread: libc::pthread_t = 0;
    // SAFETY: Every pointer is to a live local. `sigfillset` initializes `all`,
    // `pthread_sigmask` initializes `before`, and `pthread_attr_init` initializes `attributes`.
    // The thread owns the reference `argument` counts.
    let made = unsafe {
        assert_eq!(libc::sigfillset(all.as_mut_ptr()), 0);
        // The thread takes its maker's mask.
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, all.as_ptr(), before.as_mut_ptr()),
            0
        );
        assert_eq!(libc::pthread_attr_init(attributes.as_mut_ptr()), 0);
        assert_eq!(
            libc::pthread_attr_setstacksize(attributes.as_mut_ptr(), STACK),
            0
        );
        assert_eq!(
            libc::pthread_attr_setdetachstate(
                attributes.as_mut_ptr(),
                libc::PTHREAD_CREATE_DETACHED
            ),
            0
        );
        let made = libc::pthread_create(
            &mut thread,
            attributes.as_ptr(),
            work,
            argument.cast_mut().cast(),
        );
        assert_eq!(libc::pthread_attr_destroy(attributes.as_mut_ptr()), 0);
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, before.as_ptr(), ptr::null_mut()),
            0
        );
        made
    };
    if made != 0 {
        // SAFETY: No thread took the reference.
        drop(unsafe { Arc::from_raw(argument) });
    }
    made == 0
}

extern "C" fn work(shared: *mut libc::c_void) -> *mut libc::c_void {
    // SAFETY: `start_thread` gives each thread one counted reference.
    let shared = unsafe { Arc::from_raw(shared.cast_const().cast::<Shared>()) };
    let mut state = shared.state();
    loop {
        let Some((op, job)) = state.jobs.pop_front() else {
            if state.ending {
                return ptr::null_mut();
            }
            state.idle += 1;
            state = shared.more.wait(state).expect("a helper does not panic");
            state.idle -= 1;
            continue;
        };
        drop(state);
        run(job);
        state = shared.state();
        state.done.push(op);
        let one = 1_u64;
        // SAFETY: An `eventfd` takes eight bytes. The write fails only when the count would
        // overflow, and then the descriptor is readable already.
        let _ = unsafe { libc::write(shared.ready.as_raw_fd(), (&raw const one).cast(), 8) };
    }
}

pub(super) fn run(job: Job<OwnedFd>) {
    match job {
        // With a linger time set, `close` returns once the peer has the data or the time is up.
        Job::Close(socket) => {
            sys::shut_down_output(socket.as_raw_fd());
            drop(socket);
        }
        Job::Run(work) => (work.0)(),
    }
}
