//! Itable slot numbers.
//!
//! Every interface in an emitted itable gets a slot number, and no itable holds two interfaces
//! with one number. Each itable places an interface at its number, so an interface call reads
//! the entry at the number and compares its id, where the runtime scans. A class that does not
//! implement the interface fails the compare: its table is too short, holds a hole there, or
//! holds another interface.
//!
//! Numbers are assigned greedily, interfaces with the most implementers first, so a table's
//! holes gather where few classes have entries. Every class implementing an interface counts as
//! a conflict.

use rustc_hash::FxHashMap;

use brolga_frontend::ClassOrigin;
use brolga_rt::gc::ITABLE_HOLE;

use crate::layout::{ITableLayout, ProgramLayout};

/// How many words of slot numbers the search for one interface reads.
const SEARCH_WORDS: usize = 8;

/// The slot numbers one table uses, one bit per number. Only words with a bit set are stored,
/// so a table with a few high numbers stays small.
#[derive(Default)]
struct UsedSlots {
    words: FxHashMap<usize, u64>,
    /// Every word below this one is full.
    first_open: usize,
    /// Every word from this one on is empty.
    end: usize,
}

impl UsedSlots {
    fn take(&mut self, slot: usize) {
        let word = slot / 64;
        *self.words.entry(word).or_default() |= 1 << (slot % 64);
        self.end = self.end.max(word + 1);
        while self.words.get(&self.first_open) == Some(&u64::MAX) {
            self.first_open += 1;
        }
    }

    fn word(&self, word: usize) -> u64 {
        self.words.get(&word).copied().unwrap_or(0)
    }
}

/// The lowest number that no table in `holders` uses, and the words read to find it. When
/// `SEARCH_WORDS` words hold none, the number is past every word of the holders.
fn free_slot(used: &[UsedSlots], holders: &[usize]) -> (usize, usize) {
    // A word below some holder's first open word is full.
    let start = holders
        .iter()
        .map(|&t| used[t].first_open)
        .max()
        .unwrap_or(0);
    for (read, word) in (start..start + SEARCH_WORDS).enumerate() {
        let taken = holders.iter().fold(0, |bits, &t| bits | used[t].word(word));
        if taken != u64::MAX {
            let bit = usize::try_from(taken.trailing_ones()).expect("a bit index fits");
            return (word * 64 + bit, read + 1);
        }
    }
    let end = holders.iter().map(|&t| used[t].end).max();
    (end.unwrap_or(0) * 64, SEARCH_WORDS)
}

/// The slot number of each interface that some emitted itable holds.
pub(super) struct ItableSlots {
    by_interface: FxHashMap<u32, usize>,
    /// Words of slot numbers the assignment read.
    #[cfg_attr(
        not(test),
        expect(dead_code, reason = "a test holds the search to its bound")
    )]
    words_read: usize,
}

impl ItableSlots {
    pub(super) fn assign(layout: &ProgramLayout) -> Self {
        let class_record = layout.class_record_itables();
        let tables: Vec<Vec<u32>> = layout
            .laid_out()
            .filter(|cls| cls.origin != ClassOrigin::BuiltinCore && !cls.itables.is_empty())
            .map(|cls| &cls.itables)
            .chain(class_record.as_ref())
            .map(|tables| tables.iter().map(|t| t.interface_id).collect())
            .chain(
                (!layout.array_interface_ids.is_empty())
                    .then(|| layout.array_interface_ids.clone()),
            )
            .collect();
        Self::from_tables(&tables)
    }

    /// Numbers the interfaces of `tables`, each a list of interface ids. An interface takes the
    /// lowest number free in every table that holds it, unless the search gives up after
    /// `SEARCH_WORDS` words. So the work is at most `SEARCH_WORDS` words for each entry of each
    /// table, after sorting the interfaces.
    fn from_tables(tables: &[Vec<u32>]) -> Self {
        let mut holders: FxHashMap<u32, Vec<usize>> = FxHashMap::default();
        for (table, ids) in tables.iter().enumerate() {
            for &id in ids {
                assert!(id < ITABLE_HOLE, "interface id {id} reaches the hole id");
                holders.entry(id).or_default().push(table);
            }
        }
        let mut order: Vec<u32> = holders.keys().copied().collect();
        order.sort_unstable_by_key(|id| (std::cmp::Reverse(holders[id].len()), *id));

        let mut used: Vec<UsedSlots> = tables.iter().map(|_| UsedSlots::default()).collect();
        let mut by_interface = FxHashMap::default();
        let mut words_read = 0;
        for id in order {
            let (slot, read) = free_slot(&used, &holders[&id]);
            words_read += read;
            for &table in &holders[&id] {
                used[table].take(slot);
            }
            by_interface.insert(id, slot);
        }
        Self {
            by_interface,
            words_read,
        }
    }

    /// The slot of an interface, or `None` when no emitted itable holds it.
    pub(super) fn slot(&self, interface_id: u32) -> Option<usize> {
        self.by_interface.get(&interface_id).copied()
    }

    /// Interface ids by slot, `ITABLE_HOLE` where the table has no entry.
    pub(super) fn place_ids(&self, ids: impl Iterator<Item = u32>) -> Vec<u32> {
        let mut placed = Vec::new();
        for id in ids {
            let slot = self.by_interface[&id];
            if placed.len() <= slot {
                placed.resize(slot + 1, ITABLE_HOLE);
            }
            assert_eq!(
                placed[slot], ITABLE_HOLE,
                "two interfaces of one itable share a slot"
            );
            placed[slot] = id;
        }
        placed
    }

    /// A class's itable entries by slot, `None` where the table has no entry.
    pub(super) fn place<'a>(&self, itables: &'a [ITableLayout]) -> Vec<Option<&'a ITableLayout>> {
        let mut placed = Vec::new();
        for table in itables {
            let slot = self.by_interface[&table.interface_id];
            if placed.len() <= slot {
                placed.resize(slot + 1, None);
            }
            assert!(
                placed[slot].is_none(),
                "two interfaces of one itable share a slot"
            );
            placed[slot] = Some(table);
        }
        placed
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn slots_of(tables: &[Vec<u32>]) -> (ItableSlots, Vec<Vec<u32>>) {
        let slots = ItableSlots::from_tables(tables);
        let placed = tables
            .iter()
            .map(|t| slots.place_ids(t.iter().copied()))
            .collect();
        (slots, placed)
    }

    #[test]
    fn interfaces_of_one_table_never_share_a_slot() {
        let tables = vec![
            vec![1, 2, 3],
            vec![2, 4],
            vec![3, 4, 5],
            vec![1, 5],
            vec![6],
        ];
        let (slots, placed) = slots_of(&tables);
        for (table, placed) in tables.iter().zip(&placed) {
            for &id in table {
                assert_eq!(placed[slots.slot(id).unwrap()], id);
            }
            let held = placed.iter().filter(|&&id| id != ITABLE_HOLE).count();
            assert_eq!(held, table.len());
        }
    }

    #[test]
    fn the_most_implemented_interface_takes_slot_zero() {
        let tables = vec![vec![7, 9], vec![9], vec![8, 9], vec![7]];
        let (slots, _) = slots_of(&tables);
        assert_eq!(slots.slot(9), Some(0));
        assert_eq!(slots.slot(7), Some(1));
        assert_eq!(slots.slot(8), Some(1));
    }

    #[test]
    fn interfaces_that_never_meet_share_a_slot() {
        let (slots, placed) = slots_of(&[vec![1], vec![2], vec![3]]);
        assert_eq!(slots.slot(1), Some(0));
        assert_eq!(slots.slot(2), Some(0));
        assert!(placed.iter().all(|p| p.len() == 1));
    }

    #[test]
    fn slots_past_sixty_four_are_assigned() {
        let table: Vec<u32> = (0..130).collect();
        let (slots, placed) = slots_of(std::slice::from_ref(&table));
        let mut seen: Vec<usize> = table.iter().map(|&id| slots.slot(id).unwrap()).collect();
        seen.sort_unstable();
        assert_eq!(seen, (0..130).collect::<Vec<_>>());
        assert_eq!(placed[0].len(), 130);
    }

    #[test]
    fn one_wide_table_reads_one_word_for_each_interface() {
        let table: Vec<u32> = (0..5000).collect();
        let (slots, placed) = slots_of(std::slice::from_ref(&table));
        assert!(
            table
                .iter()
                .all(|&id| slots.slot(id) == Some(usize::try_from(id).unwrap()))
        );
        assert_eq!(placed[0].len(), 5000);
        assert_eq!(slots.words_read, 5000);
    }

    #[test]
    fn a_search_that_finds_no_shared_number_goes_past_both_tables() {
        // One table holds the even numbers and the other the odd ones, so no word of either is
        // full and every word of the two together is.
        let used = |words: usize, bits: u64| UsedSlots {
            words: (0..words).map(|word| (word, bits)).collect(),
            first_open: 0,
            end: words,
        };
        let tables = |words| {
            [
                used(words, 0x5555_5555_5555_5555),
                used(words, 0xAAAA_AAAA_AAAA_AAAA),
            ]
        };
        let near = SEARCH_WORDS - 1;
        assert_eq!(free_slot(&tables(near), &[0, 1]).0, near * 64);
        let far = SEARCH_WORDS + 3;
        assert_eq!(free_slot(&tables(far), &[0, 1]), (far * 64, SEARCH_WORDS));
    }

    #[test]
    fn a_high_number_in_a_small_table_stores_one_word() {
        let mut used = UsedSlots::default();
        used.take(64 * 1000 + 3);
        assert_eq!(used.words.len(), 1);
        assert_eq!((used.first_open, used.end), (0, 1001));
    }

    #[test]
    fn an_absent_interface_has_no_slot() {
        let (slots, _) = slots_of(&[vec![1]]);
        assert_eq!(slots.slot(2), None);
    }
}
