//! Monitors: the header word, inflated records, entry queues and wait sets.
//!
//! Each object's `GcHeader` has one 32-bit word that holds its lock and its identity hash. Every
//! program uses this encoding, whether or not it can start a task.
//!
//! | Word | Meaning |
//! | --- | --- |
//! | `0` | Unlocked, not hashed, no record |
//! | bit 0 clear, nonzero | Thin lock: bits 8 to 31 hold the owner's task id, bits 1 to 7 the count |
//! | bit 0 set, bit 31 clear | Inflated: bits 1 to 30 index the monitor table |
//! | bit 0 set, bit 31 set | Hashed and unlocked: bits 1 to 30 hold the identity hash, never 0 |
//!
//! A lock inflates on contention, on `wait`, when its count would pass 127, when a hashed object
//! is locked, and when a thin-locked object is hashed. The record then keeps the hash. A thin
//! word never has waiters, so `notify` on one needs no record. A record deflates at the exit that
//! leaves it with no owner, no entrant and no waiter, writing back the hash if it has one, so a
//! record exists only while a task holds the object or waits on it.
//!
//! The final exit hands the monitor straight to the head of the entry queue, which runs later
//! and does not enter again. `notify` moves the head of the wait set to the tail of the entry
//! queue, and `notifyAll` moves the whole set in order.

use super::{
    Block, Clock, ListId, Outcome, Scheduler, State, TaskRef, Timeout, WaitFor, Wake, list::List,
};

/// The highest count a thin lock holds.
pub const THIN_MAX: u32 = 127;

/// Where a thin word's count starts, so one level adds `1 << THIN_COUNT_SHIFT` to the word.
pub const THIN_COUNT_SHIFT: u32 = 1;

/// One past the highest monitor index an inflated word encodes.
pub(super) const INDEX_LIMIT: u32 = 1 << 30;

/// One past the highest identity hash a word encodes.
pub(crate) const HASH_LIMIT: u32 = 1 << 30;

const INFLATED: u32 = 1;
const HASHED: u32 = 1 << 31;
const COUNT_MASK: u32 = THIN_MAX << THIN_COUNT_SHIFT;
const OWNER_SHIFT: u32 = 8;

/// An object, as the scheduler names it: its address. `Debug` prints no address, so a failed
/// scheduler check cannot show a privileged program's caller where its heap is.
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
#[cfg_attr(test, derive(Hash))]
pub(crate) struct ObjRef(pub(crate) usize);

impl std::fmt::Debug for ObjRef {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("ObjRef")
    }
}

/// The running task does not hold the monitor: `IllegalMonitorStateException`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct NotOwner;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum LockWord {
    Unlocked,
    Thin {
        owner: u32,
        count: u32,
    },
    Inflated(u32),
    /// Unlocked, with an identity hash.
    Hashed(u32),
}

impl LockWord {
    pub(crate) fn decode(word: u32) -> Self {
        if word == 0 {
            LockWord::Unlocked
        } else if word & INFLATED != 0 && word & HASHED != 0 {
            let hash = (word & !HASHED) >> 1;
            assert_ne!(hash, 0, "a hashed word {word:#x} has a hash");
            LockWord::Hashed(hash)
        } else if word & INFLATED != 0 {
            LockWord::Inflated(word >> 1)
        } else {
            let count = (word & COUNT_MASK) >> THIN_COUNT_SHIFT;
            assert_ne!(count, 0, "a thin lock word {word:#x} has a count");
            LockWord::Thin {
                owner: word >> OWNER_SHIFT,
                count,
            }
        }
    }

    pub(crate) fn encode(self) -> u32 {
        match self {
            LockWord::Unlocked => 0,
            LockWord::Thin { owner, count } => {
                assert!(owner < 1 << super::ID_BITS && (1..=THIN_MAX).contains(&count));
                owner << OWNER_SHIFT | count << THIN_COUNT_SHIFT
            }
            LockWord::Inflated(index) => {
                assert!(index < INDEX_LIMIT);
                index << 1 | INFLATED
            }
            LockWord::Hashed(hash) => {
                assert!((1..HASH_LIMIT).contains(&hash));
                HASHED | hash << 1 | INFLATED
            }
        }
    }

    /// Whether the word is a thin or inflated lock. The sweep checks that no dead object's is.
    pub(crate) fn is_lock(word: u32) -> bool {
        word != 0 && (word & INFLATED == 0 || word & HASHED == 0)
    }

    /// Whether the word is a thin lock. Branch-free, for the collector's marking.
    #[inline(always)]
    pub(crate) fn is_thin(word: u32) -> bool {
        (word != 0) & (word & INFLATED == 0)
    }

    /// The word of an unlocked object with identity hash `hash`, 0 for none.
    fn unlocked(hash: u32) -> u32 {
        if hash == 0 {
            0
        } else {
            LockWord::Hashed(hash).encode()
        }
    }
}

/// The thin word of task `id` holding a lock once. Compiled code's inline paths store it, and
/// subtract it from a word to find the levels this task holds above one.
pub(crate) const fn tag_of(id: u32) -> u32 {
    id << OWNER_SHIFT | 1 << THIN_COUNT_SHIFT
}

/// The identity hash an unlocked `word` holds, assigned from `next` when it has none. `None` for
/// a lock word, whose hash lives in its record (`Scheduler::identity_hash`).
#[inline]
pub(crate) fn unlocked_hash(word: &mut u32, next: impl FnOnce() -> u32) -> Option<u32> {
    // A word is hashed exactly when bits 31 and 0 are both set, so the common case is one test.
    if *word & (HASHED | INFLATED) == HASHED | INFLATED {
        let hash = (*word & !HASHED) >> 1;
        if hash == 0 {
            hashed_word_without_hash();
        }
        return Some(hash);
    }
    if *word == 0 {
        let hash = next();
        *word = LockWord::Hashed(hash).encode();
        return Some(hash);
    }
    None
}

/// Kept out of line, so the hash read spills nothing for a message it never prints.
#[cold]
#[inline(never)]
fn hashed_word_without_hash() -> ! {
    panic!("a hashed word has a hash");
}

/// An inflated monitor.
#[cfg_attr(test, derive(Clone, Hash))]
pub(super) struct Monitor {
    pub(super) obj: ObjRef,
    /// The object's identity hash, 0 until it is asked for. Deflation writes it back.
    pub(super) hash: u32,
    pub(super) owner: Option<TaskRef>,
    pub(super) count: u32,
    /// The owner holds the monitor by a grant and has not run since.
    pub(super) grant: bool,
    pub(super) entry: List,
    pub(super) waiters: List,
}

/// How the running task holds a monitor.
enum Held {
    Thin(u32),
    Inflated(u32),
}

impl<C: Clock> Scheduler<C> {
    /// Enters the monitor of `obj`, whose lock word is `word`.
    pub(crate) fn monitor_enter(&mut self, obj: ObjRef, word: &mut u32) -> Outcome {
        let me = self.me();
        let monitor = match LockWord::decode(*word) {
            LockWord::Unlocked => {
                *word = LockWord::Thin {
                    owner: me,
                    count: 1,
                }
                .encode();
                self.tasks[me].thin_locks += 1;
                return Outcome::Done(Wake::Granted);
            }
            LockWord::Thin { owner, count } if owner == me => {
                if count < THIN_MAX {
                    *word = LockWord::Thin {
                        owner,
                        count: count + 1,
                    }
                    .encode();
                } else {
                    self.inflate(obj, word, me, count + 1);
                }
                return Outcome::Done(Wake::Granted);
            }
            LockWord::Thin { owner, count } => self.inflate(obj, word, owner, count),
            LockWord::Inflated(monitor) => self.record(monitor, obj),
            LockWord::Hashed(hash) => {
                let me_ref = self.task_ref(me);
                self.new_record(obj, word, hash, Some(me_ref), 1);
                self.tasks[me].owned_monitors += 1;
                return Outcome::Done(Wake::Granted);
            }
        };
        let me_ref = self.task_ref(me);
        let rec = &mut self.monitors[monitor];
        match rec.owner {
            Some(owner) if owner.id == me => {
                rec.count = rec
                    .count
                    .checked_add(1)
                    .expect("a stack overflows before a monitor's count does");
                Outcome::Done(Wake::Granted)
            }
            None => {
                assert!(rec.entry.is_empty(), "an unowned monitor has no entrant");
                rec.owner = Some(me_ref);
                rec.count = 1;
                self.tasks[me].owned_monitors += 1;
                Outcome::Done(Wake::Granted)
            }
            Some(_) => {
                rec.entry
                    .push_back(ListId::Entry(monitor), &mut self.tasks, me);
                let block = Block::Enter {
                    monitor,
                    saved: 1,
                    cause: Wake::Granted,
                };
                self.block(me, block, Timeout::Never)
            }
        }
    }

    /// Exits the monitor of `obj` once.
    pub(crate) fn monitor_exit(&mut self, obj: ObjRef, word: &mut u32) -> Result<(), NotOwner> {
        let me = self.me();
        match self.held(obj, *word, me)? {
            Held::Thin(1) => {
                *word = 0;
                let task = &mut self.tasks[me];
                task.thin_locks = task
                    .thin_locks
                    .checked_sub(1)
                    .expect("every thin lock is counted, whichever path took it");
            }
            Held::Thin(count) => {
                *word = LockWord::Thin {
                    owner: me,
                    count: count - 1,
                }
                .encode();
            }
            Held::Inflated(monitor) => {
                let rec = &mut self.monitors[monitor];
                rec.count -= 1;
                if rec.count == 0 {
                    self.release(monitor, me, word);
                }
            }
        }
        Ok(())
    }

    /// `Object.wait`: checks ownership, then a pending interrupt, then releases every level of
    /// the monitor and blocks. The task takes the monitor back at the same count before it
    /// reads its wake.
    pub(crate) fn wait(
        &mut self,
        obj: ObjRef,
        word: &mut u32,
        timeout: Timeout,
        purpose: WaitFor,
    ) -> Result<Outcome, NotOwner> {
        let me = self.me();
        let held = self.held(obj, *word, me)?;
        if std::mem::take(&mut self.tasks[me].interrupted) {
            return Ok(Outcome::Done(Wake::Interrupted));
        }
        let monitor = match held {
            Held::Thin(count) => self.inflate(obj, word, me, count),
            Held::Inflated(monitor) => monitor,
        };
        let rec = &mut self.monitors[monitor];
        let saved = rec.count;
        rec.waiters
            .push_back(ListId::WaitSet(monitor), &mut self.tasks, me);
        let block = Block::Wait {
            monitor,
            saved,
            purpose,
        };
        let blocked = self.block(me, block, timeout);
        self.release(monitor, me, word);
        Ok(blocked)
    }

    /// `Object.notify`: moves the longest waiter, if any, to the entry queue.
    pub(crate) fn notify(&mut self, obj: ObjRef, word: u32) -> Result<(), NotOwner> {
        let me = self.me();
        if let Held::Inflated(monitor) = self.held(obj, word, me)?
            && let Some(waiter) = self.monitors[monitor].waiters.head()
        {
            self.commit(waiter, Wake::Notified);
        }
        Ok(())
    }

    /// `Object.notifyAll`: moves every waiter to the entry queue, in the order they waited.
    pub(crate) fn notify_all(&mut self, obj: ObjRef, word: u32) -> Result<(), NotOwner> {
        let me = self.me();
        if let Held::Inflated(monitor) = self.held(obj, word, me)? {
            while let Some(waiter) = self.monitors[monitor].waiters.head() {
                self.commit(waiter, Wake::Notified);
            }
        }
        Ok(())
    }

    /// `Thread.holdsLock`.
    pub(crate) fn holds_lock(&self, obj: ObjRef, word: u32) -> bool {
        self.held(obj, word, self.running().id).is_ok()
    }

    fn held(&self, obj: ObjRef, word: u32, me: u32) -> Result<Held, NotOwner> {
        match LockWord::decode(word) {
            LockWord::Thin { owner, count } if owner == me => Ok(Held::Thin(count)),
            LockWord::Inflated(monitor) => {
                let rec = self.record(monitor, obj);
                if self.monitors[rec].owner.is_some_and(|owner| owner.id == me) {
                    Ok(Held::Inflated(rec))
                } else {
                    Err(NotOwner)
                }
            }
            LockWord::Unlocked | LockWord::Thin { .. } | LockWord::Hashed(_) => Err(NotOwner),
        }
    }

    /// The record an inflated word names, which belongs to `obj`.
    fn record(&self, monitor: u32, obj: ObjRef) -> u32 {
        assert_eq!(
            self.monitors[monitor].obj, obj,
            "an inflated word names its object's record"
        );
        monitor
    }

    /// `System.identityHashCode` of `obj`, whose word is a lock: the record's hash, taken from
    /// `next` on the first request. A thin lock inflates first, because a thin word has no room
    /// for the hash. The collector hashes an unlocked word itself.
    pub(crate) fn identity_hash(
        &mut self,
        obj: ObjRef,
        word: &mut u32,
        next: impl FnOnce() -> u32,
    ) -> u32 {
        let monitor = match LockWord::decode(*word) {
            LockWord::Thin { owner, count } => self.inflate(obj, word, owner, count),
            LockWord::Inflated(monitor) => self.record(monitor, obj),
            other => panic!("the collector hashes an unlocked word itself, not {other:?}"),
        };
        let rec = &mut self.monitors[monitor];
        if rec.hash == 0 {
            rec.hash = next();
        }
        rec.hash
    }

    /// Moves the thin lock in `word`, held `count` times by task `owner`, into a new record.
    fn inflate(&mut self, obj: ObjRef, word: &mut u32, owner: u32, count: u32) -> u32 {
        let owner_ref = self.task_ref(owner);
        let monitor = self.new_record(obj, word, 0, Some(owner_ref), count);
        let task = &mut self.tasks[owner];
        task.thin_locks = task
            .thin_locks
            .checked_sub(1)
            .expect("every thin lock is counted, whichever path took it");
        task.owned_monitors += 1;
        monitor
    }

    /// Puts a record for `obj` in the table and points `word` at it.
    ///
    /// Each record belongs to a distinct object that some task owns or waits on, and one frame
    /// can own several. So the table fills only when 2^30 objects are locked or waited on at
    /// once, which takes at least 16 GiB of 16-byte objects. That is a fatal limit of the
    /// runtime, not a case it recovers from.
    fn new_record(
        &mut self,
        obj: ObjRef,
        word: &mut u32,
        hash: u32,
        owner: Option<TaskRef>,
        count: u32,
    ) -> u32 {
        let monitor = self
            .monitors
            .insert(Monitor {
                obj,
                hash,
                owner,
                count,
                grant: false,
                entry: List::default(),
                waiters: List::default(),
            })
            .expect("at most 2^30 objects are locked or waited on at once");
        *word = LockWord::Inflated(monitor).encode();
        monitor
    }

    /// The running task `me` gives up every level of `monitor`: to the entry queue's head if
    /// there is one, or to no one. A record left with no waiter deflates.
    fn release(&mut self, monitor: u32, me: u32, word: &mut u32) {
        let rec = &mut self.monitors[monitor];
        assert_eq!(rec.owner.map(|owner| owner.id), Some(me));
        rec.owner = None;
        rec.count = 0;
        self.tasks[me].owned_monitors -= 1;
        if let Some(next) = rec.entry.pop_front(ListId::Entry(monitor), &mut self.tasks) {
            let State::Blocked(Block::Enter { saved, cause, .. }) = self.tasks[next].state else {
                panic!("task {next} in an entry queue contends");
            };
            self.grant(monitor, next, saved, cause);
        } else if rec.waiters.is_empty() {
            *word = LockWord::unlocked(rec.hash);
            self.monitors.remove(monitor);
        }
    }

    /// Task `id`, which is not running, takes `monitor` at once if it is free, or joins its
    /// entry queue.
    pub(super) fn contend(&mut self, monitor: u32, id: u32, saved: u32, cause: Wake) {
        let rec = &mut self.monitors[monitor];
        if rec.owner.is_none() {
            self.grant(monitor, id, saved, cause);
        } else {
            rec.entry
                .push_back(ListId::Entry(monitor), &mut self.tasks, id);
            self.tasks[id].state = State::Blocked(Block::Enter {
                monitor,
                saved,
                cause,
            });
        }
    }

    /// Installs task `id` as the owner of `monitor` at `saved` levels and makes it ready. Only a
    /// waiter carries `Interrupted` here, and reading it clears the status.
    fn grant(&mut self, monitor: u32, id: u32, saved: u32, cause: Wake) {
        let owner = self.task_ref(id);
        let rec = &mut self.monitors[monitor];
        assert!(rec.owner.is_none() && !rec.grant, "a monitor has one owner");
        rec.owner = Some(owner);
        rec.count = saved;
        rec.grant = true;
        let task = &mut self.tasks[id];
        assert_eq!(
            task.timer, None,
            "a task's timer is cancelled before it is granted"
        );
        task.owned_monitors += 1;
        task.state = State::Granted(monitor);
        task.wake = Some(cause);
        task.clear_interrupt = cause == Wake::Interrupted;
        self.ready.push_back(ListId::Ready, &mut self.tasks, id);
    }
}

#[cfg(test)]
mod tests {
    use super::{HASH_LIMIT, INDEX_LIMIT, LockWord, NotOwner, THIN_MAX};
    use crate::sched::{
        Next, ObjRef, Outcome, TaskRef, Timeout, WaitFor, Waiting, Wake, harness::Harness,
        slab::Slab,
    };

    /// How many times `task` holds `obj`, read from the word or its record.
    fn depth(h: &Harness, obj: usize, task: TaskRef) -> u32 {
        match LockWord::decode(h.word(obj)) {
            LockWord::Thin { owner, count } if owner == task.id() => count,
            LockWord::Inflated(index) if h.s.monitors[index].owner == Some(task) => {
                h.s.monitors[index].count
            }
            _ => 0,
        }
    }

    #[test]
    fn lock_words_round_trip() {
        let words = [
            LockWord::Unlocked,
            LockWord::Thin { owner: 0, count: 1 },
            LockWord::Thin {
                owner: (1 << 24) - 1,
                count: THIN_MAX,
            },
            LockWord::Inflated(0),
            LockWord::Inflated(INDEX_LIMIT - 1),
            LockWord::Hashed(1),
            LockWord::Hashed(HASH_LIMIT - 1),
        ];
        for word in words {
            assert_eq!(LockWord::decode(word.encode()), word);
            let lock = matches!(word, LockWord::Thin { .. } | LockWord::Inflated(_));
            assert_eq!(LockWord::is_lock(word.encode()), lock, "{word:?}");
        }
        assert_eq!(LockWord::Thin { owner: 5, count: 1 }.encode(), 5 << 8 | 2);
        assert_eq!(LockWord::Inflated(INDEX_LIMIT - 1).encode(), 0x7fff_ffff);
        assert_eq!(LockWord::Hashed(1).encode(), 0x8000_0003);
        assert_eq!(LockWord::Hashed(HASH_LIMIT - 1).encode(), u32::MAX);
    }

    #[test]
    fn a_tag_is_its_tasks_thin_word_held_once() {
        for id in [0, 1, (1 << 24) - 1] {
            assert_eq!(
                LockWord::decode(super::tag_of(id)),
                LockWord::Thin {
                    owner: id,
                    count: 1
                }
            );
        }
    }

    #[test]
    #[should_panic(expected = "has a hash")]
    fn a_hashed_word_without_a_hash_is_refused() {
        let _ = LockWord::decode(0x8000_0001);
    }

    #[test]
    #[should_panic(expected = "assertion failed")]
    fn an_index_past_the_limit_is_refused() {
        let _ = LockWord::Inflated(INDEX_LIMIT).encode();
    }

    #[test]
    #[should_panic(expected = "assertion failed")]
    fn a_hash_past_the_limit_is_refused() {
        let _ = LockWord::Hashed(HASH_LIMIT).encode();
    }

    /// The record of the object `obj` names, which must be inflated.
    fn record(h: &Harness, obj: usize) -> &super::Monitor {
        match LockWord::decode(h.word(obj)) {
            LockWord::Inflated(index) => &h.s.monitors[index],
            other => panic!("object {obj} is {other:?}"),
        }
    }

    #[test]
    fn an_unlocked_object_keeps_its_hash_in_the_word() {
        let mut h = Harness::new();
        let (o, p) = (h.object(), h.object());
        assert_eq!((h.hash(o), h.hash(p), h.hash(o)), (1, 2, 1));
        assert_eq!(LockWord::decode(h.word(o)), LockWord::Hashed(1));
        assert_eq!(h.s.monitors.live(), 0);
    }

    #[test]
    fn hashing_a_thin_locked_object_inflates_and_deflation_writes_the_hash_back() {
        let mut h = Harness::new();
        let o = h.object();
        h.inline_enter(o);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        let hash = h.hash(o);
        assert_eq!((record(&h, o).hash, record(&h, o).count), (hash, 2));
        assert_eq!(h.hash(o), hash);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(LockWord::decode(h.word(o)), LockWord::Hashed(hash));
        assert_eq!(h.s.monitors.live(), 0);
        assert_eq!(h.hash(o), hash);
        h.terminate();
    }

    #[test]
    fn locking_a_hashed_object_inflates_and_keeps_the_hash() {
        let mut h = Harness::new();
        let o = h.object();
        let hash = h.hash(o);
        for _ in 0..THIN_MAX + 2 {
            assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
            assert_eq!(record(&h, o).hash, hash);
        }
        assert_eq!(h.hash(o), hash);
        for _ in 0..THIN_MAX + 2 {
            assert!(h.holds(o));
            assert_eq!(h.exit(o), Ok(()));
        }
        assert_eq!(LockWord::decode(h.word(o)), LockWord::Hashed(hash));
        assert_eq!(h.exit(o), Err(NotOwner));
        assert_eq!(h.notify(o), Err(NotOwner));
        assert!(!h.holds(o));
        h.terminate();
    }

    #[test]
    fn a_hash_survives_hand_off_wait_and_notify() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let b = h.spawn();
        let hash = h.hash(o);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        h.run(b);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(main);
        assert_eq!(h.wait(o, Timeout::Never), Ok(Outcome::Blocked));
        h.resume(b, Wake::Granted);
        assert_eq!(h.hash(o), hash);
        assert_eq!(h.notify(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.resume(main, Wake::Notified);
        assert_eq!(record(&h, o).hash, hash);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(LockWord::decode(h.word(o)), LockWord::Hashed(hash));
        assert_eq!(h.hash(o), hash);
        h.terminate();
    }

    #[test]
    fn hashing_another_tasks_thin_lock_moves_its_count_into_the_record() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let b = h.spawn();
        h.inline_enter(o);
        assert!(h.yield_now());
        h.run(b);
        let hash = h.hash(o);
        assert_eq!(record(&h, o).owner, Some(main));
        assert_eq!(h.s.tasks[main.id()].thin_locks, 0);
        h.terminate();
        h.run(main);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(LockWord::decode(h.word(o)), LockWord::Hashed(hash));
        h.terminate();
    }

    #[test]
    fn recursion_stays_thin_to_127_and_inflates_at_128() {
        for levels in [1, 2, 127, 128] {
            let mut h = Harness::new();
            let main = h.me();
            let o = h.object();
            for _ in 0..levels {
                assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
            }
            assert_eq!(depth(&h, o, main), levels);
            let thin = matches!(LockWord::decode(h.word(o)), LockWord::Thin { .. });
            assert_eq!(thin, levels <= THIN_MAX, "{levels} levels");
            for _ in 0..levels {
                assert!(h.holds(o));
                assert_eq!(h.exit(o), Ok(()));
            }
            assert_eq!(h.word(o), 0, "{levels} levels end unlocked");
            assert_eq!(h.s.monitors.live(), 0, "the record deflated");
            assert_eq!(h.exit(o), Err(NotOwner));
        }
    }

    #[test]
    fn wait_at_depth_128_releases_every_level_and_takes_them_back() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let a = h.spawn();
        for _ in 0..128 {
            assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        }
        assert_eq!(h.wait(o, Timeout::At(10)), Ok(Outcome::Blocked));
        h.run(a);
        assert_eq!(
            h.enter(o),
            Outcome::Done(Wake::Granted),
            "main released every level"
        );
        assert_eq!(depth(&h, o, a), 1);
        assert_eq!(h.exit(o), Ok(()));
        assert_ne!(h.word(o), 0, "the record stays while main waits");
        h.terminate();
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(depth(&h, o, main), 128);
        for _ in 0..128 {
            assert_eq!(h.exit(o), Ok(()));
        }
        assert_eq!(h.word(o), 0);
    }

    #[test]
    fn an_exit_by_a_task_that_does_not_hold_the_monitor_is_refused() {
        let mut h = Harness::new();
        let o = h.object();
        let a = h.spawn();
        assert_eq!(h.exit(o), Err(NotOwner), "unlocked");
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.exit(o), Err(NotOwner), "thin, held by main");
        assert_eq!(h.notify(o), Err(NotOwner));
        assert_eq!(h.wait(o, Timeout::Never), Err(NotOwner));
        assert!(!h.holds(o));
        assert_eq!(h.enter(o), Outcome::Blocked);
        let main = h.s.main();
        h.run(main);
        assert!(!h.yield_now(), "a contends, so no other task is ready");
        let b = h.spawn();
        assert!(h.yield_now());
        h.run(b);
        assert_eq!(h.exit(o), Err(NotOwner), "inflated, held by main");
        assert_eq!(h.notify_all(o), Err(NotOwner));
    }

    #[test]
    fn a_holder_that_parks_keeps_the_monitor_and_its_entrant_waits() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let a = h.spawn();
        let b = h.spawn();
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.park(Timeout::Never), Outcome::Blocked);
        h.run(a);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(b);
        h.unpark(main);
        h.terminate();
        h.resume(main, Wake::Unparked);
        assert!(h.holds(o));
        assert_eq!(h.exit(o), Ok(()));
        assert_ne!(h.word(o), 0, "the word never reads 0 during a hand-off");
        assert_eq!(depth(&h, o, a), 1, "a owns the monitor before it runs");
        assert!(h.yield_now());
        h.resume(a, Wake::Granted);
        assert!(h.holds(o));
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.word(o), 0);
    }

    #[test]
    fn an_interrupted_entrant_keeps_contending_and_keeps_the_status() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let a = h.spawn();
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(main);
        h.interrupt(a);
        h.unpark(a);
        assert!(!h.yield_now(), "a still contends");
        assert_eq!(
            h.s.waits(),
            [(
                a,
                Waiting::Enter {
                    obj: ObjRef(o),
                    holder: main
                }
            )]
        );
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(a, Wake::Granted);
        assert!(h.s.is_interrupted(a));
        assert_eq!(h.park(Timeout::Never), Outcome::Done(Wake::Unparked));
    }

    #[test]
    fn a_released_monitor_goes_to_its_entrant_and_not_to_a_barging_task() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let a = h.spawn();
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        h.run(a);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(main);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(
            h.enter(o),
            Outcome::Blocked,
            "a holds the monitor by its grant"
        );
        h.resume(a, Wake::Granted);
        assert_eq!(depth(&h, o, a), 1, "a resumed grantee does not enter again");
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(main, Wake::Granted);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.word(o), 0);
    }

    #[test]
    fn entry_queues_and_wait_sets_are_fifo_per_monitor() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let p = h.object();
        let tasks: Vec<_> = (0..4).map(|_| h.spawn()).collect();
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.enter(p), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        for (i, &t) in tasks.iter().enumerate() {
            h.run(t);
            assert_eq!(h.enter([o, p][i % 2]), Outcome::Blocked);
        }
        h.run(main);
        assert_eq!(h.exit(p), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(tasks[1], Wake::Granted);
        assert_eq!(h.wait(p, Timeout::Never), Ok(Outcome::Blocked));
        h.resume(tasks[0], Wake::Granted);
        assert_eq!(h.wait(o, Timeout::Never), Ok(Outcome::Blocked));
        h.run(main);
        assert!(h.yield_now());
        h.resume(tasks[3], Wake::Granted);
        assert_eq!(h.wait(p, Timeout::Never), Ok(Outcome::Blocked));
        h.resume(tasks[2], Wake::Granted);
        assert_eq!(h.wait(o, Timeout::Never), Ok(Outcome::Blocked));
        h.run(main);
        assert_eq!(h.enter(p), Outcome::Done(Wake::Granted));
        assert_eq!(h.notify(p), Ok(()));
        assert_eq!(h.notify(p), Ok(()));
        assert_eq!(h.exit(p), Ok(()));
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.notify_all(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(tasks[1], Wake::Notified);
        assert_eq!(h.exit(p), Ok(()));
        h.terminate();
        h.resume(tasks[0], Wake::Notified);
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.run(main);
        assert!(h.yield_now());
        h.resume(tasks[3], Wake::Notified);
        assert_eq!(h.exit(p), Ok(()));
        h.terminate();
        h.resume(tasks[2], Wake::Notified);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!((h.word(o), h.word(p)), (0, 0));
    }

    #[test]
    fn notify_with_no_waiter_needs_ownership_and_leaves_a_thin_lock_thin() {
        let mut h = Harness::new();
        let o = h.object();
        assert_eq!(h.notify(o), Err(NotOwner));
        assert_eq!(h.notify_all(o), Err(NotOwner));
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        let thin = h.word(o);
        assert_eq!(h.notify(o), Ok(()));
        assert_eq!(h.notify_all(o), Ok(()));
        assert_eq!(h.word(o), thin);
    }

    #[test]
    fn notify_all_wakes_only_the_waiters_present_and_not_a_later_arrival() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let w1 = h.spawn();
        let w2 = h.spawn();
        let late = h.spawn();
        assert!(h.yield_now());
        for w in [w1, w2] {
            h.run(w);
            assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
            assert_eq!(h.wait(o, Timeout::Never), Ok(Outcome::Blocked));
        }
        h.run(late);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert!(h.yield_now());
        h.run(main);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(late);
        assert_eq!(h.notify_all(o), Ok(()));
        assert_eq!(h.wait(o, Timeout::Never), Ok(Outcome::Blocked));
        h.resume(main, Wake::Granted);
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(w1, Wake::Notified);
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.run(main);
        assert!(h.yield_now());
        h.resume(w2, Wake::Notified);
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.run(main);
        assert!(!h.yield_now());
        assert_eq!(h.s.waits(), [(late, Waiting::Wait(ObjRef(o)))]);
    }

    #[test]
    fn an_ownerless_record_lets_a_timed_out_waiter_take_the_monitor_at_once() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let w = h.spawn();
        assert!(h.yield_now());
        h.run(w);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.wait(o, Timeout::At(10)), Ok(Outcome::Blocked));
        h.run(main);
        assert_eq!(h.sleep(5), Outcome::Blocked);
        assert_eq!(h.next(), Next::Idle(Some(5)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(
            depth(&h, o, w),
            2,
            "w took the free monitor when its wait timed out"
        );
        assert_eq!(h.enter(o), Outcome::Blocked, "main finds w's grant");
        h.resume(w, Wake::TimedOut);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.resume(main, Wake::Granted);
    }

    /// Starts `n` waiters on `o`, the first with `first_timeout`, and returns to main.
    fn waiters(h: &mut Harness, o: usize, n: usize, first_timeout: Timeout) -> Vec<TaskRef> {
        let main = h.me();
        let ws: Vec<_> = (0..n).map(|_| h.spawn()).collect();
        assert!(h.yield_now());
        for (i, &w) in ws.iter().enumerate() {
            h.run(w);
            assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
            let timeout = if i == 0 {
                first_timeout
            } else {
                Timeout::Never
            };
            assert_eq!(h.wait(o, timeout), Ok(Outcome::Blocked));
        }
        h.run(main);
        ws
    }

    #[test]
    fn notify_then_interrupt_returns_normally_with_the_status_set() {
        let mut h = Harness::new();
        let o = h.object();
        let w = waiters(&mut h, o, 1, Timeout::At(100))[0];
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.notify(o), Ok(()));
        h.interrupt(w);
        h.set_time(200);
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(w, Wake::Notified);
        assert!(h.holds(o));
        assert!(h.s.is_interrupted(w));
    }

    #[test]
    fn interrupt_then_notify_spends_the_notification_on_another_waiter() {
        let mut h = Harness::new();
        let o = h.object();
        let ws = waiters(&mut h, o, 2, Timeout::Never);
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        h.interrupt(ws[0]);
        assert_eq!(h.notify(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(ws[0], Wake::Interrupted);
        assert!(
            !h.s.is_interrupted(ws[0]),
            "reading the interrupt clears it"
        );
        assert!(h.holds(o));
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        let main = h.s.main();
        h.run(main);
        assert!(h.yield_now());
        h.resume(ws[1], Wake::Notified);
    }

    #[test]
    fn timeout_then_notify_spends_the_notification_on_another_waiter() {
        let mut h = Harness::new();
        let o = h.object();
        let ws = waiters(&mut h, o, 2, Timeout::At(10));
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        h.set_time(10);
        assert!(
            !h.yield_now(),
            "the timed-out waiter contends for the held monitor"
        );
        assert_eq!(h.notify(o), Ok(()));
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(ws[0], Wake::TimedOut);
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        let main = h.s.main();
        h.run(main);
        assert!(h.yield_now());
        h.resume(ws[1], Wake::Notified);
    }

    #[test]
    fn notify_then_timeout_keeps_the_notification() {
        let mut h = Harness::new();
        let o = h.object();
        let w = waiters(&mut h, o, 1, Timeout::At(10))[0];
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        assert_eq!(h.notify(o), Ok(()));
        h.set_time(10);
        assert!(!h.yield_now(), "the cancelled timer readies nothing");
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(w, Wake::Notified);
    }

    #[test]
    fn interrupt_then_timeout_keeps_the_interrupt() {
        let mut h = Harness::new();
        let o = h.object();
        let w = waiters(&mut h, o, 1, Timeout::At(10))[0];
        h.interrupt(w);
        assert_eq!(
            depth(&h, o, w),
            1,
            "the monitor was free, so w took it at once"
        );
        h.set_time(10);
        assert!(h.yield_now());
        h.resume(w, Wake::Interrupted);
        assert!(!h.s.is_interrupted(w));
    }

    #[test]
    fn timeout_then_interrupt_returns_normally_with_the_status_set() {
        let mut h = Harness::new();
        let o = h.object();
        let w = waiters(&mut h, o, 1, Timeout::At(10))[0];
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        h.set_time(10);
        assert!(!h.yield_now());
        h.interrupt(w);
        assert_eq!(h.exit(o), Ok(()));
        assert!(h.yield_now());
        h.resume(w, Wake::TimedOut);
        assert!(h.s.is_interrupted(w));
    }

    #[test]
    fn wait_checks_ownership_then_the_interrupt_before_releasing() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        h.interrupt(main);
        assert_eq!(h.wait(o, Timeout::Never), Err(NotOwner));
        assert!(h.s.is_interrupted(main), "an unowned wait keeps the status");
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        let thin = h.word(o);
        assert_eq!(
            h.wait(o, Timeout::Never),
            Ok(Outcome::Done(Wake::Interrupted))
        );
        assert!(
            !h.s.is_interrupted(main),
            "an owned wait clears the status as it throws"
        );
        assert_eq!(h.word(o), thin, "nothing was released");
    }

    /// One task can own several inflated records: here two, each inflated by a timed wait and
    /// taken back while the other is held. Both deflate as the task unwinds.
    #[test]
    fn one_task_owns_two_inflated_records_and_both_deflate_in_reverse() {
        let mut h = Harness::new();
        let main = h.me();
        let m = h.object();
        let n = h.object();
        assert_eq!(h.enter(m), Outcome::Done(Wake::Granted));
        assert_eq!(h.wait(m, Timeout::At(10)), Ok(Outcome::Blocked));
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(h.enter(n), Outcome::Done(Wake::Granted));
        assert_eq!(h.wait(n, Timeout::At(20)), Ok(Outcome::Blocked));
        assert_eq!(h.next(), Next::Idle(Some(20)));
        h.set_time(20);
        h.resume(main, Wake::TimedOut);
        assert_eq!(h.s.tasks[main.id()].owned_monitors, 2);
        assert_eq!(h.exit(n), Ok(()));
        assert_eq!(h.word(n), 0);
        assert_eq!(h.exit(m), Ok(()));
        assert_eq!(h.word(m), 0);
        assert_eq!(h.s.monitors.span(), 0);
    }

    #[test]
    fn wait_works_on_a_thin_word_the_inline_path_took() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        h.inline_enter(o);
        assert_eq!(h.wait(o, Timeout::At(10)), Ok(Outcome::Blocked));
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(depth(&h, o, main), 1);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.word(o), 0);
        h.terminate();
    }

    #[test]
    fn a_contender_inflates_a_thin_lock_the_inline_path_took() {
        let mut h = Harness::new();
        let main = h.me();
        let o = h.object();
        let b = h.spawn();
        h.inline_enter(o);
        assert!(h.yield_now());
        h.run(b);
        assert_eq!(h.enter(o), Outcome::Blocked);
        h.run(main);
        assert_eq!(h.exit(o), Ok(()));
        h.terminate();
        h.resume(b, Wake::Granted);
        assert_eq!(h.exit(o), Ok(()));
        assert_eq!(h.word(o), 0);
        h.terminate();
    }

    #[test]
    fn the_inline_path_releases_a_thin_lock_the_runtime_took() {
        let mut h = Harness::new();
        let o = h.object();
        assert_eq!(h.enter(o), Outcome::Done(Wake::Granted));
        h.inline_exit(o);
        h.terminate();
    }

    /// The inline path counts each lock it takes; a word written without its count is refused.
    #[test]
    #[should_panic(expected = "every thin lock is counted, whichever path took it")]
    fn a_thin_word_with_no_count_is_refused() {
        let mut h = Harness::new();
        let me = h.me().id();
        let o = h.object();
        h.op(|s, words| {
            words[o] = LockWord::Thin {
                owner: me,
                count: 1,
            }
            .encode();
            let _ = s.wait(
                ObjRef(o),
                &mut words[o],
                Timeout::At(10),
                WaitFor::Notification,
            );
        });
    }

    /// With room for one record, one frame that keeps its first object while it waits on a
    /// second needs two, and the runtime stops at its documented limit.
    #[test]
    #[should_panic(expected = "at most 2^30 objects are locked or waited on at once")]
    fn a_full_monitor_table_is_a_fatal_limit() {
        let mut h = Harness::new();
        h.s.monitors = Slab::new(1);
        let main = h.me();
        let m = h.object();
        let n = h.object();
        assert_eq!(h.enter(m), Outcome::Done(Wake::Granted));
        assert_eq!(h.wait(m, Timeout::At(10)), Ok(Outcome::Blocked));
        assert_eq!(h.next(), Next::Idle(Some(10)));
        h.set_time(10);
        h.resume(main, Wake::TimedOut);
        assert_eq!(h.enter(n), Outcome::Done(Wake::Granted));
        let _ = h.wait(n, Timeout::At(20));
    }
}
