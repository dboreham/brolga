//! The timer heap, ordered by deadline and then by registration.
//!
//! An operation that ends by another cause leaves its entry in the heap, stale. The entry
//! carries the registration's sequence number, which is never reused, and the task records the
//! sequence of its one live registration. So a stale entry is recognised when it reaches the top
//! and is dropped. Whenever a registration ends, by firing or by cancellation, and stale entries
//! outnumber live ones, the heap is rebuilt without them, so its size stays within a constant
//! factor of the live registrations.

use std::{cmp::Reverse, collections::BinaryHeap};

use super::{Nanos, TaskRef};

/// Stale entries the heap may hold beyond the live ones before it is rebuilt.
pub(super) const STALE_SLACK: usize = 32;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
#[cfg_attr(test, derive(Hash))]
pub(super) struct Entry {
    pub(super) deadline: Nanos,
    pub(super) seq: u64,
    pub(super) task: TaskRef,
}

#[derive(Default)]
#[cfg_attr(test, derive(Clone))]
pub(super) struct Timers {
    heap: BinaryHeap<Reverse<Entry>>,
    /// Registrations that have neither fired nor been cancelled.
    live: usize,
    next_seq: u64,
}

impl Timers {
    pub(super) fn register(&mut self, task: TaskRef, deadline: Nanos) -> u64 {
        let seq = self.next_seq;
        self.next_seq = seq
            .checked_add(1)
            .expect("timer registrations are never reused");
        self.heap.push(Reverse(Entry {
            deadline,
            seq,
            task,
        }));
        self.live += 1;
        seq
    }

    /// Notes that a live registration ended without firing. `is_live` already reports it
    /// stale.
    pub(super) fn cancelled(&mut self, is_live: impl Fn(&Entry) -> bool) {
        self.live -= 1;
        self.compact(is_live);
    }

    /// Notes that the live registration just popped has fired. `is_live` already reports it
    /// stale.
    pub(super) fn fired(&mut self, is_live: impl Fn(&Entry) -> bool) {
        self.live -= 1;
        self.compact(is_live);
    }

    /// Rebuilds the heap without its stale entries when they outnumber the live ones. The
    /// allocation keeps its size, which follows the peak of live registrations.
    fn compact(&mut self, is_live: impl Fn(&Entry) -> bool) {
        if self.heap.len() > 2 * self.live + STALE_SLACK {
            self.heap.retain(|Reverse(entry)| is_live(entry));
            assert_eq!(
                self.heap.len(),
                self.live,
                "a rebuilt heap holds only live entries"
            );
        }
    }

    pub(super) fn peek(&self) -> Option<&Entry> {
        self.heap.peek().map(|Reverse(entry)| entry)
    }

    pub(super) fn pop(&mut self) -> Option<Entry> {
        self.heap.pop().map(|Reverse(entry)| entry)
    }

    pub(super) fn is_empty(&self) -> bool {
        self.heap.is_empty()
    }

    /// Renumbers registrations in firing order and counts deadlines from `now`, so that two
    /// heaps that behave alike compare equal. A stale entry can never wake its task again, so
    /// its task is replaced by `nobody`. Returns each old sequence with its new one.
    #[cfg(test)]
    pub(super) fn canonicalize(
        &mut self,
        now: Nanos,
        nobody: TaskRef,
        is_live: impl Fn(&Entry) -> Option<TaskRef>,
    ) -> Vec<(u64, u64)> {
        let mut entries: Vec<Entry> = self.entries().copied().collect();
        entries.sort_unstable();
        let mut renumbered = Vec::new();
        for (rank, entry) in (0..).zip(&mut entries) {
            renumbered.push((entry.seq, rank));
            entry.task = is_live(entry).unwrap_or(nobody);
            entry.seq = rank;
            entry.deadline = entry.deadline.saturating_sub(now);
        }
        self.next_seq = 0;
        self.heap = entries.into_iter().map(Reverse).collect();
        renumbered
    }

    /// Changes one field, for the test that every field reaches the explorer's key.
    #[cfg(test)]
    pub(super) fn perturb(&mut self, field: &str) {
        match field {
            "heap" => self.heap.push(Reverse(Entry {
                deadline: 9,
                seq: u64::MAX,
                task: TaskRef {
                    id: 3,
                    generation: 9,
                },
            })),
            "deadline" | "seq" | "task" => {
                let mut entries = std::mem::take(&mut self.heap).into_vec();
                for Reverse(entry) in &mut entries {
                    match field {
                        "deadline" => entry.deadline += 1,
                        "seq" => entry.seq += 100,
                        _ => entry.task.id += 1,
                    }
                }
                self.heap = entries.into();
            }
            "live" => self.live += 1,
            "next_seq" => self.next_seq += 1,
            other => panic!("Timers has no field {other}"),
        }
    }

    #[cfg(test)]
    pub(super) fn exhaust_for_test(&mut self) {
        self.next_seq = u64::MAX;
    }

    #[cfg(test)]
    pub(super) fn len(&self) -> usize {
        self.heap.len()
    }

    pub(super) fn live(&self) -> usize {
        self.live
    }

    #[cfg(test)]
    pub(super) fn entries(&self) -> impl Iterator<Item = &Entry> {
        self.heap.iter().map(|Reverse(entry)| entry)
    }
}

/// A heap hashes its entries in order, because its layout depends on the order of insertion.
#[cfg(test)]
impl std::hash::Hash for Timers {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        let Timers {
            heap,
            live,
            next_seq,
        } = self;
        let mut entries: Vec<&Entry> = heap.iter().map(|Reverse(entry)| entry).collect();
        entries.sort_unstable();
        (entries, live, next_seq).hash(state);
    }
}
