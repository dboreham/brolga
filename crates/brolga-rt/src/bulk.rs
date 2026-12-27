//! Comparing and converting runs of elements a block at a time, inside the slices only.

use std::mem::MaybeUninit;

/// Bytes compared by one `memcmp`, which the C library vectorizes.
const BLOCK: usize = 128;

/// Bytes compared in place, with the CPU's baseline vectors.
const STEP: usize = 16;

/// The index of the first byte at which `a` and `b`, of one length, differ.
pub(crate) fn first_difference(a: &[u8], b: &[u8]) -> Option<usize> {
    assert_eq!(a.len(), b.len());
    let len = a.len();
    let mut at = 0;
    while len - at >= BLOCK && a[at..at + BLOCK] == b[at..at + BLOCK] {
        at += BLOCK;
    }
    while len - at >= STEP && a[at..at + STEP] == b[at..at + STEP] {
        at += STEP;
    }
    while len - at >= 8 {
        let difference = word(a, at) ^ word(b, at);
        if difference != 0 {
            return Some(at + difference.trailing_zeros() as usize / 8);
        }
        at += 8;
    }
    if at == len {
        return None;
    }
    if len >= 8 {
        // The last word overlaps bytes already found equal.
        let difference = word(a, len - 8) ^ word(b, len - 8);
        return (difference != 0).then(|| len - 8 + difference.trailing_zeros() as usize / 8);
    }
    (at..len).find(|&i| a[i] != b[i])
}

/// The eight bytes at `at`, the first in the lowest bits.
fn word(bytes: &[u8], at: usize) -> u64 {
    let eight = bytes[at..at + 8].try_into().expect("a slice of 8 bytes");
    u64::from_le_bytes(eight)
}

/// Units or bytes looked at together, so that the compiler vectorizes the loop over them.
const LANES: usize = 16;

/// Writes the leading units of `src` that are below `limit`, a power of two up to 0x100, to the
/// front of `dst` as one byte each, as far as `dst` has room, and returns how many there are.
pub(crate) fn narrow_prefix(src: &[u16], dst: &mut [u8], limit: u16) -> usize {
    let high = !limit.wrapping_sub(1);
    let mut done = 0;
    let (runs, _) = src.as_chunks::<LANES>();
    for (from, to) in runs.iter().zip(dst.as_chunks_mut::<LANES>().0) {
        if from.iter().fold(0, |any, &unit| any | unit) & high != 0 {
            break;
        }
        for (out, &unit) in to.iter_mut().zip(from) {
            *out = unit as u8;
        }
        done += LANES;
    }
    if let (Some(src), Some(dst)) = (src.get(done..), dst.get_mut(done..)) {
        for (out, &unit) in dst.iter_mut().zip(src) {
            if unit >= limit {
                break;
            }
            *out = unit as u8;
            done += 1;
        }
    }
    done
}

/// As [`narrow_prefix`], from bytes to units; `limit` is 0x80 or 0x100.
pub(crate) fn widen_prefix(src: &[u8], dst: &mut [u16], limit: u16) -> usize {
    let high = !limit.wrapping_sub(1) as u8;
    let mut done = 0;
    let (runs, _) = src.as_chunks::<LANES>();
    for (from, to) in runs.iter().zip(dst.as_chunks_mut::<LANES>().0) {
        if from.iter().fold(0, |any, &byte| any | byte) & high != 0 {
            break;
        }
        for (out, &byte) in to.iter_mut().zip(from) {
            *out = u16::from(byte);
        }
        done += LANES;
    }
    if let (Some(src), Some(dst)) = (src.get(done..), dst.get_mut(done..)) {
        for (out, &byte) in dst.iter_mut().zip(src) {
            if u16::from(byte) >= limit {
                break;
            }
            *out = u16::from(byte);
            done += 1;
        }
    }
    done
}

/// Decodes the leading well-formed UTF-8 of `src`, as far as `dst` has room, and returns how many
/// bytes it read and units it wrote. It stops before anything else: the coder that calls it
/// decides what that is.
///
/// Like [`encode_utf8_prefix`] it has no operation that can panic: a program that prints links
/// these, and each such place would add its source location to the binary.
pub(crate) fn decode_utf8_prefix(src: &[u8], dst: &mut [u16]) -> (usize, usize) {
    let continuation = |byte: u8| byte & 0xC0 == 0x80;
    let low_bits = |byte: u8| u32::from(byte & 0x3F);
    let (mut read, mut written) = (0, 0);
    while let (Some(from), Some(to)) = (src.get(read..), dst.get_mut(written..)) {
        match (from, to) {
            (&[first, ..], to @ [_, ..]) if first < 0x80 => {
                let run = widen_prefix(from, to, 0x80);
                read += run;
                written += run;
            }
            (&[first @ 0xC2..=0xDF, second, ..], [unit, ..]) if continuation(second) => {
                *unit = (u32::from(first & 0x1F) << 6 | low_bits(second)) as u16;
                read += 2;
                written += 1;
            }
            (&[first @ 0xE0..=0xEF, second, third, ..], [unit, ..])
                if continuation(second) && continuation(third) =>
            {
                let point = u32::from(first & 0x0F) << 12 | low_bits(second) << 6 | low_bits(third);
                // An overlong form or a surrogate.
                if point < 0x800 || (0xD800..=0xDFFF).contains(&point) {
                    break;
                }
                *unit = point as u16;
                read += 3;
                written += 1;
            }
            (&[first @ 0xF0..=0xF4, second, third, fourth, ..], [high, low, ..])
                if continuation(second) && continuation(third) && continuation(fourth) =>
            {
                let point = u32::from(first & 0x07) << 18
                    | low_bits(second) << 12
                    | low_bits(third) << 6
                    | low_bits(fourth);
                // An overlong form or a point past the last.
                if !(0x10000..=0x10FFFF).contains(&point) {
                    break;
                }
                *high = 0xD800 | ((point - 0x10000) >> 10) as u16;
                *low = 0xDC00 | (point & 0x3FF) as u16;
                read += 4;
                written += 2;
            }
            _ => break,
        }
    }
    (read, written)
}

/// Encodes the leading units of `src` as UTF-8, as far as `dst` has room, and returns how many
/// units it read and bytes it wrote. It stops before a surrogate that is not half of a pair here.
pub(crate) fn encode_utf8_prefix(src: &[u16], dst: &mut [u8]) -> (usize, usize) {
    let (mut read, mut written) = (0, 0);
    while let (Some(from), Some(to)) = (src.get(read..), dst.get_mut(written..)) {
        match (from, to) {
            (&[unit, ..], to @ [_, ..]) if unit < 0x80 => {
                let run = narrow_prefix(from, to, 0x80);
                read += run;
                written += run;
            }
            (&[unit @ 0x80..=0x7FF, ..], [first, second, ..]) => {
                *first = 0xC0 | (unit >> 6) as u8;
                *second = 0x80 | (unit & 0x3F) as u8;
                read += 1;
                written += 2;
            }
            (&[unit @ (0x800..=0xD7FF | 0xE000..), ..], [first, second, third, ..]) => {
                *first = 0xE0 | (unit >> 12) as u8;
                *second = 0x80 | (unit >> 6 & 0x3F) as u8;
                *third = 0x80 | (unit & 0x3F) as u8;
                read += 1;
                written += 3;
            }
            (
                &[high @ 0xD800..=0xDBFF, low @ 0xDC00..=0xDFFF, ..],
                [first, second, third, fourth, ..],
            ) => {
                let point = 0x10000 + (u32::from(high & 0x3FF) << 10 | u32::from(low & 0x3FF));
                *first = 0xF0 | (point >> 18) as u8;
                *second = 0x80 | (point >> 12 & 0x3F) as u8;
                *third = 0x80 | (point >> 6 & 0x3F) as u8;
                *fourth = 0x80 | (point & 0x3F) as u8;
                read += 2;
                written += 4;
            }
            _ => break,
        }
    }
    (read, written)
}

/// Writes each byte of `src` to `dst`, of the same length, as the unit of its value.
/// Afterwards all of `dst` is initialized.
pub(crate) fn widen(src: &[u8], dst: &mut [MaybeUninit<u16>]) {
    assert_eq!(src.len(), dst.len());
    for (out, &byte) in dst.iter_mut().zip(src) {
        out.write(u16::from(byte));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Every length to 70 and past two blocks, at every offset within 16, with a difference at
    /// every position. Miri takes fewer offsets.
    #[test]
    fn the_first_difference_is_found_at_every_offset_and_length() {
        let offsets: &[usize] = if cfg!(miri) {
            &[0, 1, 7, 8, 15]
        } else {
            &[0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15]
        };
        for len in (0..=70).chain([127, 128, 129, 255, 256, 257, 300]) {
            for &offset in offsets {
                // Each buffer ends where its text does, so a read past it is out of bounds.
                let a: Box<[u8]> = (0..offset + len).map(|i| i as u8).collect();
                let mut b = a.clone();
                assert_eq!(first_difference(&a[offset..], &b[offset..]), None);
                let step = if cfg!(miri) && len > 16 { 11 } else { 1 };
                for at in (0..len).step_by(step).chain(len.checked_sub(1)) {
                    b[offset + at] ^= 0x80;
                    assert_eq!(first_difference(&a[offset..], &b[offset..]), Some(at));
                    // A later difference does not move the answer.
                    b[offset + len - 1] ^= 1;
                    let first = if at == len - 1 && b[offset + at] == a[offset + at] {
                        None
                    } else {
                        Some(at)
                    };
                    assert_eq!(first_difference(&a[offset..], &b[offset..]), first);
                    b.copy_from_slice(&a);
                }
            }
        }
    }

    #[test]
    fn narrowing_stops_at_the_first_unit_out_of_range() {
        for len in (0..=70usize).step_by(if cfg!(miri) { 7 } else { 1 }) {
            for limit in [0x80u16, 0x100] {
                for stop in (0..len).chain([usize::MAX]) {
                    for big in [limit, 0x0100, 0x8000, 0xD800, 0xFFFF] {
                        let mut src: Box<[u16]> =
                            (0..len).map(|i| (i as u16 * 7) % limit).collect();
                        if stop < len {
                            src[stop] = big;
                        }
                        let mut dst = vec![0xAAu8; len].into_boxed_slice();
                        let done = narrow_prefix(&src, &mut dst, limit);
                        assert_eq!(done, stop.min(len));
                        for i in 0..done {
                            assert_eq!(u16::from(dst[i]), src[i]);
                        }
                        assert!(dst[done..].iter().all(|&b| b == 0xAA));
                        if cfg!(miri) {
                            break;
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn widening_a_prefix_stops_at_the_first_byte_out_of_range() {
        for len in (0..=70usize).step_by(if cfg!(miri) { 7 } else { 1 }) {
            for limit in [0x80u16, 0x100] {
                for stop in (0..len).chain([usize::MAX]) {
                    let mut src: Box<[u8]> = (0..len).map(|i| (i * 7 % 128) as u8).collect();
                    if stop < len {
                        src[stop] = 0x80 + stop as u8 % 128;
                    }
                    let mut dst = vec![0xAAAAu16; len].into_boxed_slice();
                    let done = widen_prefix(&src, &mut dst, limit);
                    assert_eq!(done, if limit == 0x80 { stop.min(len) } else { len });
                    assert!(
                        src[..done]
                            .iter()
                            .zip(&dst)
                            .all(|(&s, &d)| u16::from(s) == d)
                    );
                    assert!(dst[done..].iter().all(|&d| d == 0xAAAA));
                }
            }
        }
    }

    /// The standard library's own decoder says what the leading well-formed text is.
    #[test]
    fn utf8_decoding_stops_where_the_well_formed_text_or_the_output_ends() {
        let edges = [
            0x00, 0x41, 0x7F, 0x80, 0x9F, 0xA0, 0xBF, 0xC0, 0xC2, 0xDF, 0xE0, 0xED, 0xEF, 0xF0,
            0xF4, 0xFF,
        ];
        let step = if cfg!(miri) { 997 } else { 1 };
        for index in (0..edges.len().pow(4)).step_by(step) {
            let mut src = vec![b'a'; index % 19];
            src.extend((0..4).map(|k| edges[index / edges.len().pow(k) % edges.len()]));
            let valid = match std::str::from_utf8(&src) {
                Ok(text) => text,
                Err(error) => std::str::from_utf8(&src[..error.valid_up_to()]).expect("valid"),
            };
            for room in [0, 1, src.len() / 2, src.len()] {
                let mut units = 0;
                let expected: String = valid
                    .chars()
                    .take_while(|c| {
                        units += c.len_utf16();
                        units <= room
                    })
                    .collect();
                let mut dst = vec![0xAAAA; room].into_boxed_slice();
                let (read, written) = decode_utf8_prefix(&src, &mut dst);
                assert_eq!(read, expected.len(), "{src:x?} {room}");
                assert!(expected.encode_utf16().eq(dst[..written].iter().copied()));
                assert!(dst[written..].iter().all(|&unit| unit == 0xAAAA));
            }
        }
    }

    #[test]
    fn utf8_encoding_stops_at_a_lone_surrogate_or_a_full_output() {
        let edges = [
            0, 0x41, 0x7F, 0x80, 0x7FF, 0x800, 0xD7FF, 0xD800, 0xDBFF, 0xDC00, 0xDFFF, 0xE000,
            0xFFFF,
        ];
        let step = if cfg!(miri) { 41 } else { 1 };
        for index in (0..edges.len().pow(3)).step_by(step) {
            let mut src = vec![u16::from(b'a'); index % 19];
            src.extend((0..3).map(|k| edges[index / edges.len().pow(k) % edges.len()]));
            let plain: Vec<char> = char::decode_utf16(src.iter().copied())
                .map_while(Result::ok)
                .collect();
            for room in 0..=src.len() + 6 {
                let mut expected = String::new();
                let mut units = 0;
                for &c in &plain {
                    if expected.len() + c.len_utf8() > room {
                        break;
                    }
                    expected.push(c);
                    units += c.len_utf16();
                }
                let mut dst = vec![0xFF; room].into_boxed_slice();
                let (read, written) = encode_utf8_prefix(&src, &mut dst);
                assert_eq!(read, units, "{src:x?} {room}");
                assert_eq!(&dst[..written], expected.as_bytes());
                assert!(dst[written..].iter().all(|&byte| byte == 0xFF));
            }
        }
    }

    #[test]
    fn widening_keeps_each_byte_s_value() {
        for len in 0..=70usize {
            let src: Box<[u8]> = (0..len).map(|i| 250u8.wrapping_add(i as u8)).collect();
            let mut dst = Box::new_uninit_slice(len);
            widen(&src, &mut dst);
            // SAFETY: `widen` initializes every unit.
            let dst = unsafe { dst.assume_init() };
            assert!(src.iter().zip(&dst).all(|(&s, &d)| u16::from(s) == d));
        }
    }
}
