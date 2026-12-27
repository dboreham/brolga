//! The model's invariants, which tests check after every transition.

use std::collections::BTreeMap;

use super::{
    Block, Clock, ListId, LockWord, ObjRef, Scheduler, State, Wake,
    monitor::{HASH_LIMIT, THIN_MAX},
    timers::STALE_SLACK,
};

impl<C: Clock> Scheduler<C> {
    pub(super) fn check(&self) {
        self.tasks.check();
        self.monitors.check();
        let lists = self.check_lists();
        self.check_tasks(&lists);
        self.check_timers();
        self.check_monitors();
        self.check_inits();
    }

    /// Checks the lock word of `obj` against the records: an unlocked, hashed or thin word has
    /// no record, a thin word's owner is live, and an inflated word names `obj`'s record.
    pub(super) fn check_word(&self, obj: ObjRef, word: u32) {
        let records: Vec<u32> = self
            .monitors
            .iter()
            .filter(|(_, rec)| rec.obj == obj)
            .map(|(index, _)| index)
            .collect();
        match LockWord::decode(word) {
            LockWord::Unlocked => assert!(records.is_empty(), "{obj:?} is unlocked"),
            LockWord::Hashed(_) => assert!(records.is_empty(), "{obj:?} is hashed"),
            LockWord::Thin { owner, count } => {
                assert!(records.is_empty(), "{obj:?} is thin");
                assert!(
                    self.tasks.get(owner).is_some(),
                    "thin owner {owner} is live"
                );
                assert!((1..=THIN_MAX).contains(&count));
            }
            LockWord::Inflated(index) => assert_eq!(records, [index], "{obj:?}'s record"),
        }
    }

    /// Walks every list and returns the one each linked task is in. Each task is in at most
    /// one.
    fn check_lists(&self) -> BTreeMap<u32, ListId> {
        let mut lists = vec![
            (ListId::Ready, self.ready),
            (ListId::QueueWaiters, self.queues.waiters),
        ];
        for (index, rec) in self.monitors.iter() {
            lists.push((ListId::Entry(index), rec.entry));
            lists.push((ListId::WaitSet(index), rec.waiters));
        }
        for (id, task) in self.tasks.iter() {
            lists.push((ListId::Joiners(id), task.joiners));
        }
        for (&key, entry) in &self.inits {
            lists.push((ListId::ClassInit(key), entry.waiters));
        }
        let mut member_of = BTreeMap::new();
        for (which, list) in lists {
            for id in list.members(which, &self.tasks) {
                assert_eq!(
                    member_of.insert(id, which),
                    None,
                    "task {id} is in two lists"
                );
            }
        }
        for (id, task) in self.tasks.iter() {
            assert_eq!(
                task.link.list(),
                member_of.get(&id).copied(),
                "task {id}'s link"
            );
        }
        member_of
    }

    /// Each task's state matches the list it is in; counts match the tasks.
    fn check_tasks(&self, lists: &BTreeMap<u32, ListId>) {
        let mut running = 0;
        for (id, task) in self.tasks.iter() {
            let list = lists.get(&id).copied();
            let expected = match task.state {
                State::Ready | State::Granted(_) => Some(ListId::Ready),
                State::Running => {
                    running += 1;
                    assert_eq!(self.running.map(|t| t.id), Some(id));
                    None
                }
                State::Blocked(block) => match block {
                    Block::Join(target) => {
                        assert!(self.is_alive(target), "task {id} joins a live task");
                        Some(ListId::Joiners(target.id))
                    }
                    Block::Wait { monitor, .. } => Some(ListId::WaitSet(monitor)),
                    Block::Enter { monitor, .. } => Some(ListId::Entry(monitor)),
                    Block::ClassInit(key) => Some(ListId::ClassInit(key)),
                    Block::Queue(_) => Some(ListId::QueueWaiters),
                    Block::Park | Block::Sleep | Block::Io(_) | Block::Stopped(_) => None,
                },
            };
            assert_eq!(list, expected, "task {id} in state {:?}", task.state);
            if let State::Blocked(_) = task.state {
                assert_eq!(task.wake, None, "a blocked task has no wake");
                assert!(!task.clear_interrupt, "a blocked task has nothing to clear");
                assert!(!task.ends_park, "a blocked task has no park to end");
            }
            if matches!(task.state, State::Granted(_)) {
                assert!(task.wake.is_some(), "a granted task has a wake");
            }
            if task.interruptible_wake {
                assert!(
                    matches!(task.state, State::Ready | State::Running)
                        && matches!(task.wake, Some(Wake::TimedOut | Wake::Joined)),
                    "only a sleep or join woken by its own cause and not yet read ends by a later \
                     interrupt"
                );
            }
        }
        assert_eq!(running, usize::from(self.running.is_some()));
        let non_daemons = self.tasks.iter().filter(|(_, t)| !t.daemon).count();
        assert_eq!(non_daemons, self.non_daemons);
        let hooks = self.tasks.iter().filter(|(_, t)| t.hook).count();
        assert_eq!(hooks, self.shutdown.hooks_running);
        let in_io = self
            .tasks
            .iter()
            .filter(|(_, t)| matches!(t.state, State::Blocked(Block::Io(_))))
            .count();
        assert_eq!(in_io, self.io_blocked);
    }

    /// Each live registration has one heap entry, and stale entries stay bounded.
    fn check_timers(&self) {
        let mut live = 0;
        for (id, task) in self.tasks.iter() {
            let Some(seq) = task.timer else {
                assert!(
                    task.state != State::Blocked(Block::Sleep),
                    "task {id} sleeps with no timer"
                );
                continue;
            };
            live += 1;
            assert!(
                matches!(
                    task.state,
                    State::Blocked(
                        Block::Park
                            | Block::Sleep
                            | Block::Join(_)
                            | Block::Wait { .. }
                            | Block::Queue(_)
                            | Block::Io(_)
                    )
                ),
                "task {id} with a timer is in a timed block"
            );
            let entries = self.timers.entries().filter(|e| e.seq == seq).count();
            assert_eq!(entries, 1, "task {id}'s registration is in the heap once");
        }
        assert_eq!(self.timers.live(), live);
        assert!(
            self.timers.len() <= 2 * live + STALE_SLACK,
            "{} heap entries for {live} live registrations",
            self.timers.len()
        );
    }

    /// A record has an owner or a waiter; an unowned record has no entrant and no grant; a
    /// grant belongs to the owner, so a monitor has at most one; owner counts agree.
    fn check_monitors(&self) {
        let mut owned = BTreeMap::<u32, u32>::new();
        let mut objects = BTreeMap::new();
        for (index, rec) in self.monitors.iter() {
            assert_eq!(
                objects.insert(rec.obj, index),
                None,
                "one record per object"
            );
            assert!(
                rec.owner.is_some() || !rec.waiters.is_empty(),
                "record {index} would have deflated"
            );
            assert!(rec.hash < HASH_LIMIT, "record {index}'s hash fits a word");
            match rec.owner {
                None => {
                    assert!(
                        rec.entry.is_empty(),
                        "unowned record {index} has no entrant"
                    );
                    assert!(!rec.grant, "unowned record {index} has no grant");
                    assert_eq!(rec.count, 0);
                }
                Some(owner) => {
                    assert!(self.is_alive(owner), "record {index}'s owner is live");
                    assert!(rec.count >= 1, "record {index} is held at least once");
                    *owned.entry(owner.id).or_default() += 1;
                    let state = self.tasks[owner.id].state;
                    assert_eq!(
                        rec.grant,
                        state == State::Granted(index),
                        "record {index}'s grant matches its owner's state {state:?}"
                    );
                }
            }
            for waiter in rec.waiters.members(ListId::WaitSet(index), &self.tasks) {
                assert_eq!(
                    self.tasks[waiter].wake, None,
                    "a task in a wait set has not been chosen, so no notification is spent on it"
                );
            }
        }
        for (id, task) in self.tasks.iter() {
            if let State::Granted(index) = task.state {
                assert_eq!(self.monitors[index].owner.map(|o| o.id), Some(id));
            }
            assert_eq!(
                task.owned_monitors,
                owned.get(&id).copied().unwrap_or(0),
                "task {id}'s owned records"
            );
        }
    }

    fn check_inits(&self) {
        let mut owned = BTreeMap::<u32, u32>::new();
        for entry in self.inits.values() {
            assert!(self.is_alive(entry.owner), "an initializing task is live");
            *owned.entry(entry.owner.id).or_default() += 1;
        }
        for (id, task) in self.tasks.iter() {
            assert_eq!(task.owned_inits, owned.get(&id).copied().unwrap_or(0));
        }
    }
}
