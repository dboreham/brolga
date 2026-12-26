//! Searching UTF-16 text, eight units at a time with the vector instructions that every CPU of
//! each supported architecture has: SSE2 on x86-64 and Advanced SIMD on aarch64.

/// Units compared by one vector instruction.
const LANES: usize = 8;

/// Compares a block of units with one unit. The result has [`lanes::BITS`] bits per unit, all
/// set where the unit matched, the first unit in the lowest bits.
#[cfg(target_arch = "x86_64")]
mod lanes {
    use std::arch::x86_64::{_mm_cmpeq_epi16, _mm_loadu_si128, _mm_movemask_epi8, _mm_set1_epi16};

    pub(super) const BITS: u32 = 2;

    #[inline(always)]
    pub(super) fn equal(block: &[u16; super::LANES], unit: u16) -> u64 {
        // SAFETY: Every x86-64 CPU has SSE2. `block` is 16 readable bytes, and this load needs
        // no alignment.
        let mask = unsafe {
            let units = _mm_loadu_si128(block.as_ptr().cast());
            _mm_movemask_epi8(_mm_cmpeq_epi16(units, _mm_set1_epi16(unit.cast_signed())))
        };
        u64::from(mask.cast_unsigned())
    }
}

#[cfg(target_arch = "aarch64")]
mod lanes {
    use std::arch::aarch64::{
        vceqq_u16, vdupq_n_u16, vget_lane_u64, vld1q_u16, vreinterpret_u64_u8, vshrn_n_u16,
    };

    pub(super) const BITS: u32 = 8;

    #[inline(always)]
    pub(super) fn equal(block: &[u16; super::LANES], unit: u16) -> u64 {
        // SAFETY: Every supported aarch64 CPU has Advanced SIMD. `block` is eight readable
        // units, aligned as `u16`.
        unsafe {
            let units = vld1q_u16(block.as_ptr());
            let same = vceqq_u16(units, vdupq_n_u16(unit));
            vget_lane_u64::<0>(vreinterpret_u64_u8(vshrn_n_u16::<4>(same)))
        }
    }
}

/// The position within its block of the first unit set in `mask`, which is not zero.
#[inline(always)]
fn first_lane(mask: u64) -> usize {
    (mask.trailing_zeros() / lanes::BITS) as usize
}

/// The first position of `unit` in `text`.
#[inline]
pub(crate) fn find_unit(text: &[u16], unit: u16) -> Option<usize> {
    let Some(last) = text.last_chunk::<LANES>() else {
        return text.iter().position(|&u| u == unit);
    };
    let (blocks, _) = text.as_chunks::<LANES>();
    let (pairs, odd) = blocks.as_chunks::<2>();
    for (index, [low, high]) in pairs.iter().enumerate() {
        let (low, high) = (lanes::equal(low, unit), lanes::equal(high, unit));
        if low | high != 0 {
            let at = if low != 0 {
                first_lane(low)
            } else {
                LANES + first_lane(high)
            };
            return Some(index * 2 * LANES + at);
        }
    }
    if let [block] = odd {
        let mask = lanes::equal(block, unit);
        if mask != 0 {
            return Some(pairs.len() * 2 * LANES + first_lane(mask));
        }
    }
    // The last block overlaps units already searched, which hold no match.
    let mask = lanes::equal(last, unit);
    (mask != 0).then(|| text.len() - LANES + first_lane(mask))
}

/// The first position of `needle` in `text`, in time linear in the two lengths.
#[inline(always)]
pub(crate) fn find(text: &[u16], needle: &[u16]) -> Option<usize> {
    let m = needle.len();
    match m {
        0 => Some(0),
        1 => find_unit(text, needle[0]),
        _ if m > text.len() => None,
        // Fewer positions than a block: at most `LANES` comparisons of the needle.
        _ if text.len() - m + 1 < LANES => text.windows(m).position(|window| window == needle),
        _ => find_filtered(text, needle),
    }
}

/// [`find`] for a needle of two units or more in a text with at least [`LANES`] positions.
///
/// Positions whose first and last units match the needle's are found a block at a time and
/// compared in full (the "first and last" filter of W. Muła, "SIMD-friendly algorithms for
/// substring searching", 2016). Comparing in full is quadratic when most positions pass, so
/// once the units compared exceed a multiple of the distance covered, [`two_way`] does the rest.
#[inline(never)]
fn find_filtered(text: &[u16], needle: &[u16]) -> Option<usize> {
    let m = needle.len();
    let positions = text.len() - m + 1;
    let (first, last) = (needle[0], needle[m - 1]);
    // `heads[i]` and `tails[i]` are the first and last units of the window at `i`.
    let heads = &text[..positions];
    let tails = &text[m - 1..];
    let candidates = |start: usize| {
        let head = heads[start..].first_chunk().expect("a block of positions");
        let tail = tails[start..].first_chunk().expect("a block of positions");
        lanes::equal(head, first) & lanes::equal(tail, last)
    };
    let mut compared = 0;
    let mut base = 0;
    while base < positions {
        // Two blocks at a time while neither holds a candidate.
        while base + 2 * LANES <= positions && candidates(base) | candidates(base + LANES) == 0 {
            base += 2 * LANES;
        }
        if base == positions {
            break;
        }
        // The last block overlaps the one before it; the positions already tried are dropped.
        let start = base.min(positions - LANES);
        let mut mask = candidates(start) & (u64::MAX << ((base - start) as u32 * lanes::BITS));
        while mask != 0 {
            let lane = first_lane(mask);
            let at = start + lane;
            if text[at..at + m] == *needle {
                return Some(at);
            }
            compared += m;
            if compared > 4 * (at + m) {
                return two_way(&text[at + 1..], needle).map(|found| at + 1 + found);
            }
            mask &= !(((1 << lanes::BITS) - 1) << (lane as u32 * lanes::BITS));
        }
        base += LANES;
    }
    None
}

/// The start and period of the greatest suffix of `needle`, with units ordered normally or,
/// when `reversed`, the other way round.
fn greatest_suffix(needle: &[u16], reversed: bool) -> (usize, usize) {
    let (mut start, mut candidate, mut matched, mut period) = (0, 1, 0, 1);
    while candidate + matched < needle.len() {
        let next = needle[candidate + matched];
        let best = needle[start + matched];
        if next == best {
            if matched + 1 == period {
                candidate += period;
                matched = 0;
            } else {
                matched += 1;
            }
        } else if (next < best) != reversed {
            candidate += matched + 1;
            matched = 0;
            period = candidate - start;
        } else {
            start = candidate;
            candidate += 1;
            matched = 0;
            period = 1;
        }
    }
    (start, period)
}

/// M. Crochemore and D. Perrin, "Two-way string-matching", J. ACM 38(3), 1991: at most `2n`
/// unit comparisons after preprocessing linear in the needle, in constant space. `needle` has
/// at least one unit.
fn two_way(text: &[u16], needle: &[u16]) -> Option<usize> {
    let m = needle.len();
    // The later of the two greatest suffixes starts at a critical position.
    let (split, period) = greatest_suffix(needle, false).max(greatest_suffix(needle, true));
    // Whether `period` is a period of the whole needle. If it is, a shift by it keeps a matched
    // prefix, which `known` records; if not, the needle's period exceeds both halves.
    let periodic = split + period <= m && needle[..split] == needle[period..period + split];
    let shift = if periodic {
        period
    } else {
        split.max(m - split) + 1
    };
    let mut at = 0;
    let mut known = 0;
    while at + m <= text.len() {
        let window = &text[at..at + m];
        let mut right = split.max(known);
        while right < m && needle[right] == window[right] {
            right += 1;
        }
        if right < m {
            at += right - split + 1;
            known = 0;
            continue;
        }
        let mut left = split;
        while left > known && needle[left - 1] == window[left - 1] {
            left -= 1;
        }
        if left <= known {
            return Some(at);
        }
        at += shift;
        known = if periodic { m - period } else { 0 };
    }
    None
}

#[cfg(test)]
mod tests {
    use std::ops::RangeInclusive;

    use super::*;

    fn naive(text: &[u16], needle: &[u16]) -> Option<usize> {
        if needle.is_empty() {
            return Some(0);
        }
        text.windows(needle.len()).position(|w| w == needle)
    }

    /// A text of `len` units that starts `offset` units into an allocation and ends at its end.
    fn placed(offset: usize, len: usize, unit: impl Fn(usize) -> u16) -> Box<[u16]> {
        (0..offset + len)
            .map(|i| {
                if i < offset {
                    u16::MAX
                } else {
                    unit(i - offset)
                }
            })
            .collect()
    }

    /// Every offset within 16. Miri is too slow for all of them, so it takes both ends and the
    /// two sides of a block boundary.
    fn offsets() -> impl Iterator<Item = usize> {
        (0..16).filter(|offset| !cfg!(miri) || [0, 1, 7, 8, 15].contains(offset))
    }

    fn finds_a_unit_everywhere(lengths: RangeInclusive<usize>) {
        for len in lengths {
            for offset in offsets() {
                let mut buffer = placed(offset, len, |_| 1);
                assert_eq!(find_unit(&buffer[offset..], 2), None);
                // Filling from the end back makes each position in turn the first.
                for at in (0..len).rev() {
                    buffer[offset + at] = 2;
                    assert_eq!(
                        find_unit(&buffer[offset..], 2),
                        Some(at),
                        "{len} {offset} {at}"
                    );
                }
            }
        }
    }

    // The lengths are divided so that Miri can check the parts side by side.
    #[test]
    fn a_unit_is_found_at_every_offset_and_position_of_a_text_up_to_55_long() {
        finds_a_unit_everywhere(0..=55);
    }

    #[test]
    fn a_unit_is_found_at_every_offset_and_position_of_a_text_56_to_70_long() {
        finds_a_unit_everywhere(56..=70);
    }

    fn finds_a_needle_everywhere(lengths: RangeInclusive<usize>) {
        let needles: &[&[u16]] = &[&[2, 3], &[2, 1, 2], &[1, 1, 2], &[2, 1, 1], &[7; 17]];
        // Miri is too slow for every position. The last one is always tried.
        let step = if cfg!(miri) { 11 } else { 1 };
        // Miri takes one needle that fits a block and one that does not.
        let needles = needles
            .iter()
            .filter(|n| !cfg!(miri) || [3, 17].contains(&n.len()));
        for &needle in needles {
            for len in lengths.clone() {
                for offset in offsets() {
                    let mut buffer = placed(offset, len, |_| 1);
                    let text = &mut buffer[offset..];
                    assert_eq!(find(text, needle), None);
                    for at in (0..len).step_by(step).chain(len.checked_sub(1)) {
                        // A needle that runs past the end is cut off, and must not be found.
                        let end = len.min(at + needle.len());
                        text[at..end].copy_from_slice(&needle[..end - at]);
                        assert_eq!(
                            find(text, needle),
                            naive(text, needle),
                            "{len} {offset} {at}"
                        );
                        text[at..end].fill(1);
                    }
                }
            }
        }
    }

    #[test]
    fn a_needle_is_found_at_every_offset_and_position_of_a_text_up_to_40_long() {
        finds_a_needle_everywhere(0..=40);
    }

    #[test]
    fn a_needle_is_found_at_every_offset_and_position_of_a_text_41_to_52_long() {
        finds_a_needle_everywhere(41..=52);
    }

    #[test]
    fn a_needle_is_found_at_every_offset_and_position_of_a_text_53_to_62_long() {
        finds_a_needle_everywhere(53..=62);
    }

    #[test]
    fn a_needle_is_found_at_every_offset_and_position_of_a_text_63_to_70_long() {
        finds_a_needle_everywhere(63..=70);
    }

    /// Every needle up to 7 units against every text up to 12, over two units, which covers
    /// every periodicity a short needle can have.
    #[test]
    #[cfg_attr(miri, ignore = "exhaustive over safe code")]
    fn two_way_agrees_with_a_plain_search() {
        let word = |len: usize, bits: usize| -> Vec<u16> {
            (0..len).map(|i| u16::from(bits >> i & 1 != 0)).collect()
        };
        for m in 1..=7 {
            for needle in (0..1 << m).map(|bits| word(m, bits)) {
                for n in 0..=12 {
                    for text in (0..1 << n).map(|bits| word(n, bits)) {
                        assert_eq!(
                            two_way(&text, &needle),
                            naive(&text, &needle),
                            "{needle:?} {text:?}"
                        );
                    }
                }
            }
        }
    }

    /// Long periodic texts, where `find` gives up its filter and `two_way` finishes.
    #[test]
    fn the_worst_cases_of_the_filter_are_searched() {
        let n = if cfg!(miri) { 600 } else { 1 << 20 };
        let m = n / 4;
        let text = vec![1; n];
        for differs_at in [0, 1, m / 2, m - 2, m - 1] {
            let mut needle = vec![1; m];
            needle[differs_at] = 2;
            assert_eq!(find(&text, &needle), None, "{differs_at}");
            let mut holding = text.clone();
            holding[n - m + differs_at] = 2;
            assert_eq!(find(&holding, &needle), Some(n - m), "{differs_at}");
        }
        assert_eq!(find(&text, &vec![1; m]), Some(0));
    }
}
