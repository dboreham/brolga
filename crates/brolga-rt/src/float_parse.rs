//! `Double.parseDouble` and `Float.parseFloat`: the grammar of `Double.valueOf(String)`, with
//! correctly rounded decimal and hexadecimal significands.

use crate::gc::{
    JrtObjectHeader, runtime_class_meta, string_utf16_slice, throw_out_of_memory, with_gc_roots,
};
use crate::{Piece, fp_control, jrt_check_null, throw_builtin_with_msg, throw_builtin_with_pieces};

/// The target format of a parse.
#[derive(Clone, Copy)]
enum Format {
    Double,
    Float,
}

impl Format {
    /// Significand bits, counting the implicit leading one.
    const fn precision(self) -> u32 {
        match self {
            Format::Double => 53,
            Format::Float => 24,
        }
    }

    /// Exponent of the smallest subnormal's unit.
    const fn min_quantum(self) -> i64 {
        match self {
            Format::Double => -1074,
            Format::Float => -149,
        }
    }

    const fn max_exponent(self) -> i64 {
        match self {
            Format::Double => 1023,
            Format::Float => 127,
        }
    }
}

pub(crate) enum ParseError {
    /// Nothing but characters at or below U+0020.
    Empty,
    Malformed,
}

/// The allocator refused the copy of the input that parsing works on.
struct InputCopyRefused;

/// Inputs up to this many units are copied to the stack, longer ones to the heap.
const STACK_COPY_LEN: usize = 64;

/// Parses the trimmed text and returns the value, which for `Format::Float` is exactly
/// representable as an `f32`. The text is copied as ASCII bytes first. A long input's copy asks
/// the allocator fallibly, because the program may have exhausted it.
fn parse(units: &[u16], format: Format) -> Result<Result<f64, ParseError>, InputCopyRefused> {
    let Some(start) = units.iter().position(|&u| u > 0x20) else {
        return Ok(Err(ParseError::Empty));
    };
    let end = units
        .iter()
        .rposition(|&u| u > 0x20)
        .expect("a unit above U+0020")
        + 1;
    let trimmed = &units[start..end];
    let mut stack = [0u8; STACK_COPY_LEN];
    let mut heap = Vec::new();
    let text = if trimmed.len() <= STACK_COPY_LEN {
        &mut stack[..trimmed.len()]
    } else {
        heap.try_reserve_exact(trimmed.len())
            .map_err(|_| InputCopyRefused)?;
        heap.resize(trimmed.len(), 0);
        &mut heap[..]
    };
    for (byte, &unit) in text.iter_mut().zip(trimmed) {
        match u8::try_from(unit) {
            Ok(ascii) if ascii.is_ascii() => *byte = ascii,
            _ => return Ok(Err(ParseError::Malformed)),
        }
    }
    Ok(parse_ascii(text, format))
}

/// Parses trimmed ASCII text.
fn parse_ascii(text: &[u8], format: Format) -> Result<f64, ParseError> {
    let (negative, body) = match text.split_first() {
        Some((b'-', rest)) => (true, rest),
        Some((b'+', rest)) => (false, rest),
        _ => (false, text),
    };
    // Negation flips the sign bit. A multiplication by -1 would compute, and could lose a
    // subnormal under settings that a call to C left.
    let signed = |magnitude: f64| if negative { -magnitude } else { magnitude };
    match body {
        b"NaN" => return Ok(f64::NAN),
        b"Infinity" => return Ok(signed(f64::INFINITY)),
        _ => {}
    }
    let body = match body.last() {
        Some(b'f' | b'F' | b'd' | b'D') => &body[..body.len() - 1],
        _ => body,
    };
    let magnitude = match body {
        [b'0', b'x' | b'X', rest @ ..] => parse_hex(rest, format)?,
        _ => parse_decimal(body, format)?,
    };
    Ok(signed(magnitude))
}

fn digits(text: &[u8], pred: fn(&u8) -> bool) -> usize {
    text.iter().take_while(|c| pred(c)).count()
}

/// `Digits [. Digits] [ExponentPart]` or `. Digits [ExponentPart]`, unsigned.
fn parse_decimal(text: &[u8], format: Format) -> Result<f64, ParseError> {
    let int_len = digits(text, u8::is_ascii_digit);
    let mut pos = int_len;
    let mut frac_len = 0;
    if text.get(pos) == Some(&b'.') {
        frac_len = digits(&text[pos + 1..], u8::is_ascii_digit);
        pos += 1 + frac_len;
    }
    if int_len + frac_len == 0 {
        return Err(ParseError::Malformed);
    }
    if matches!(text.get(pos), Some(b'e' | b'E')) {
        pos += 1;
        if matches!(text.get(pos), Some(b'+' | b'-')) {
            pos += 1;
        }
        let exp_len = digits(&text[pos..], u8::is_ascii_digit);
        if exp_len == 0 {
            return Err(ParseError::Malformed);
        }
        pos += exp_len;
    }
    if pos != text.len() {
        return Err(ParseError::Malformed);
    }
    // The text is now a decimal literal that Rust's correctly rounded parser accepts as is. It
    // computes short ones with `double`s, so it rounds correctly only when the processor rounds
    // to nearest.
    let literal = std::str::from_utf8(text).expect("ASCII");
    let value = match format {
        Format::Double => fp_control::in_ieee(|| literal.parse::<f64>()),
        Format::Float => fp_control::in_ieee(|| literal.parse::<f32>().map(f64::from)),
    };
    Ok(value.expect("validated decimal literal"))
}

/// The part after `0x`: `HexDigits [. HexDigits] BinaryExponent`, unsigned.
fn parse_hex(text: &[u8], format: Format) -> Result<f64, ParseError> {
    let int_len = digits(text, u8::is_ascii_hexdigit);
    let mut pos = int_len;
    let mut frac = &text[..0];
    if text.get(pos) == Some(&b'.') {
        let frac_len = digits(&text[pos + 1..], u8::is_ascii_hexdigit);
        frac = &text[pos + 1..pos + 1 + frac_len];
        pos += 1 + frac_len;
    }
    if int_len + frac.len() == 0 || !matches!(text.get(pos), Some(b'p' | b'P')) {
        return Err(ParseError::Malformed);
    }
    pos += 1;
    let exp_negative = match text.get(pos) {
        Some(b'-') => {
            pos += 1;
            true
        }
        Some(b'+') => {
            pos += 1;
            false
        }
        _ => false,
    };
    let exp_digits = &text[pos..];
    if exp_digits.is_empty() || !exp_digits.iter().all(u8::is_ascii_digit) {
        return Err(ParseError::Malformed);
    }
    // Exponents beyond this bound overflow or underflow every significand alike.
    const EXP_BOUND: i64 = 1 << 20;
    let exponent = exp_digits.iter().fold(0i64, |acc, &d| {
        (acc * 10 + i64::from(d - b'0')).min(EXP_BOUND)
    });
    let exponent = if exp_negative { -exponent } else { exponent };

    // Collect the significand into 60 bits; later nonzero digits only set the sticky bit.
    let mut mantissa: u64 = 0;
    let mut scale: i64 = exponent - 4 * frac.len() as i64;
    let mut sticky = false;
    let all_digits = text[..int_len].iter().chain(frac);
    for &d in all_digits.skip_while(|&&d| d == b'0') {
        let value = u64::from(char::from(d).to_digit(16).expect("hex digit"));
        if mantissa >> 56 == 0 {
            mantissa = mantissa << 4 | value;
        } else {
            sticky |= value != 0;
            scale += 4;
        }
    }
    Ok(round_binary(mantissa, scale, sticky, format))
}

/// Rounds `mantissa * 2^scale`, plus a nonzero amount below its last bit when `sticky`, to the
/// nearest value of `format`, ties to even.
fn round_binary(mantissa: u64, scale: i64, sticky: bool, format: Format) -> f64 {
    if mantissa == 0 {
        return 0.0;
    }
    let precision = i64::from(format.precision());
    let top = scale + 63 - i64::from(mantissa.leading_zeros());
    let quantum = (top - (precision - 1)).max(format.min_quantum());
    let shift = quantum - scale;
    let (mut significand, mut quantum) = if shift <= 0 {
        (mantissa << -shift, quantum)
    } else if shift >= 128 {
        (0, quantum)
    } else {
        let wide = u128::from(mantissa);
        let kept = wide >> shift;
        let rest = wide & ((1u128 << shift) - 1);
        let half = 1u128 << (shift - 1);
        let round_up = rest > half || (rest == half && (sticky || kept & 1 == 1));
        (kept as u64 + u64::from(round_up), quantum)
    };
    if significand >> precision != 0 {
        significand >>= 1;
        quantum += 1;
    }
    if significand == 0 {
        return 0.0;
    }
    let top = quantum + 63 - i64::from(significand.leading_zeros());
    if top > format.max_exponent() {
        return f64::INFINITY;
    }
    let fraction_bits = precision - 1;
    let biased = if significand >> fraction_bits == 0 {
        0
    } else {
        quantum + fraction_bits + format.max_exponent()
    } as u64;
    let fraction = significand & ((1u64 << fraction_bits) - 1);
    match format {
        Format::Double => f64::from_bits(biased << 52 | fraction),
        Format::Float => {
            fp_control::in_ieee(|| f64::from(f32::from_bits((biased << 23 | fraction) as u32)))
        }
    }
}

/// The most input units a message shows, as on the JVM. A longer input shows its first
/// `HEAD_UNITS`, `ELISION`, and its last `TAIL_UNITS`, cut at unit offsets whatever they split.
const MESSAGE_INPUT_UNITS: usize = 1000;
const ELISION: &str = " ... ";
const HEAD_UNITS: usize = (MESSAGE_INPUT_UNITS - ELISION.len()) / 2;
const TAIL_UNITS: usize = MESSAGE_INPUT_UNITS - ELISION.len() - HEAD_UNITS;

/// Parses `s` or leaves a pending exception and returns 0.
///
/// # Safety
/// If non-null, `s` must point to a valid `JrtStringHeader`.
unsafe fn parse_string(s: *const JrtObjectHeader, format: Format) -> f64 {
    if jrt_check_null(s) == 0 {
        return 0.0;
    }
    // SAFETY: `s` is a non-null `JrtStringHeader`.
    let units = unsafe { string_utf16_slice(s) };
    match parse(units, format) {
        Ok(Ok(value)) => value,
        Ok(Err(err)) => {
            // SAFETY: `s` is a non-null `JrtStringHeader`.
            unsafe { throw_number_format(s, err) };
            0.0
        }
        Err(InputCopyRefused) => {
            throw_out_of_memory();
            0.0
        }
    }
}

/// Sets the pending `NumberFormatException` for the string `s`, which `parse` rejected.
///
/// # Safety
/// `s` must point to a valid `JrtStringHeader`.
pub(crate) unsafe fn throw_number_format(s: *const JrtObjectHeader, err: ParseError) {
    let nfe = runtime_class_meta(|m| m.nfe);
    match err {
        ParseError::Empty => throw_builtin_with_msg(
            nfe,
            "java.lang.NumberFormatException",
            Some(format_args!("empty String")),
        ),
        // The message reads `s` after allocations that can collect, so `s` stays rooted until the
        // message is written. The collector does not move objects.
        ParseError::Malformed => with_gc_roots([s.cast_mut()], |_| {
            // SAFETY: Caller guarantees a valid string, which the root keeps alive.
            let units = unsafe { string_utf16_slice(s) };
            let (head, elision, tail) = if units.len() <= MESSAGE_INPUT_UNITS {
                (units, "", &units[..0])
            } else {
                (
                    &units[..HEAD_UNITS],
                    ELISION,
                    &units[units.len() - TAIL_UNITS..],
                )
            };
            throw_builtin_with_pieces(
                nfe,
                "java.lang.NumberFormatException",
                &[
                    Piece::Text("For input string: \""),
                    Piece::Units(head),
                    Piece::Text(elision),
                    Piece::Units(tail),
                    Piece::Text("\""),
                ],
            );
        }),
    }
}

/// `Double.parseDouble(String)`.
///
/// # Safety
/// If non-null, `s` must point to a valid `JrtStringHeader`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_parse_double(s: *const JrtObjectHeader) -> f64 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_parse_double);
    // SAFETY: Forwarded caller guarantee.
    unsafe { parse_string(s, Format::Double) }
}

/// `Float.parseFloat(String)`.
///
/// # Safety
/// If non-null, `s` must point to a valid `JrtStringHeader`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_parse_float(s: *const JrtObjectHeader) -> f32 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_parse_float);
    // SAFETY: Forwarded caller guarantee.
    let value = unsafe { parse_string(s, Format::Float) };
    // A subnormal `float` is a normal `double`, which flush-to-zero would drop here.
    fp_control::in_ieee(|| value as f32)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn double(s: &str) -> Option<u64> {
        let units: Vec<u16> = s.encode_utf16().collect();
        parse(&units, Format::Double)
            .ok()
            .expect("a test allocation succeeds")
            .ok()
            .map(f64::to_bits)
    }

    fn float(s: &str) -> Option<u32> {
        let units: Vec<u16> = s.encode_utf16().collect();
        parse(&units, Format::Float)
            .ok()
            .expect("a test allocation succeeds")
            .ok()
            .map(|v| (v as f32).to_bits())
    }

    #[test]
    fn parses_like_the_jdk() {
        assert_eq!(double("1e5f "), Some(100000f64.to_bits()));
        assert_eq!(double("-0x1p-1074"), Some(0x8000000000000001));
        assert_eq!(
            double("0x1.fffffffffffff7ffffp1023"),
            Some(0x7fefffffffffffff)
        );
        assert_eq!(
            double("0x1.0000000000000800000000001p0"),
            Some(0x3ff0000000000001)
        );
        assert_eq!(double("0x0.00000000000008p-1022"), Some(0));
        assert_eq!(double("0x1p-1075"), Some(0));
        assert_eq!(double("0x1.0000000001p-1075"), Some(1));
        assert_eq!(double("0x1.8p-1074"), Some(2));
        assert_eq!(double("0x1.4p-1074"), Some(1));
        assert_eq!(double("0x1p1024"), Some(f64::INFINITY.to_bits()));
        assert_eq!(double("1e2147483648"), Some(f64::INFINITY.to_bits()));
        assert_eq!(double("2.2250738585072011e-308"), Some(0xfffffffffffff));
        assert_eq!(double("\u{0} 1 \u{0}"), Some(1f64.to_bits()));
        assert_eq!(double("0x.1p4"), Some(1f64.to_bits()));
        assert_eq!(float("0x1.ffffffp127"), Some(0x7f800000));
        assert_eq!(float("0x1.fffffefp127"), Some(0x7f7fffff));
        assert_eq!(float("0x1.000001p-150"), Some(1));
        assert_eq!(float("0x1.7ffffep-149"), Some(1));
        assert_eq!(float("7.006492321624086e-46"), Some(1));
        assert_eq!(float("1.00000005960464477539062500001"), Some(0x3f800001));
        for bad in [
            "0x",
            "0x.p1",
            "0xp1",
            "0x1p",
            "1f5",
            "1.0e1.0",
            ".e1",
            "00x1p1",
            "1E",
            "e1",
            "1d1",
            "1dd",
            "-.e",
            "\u{661}",
            "1_0",
            "1 2",
            "Infinityd",
            "infinity",
            "\u{a0}1.5",
        ] {
            assert_eq!(double(bad), None, "{bad}");
        }
    }
}
