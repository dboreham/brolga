//! FIFO lists of tasks, linked through the tasks themselves.
//!
//! Each task has one [`Link`], so it is a member of at most one list, and a list names itself
//! in the links of its members. Removing a task from the middle of a list takes constant time.

use super::{InitKey, Task, slab::Slab};

/// Which list a task is linked into.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
#[cfg_attr(test, derive(Hash))]
pub(super) enum ListId {
    Ready,
    /// Tasks contending to enter the monitor with this index.
    Entry(u32),
    /// Tasks waiting in `wait` on the monitor with this index.
    WaitSet(u32),
    /// Tasks joining the task with this id.
    Joiners(u32),
    /// Tasks waiting for another task to finish initializing a class.
    ClassInit(InitKey),
    /// Tasks waiting in `ReferenceQueue.remove`, whatever their queues.
    QueueWaiters,
}

#[derive(Clone, Copy, Debug, Default)]
#[cfg_attr(test, derive(Hash))]
pub(super) struct List {
    head: Option<u32>,
    tail: Option<u32>,
    len: usize,
}

#[derive(Clone, Copy, Debug, Default)]
#[cfg_attr(test, derive(Hash))]
pub(super) struct Link {
    prev: Option<u32>,
    next: Option<u32>,
    list: Option<ListId>,
}

impl Link {
    #[cfg_attr(
        not(test),
        expect(dead_code, reason = "only the invariant checks read a link's list")
    )]
    pub(super) fn list(&self) -> Option<ListId> {
        self.list
    }
}

#[cfg(test)]
impl Link {
    /// Changes one field, for the test that every field reaches the explorer's key.
    pub(super) fn perturb(&mut self, field: &str) {
        match field {
            "prev" => self.prev = Some(u32::MAX),
            "next" => self.next = Some(u32::MAX),
            "list" => self.list = Some(ListId::Entry(u32::MAX)),
            other => panic!("Link has no field {other}"),
        }
    }
}

impl List {
    pub(super) fn is_empty(&self) -> bool {
        self.len == 0
    }

    pub(super) fn head(&self) -> Option<u32> {
        self.head
    }

    pub(super) fn len(&self) -> usize {
        self.len
    }

    pub(super) fn push_back(&mut self, which: ListId, tasks: &mut Slab<Task>, id: u32) {
        let link = &mut tasks[id].link;
        assert_eq!(
            link.list, None,
            "task {id} joins {which:?} while in another list"
        );
        *link = Link {
            prev: self.tail,
            next: None,
            list: Some(which),
        };
        match self.tail {
            Some(tail) => tasks[tail].link.next = Some(id),
            None => self.head = Some(id),
        }
        self.tail = Some(id);
        self.len += 1;
    }

    pub(super) fn pop_front(&mut self, which: ListId, tasks: &mut Slab<Task>) -> Option<u32> {
        let id = self.head?;
        self.unlink(which, tasks, id);
        Some(id)
    }

    pub(super) fn unlink(&mut self, which: ListId, tasks: &mut Slab<Task>, id: u32) {
        let link = std::mem::take(&mut tasks[id].link);
        assert_eq!(
            link.list,
            Some(which),
            "task {id} leaves a list it is not in"
        );
        match link.prev {
            Some(prev) => tasks[prev].link.next = link.next,
            None => self.head = link.next,
        }
        match link.next {
            Some(next) => tasks[next].link.prev = link.prev,
            None => self.tail = link.prev,
        }
        self.len -= 1;
    }

    /// Changes one field, for the test that every field reaches the explorer's key.
    #[cfg(test)]
    pub(super) fn perturb(&mut self, field: &str) {
        match field {
            "head" => self.head = Some(u32::MAX),
            "tail" => self.tail = Some(u32::MAX),
            "len" => self.len += 1,
            other => panic!("List has no field {other}"),
        }
    }

    /// The members in order, checking every link on the way.
    #[cfg(test)]
    pub(super) fn members(&self, which: ListId, tasks: &Slab<Task>) -> Vec<u32> {
        let mut members = Vec::new();
        let mut prev = None;
        let mut at = self.head;
        while let Some(id) = at {
            let link = &tasks[id].link;
            assert_eq!(link.list, Some(which), "task {id} is linked into {which:?}");
            assert_eq!(link.prev, prev, "task {id}'s back link in {which:?}");
            members.push(id);
            assert!(
                members.len() <= self.len,
                "{which:?} is longer than its count"
            );
            prev = Some(id);
            at = link.next;
        }
        assert_eq!(self.tail, prev, "{which:?} ends at its tail");
        assert_eq!(
            members.len(),
            self.len,
            "{which:?} has as many members as its count"
        );
        members
    }
}
