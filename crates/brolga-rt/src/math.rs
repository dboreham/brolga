//! Natives of `java.lang.Math`, `StrictMath`, `Float` and `Double`.
//!
//! `Math`'s floating-point functions come from the `libm` crate, which ports musl, FreeBSD's
//! msun and CORE-MATH. The `StrictMath` functions whose results `libm` does not match come from
//! the fdlibm port in `crate::fdlibm`; the API defines `StrictMath` by fdlibm's results.

macro_rules! unary {
    ($($name:ident => $f:path),* $(,)?) => {
        $(
            #[unsafe(no_mangle)]
            pub extern "C" fn $name(a: f64) -> f64 {
                $f(a)
            }
        )*
    };
}

macro_rules! binary {
    ($($name:ident => $f:path),* $(,)?) => {
        $(
            #[unsafe(no_mangle)]
            pub extern "C" fn $name(a: f64, b: f64) -> f64 {
                $f(a, b)
            }
        )*
    };
}

unary!(
    jrt_math_sin => libm::sin,
    jrt_math_cos => libm::cos,
    jrt_math_tan => libm::tan,
    jrt_math_asin => libm::asin,
    jrt_math_acos => libm::acos,
    jrt_math_atan => libm::atan,
    jrt_math_exp => libm::exp,
    jrt_math_log => libm::log,
    jrt_math_log10 => libm::log10,
    jrt_math_sqrt => libm::sqrt,
    jrt_math_cbrt => libm::cbrt,
    jrt_math_ceil => libm::ceil,
    jrt_math_floor => libm::floor,
    jrt_math_rint => libm::rint,
    jrt_math_sinh => libm::sinh,
    jrt_math_cosh => libm::cosh,
    jrt_math_tanh => libm::tanh,
    jrt_math_expm1 => libm::expm1,
    jrt_math_log1p => libm::log1p,
);

unary!(
    jrt_strictmath_sin => crate::fdlibm::sin,
    jrt_strictmath_cos => crate::fdlibm::cos,
    jrt_strictmath_tan => crate::fdlibm::tan,
    jrt_strictmath_log => crate::fdlibm::log,
    jrt_strictmath_log10 => crate::fdlibm::log10,
    jrt_strictmath_log1p => crate::fdlibm::log1p,
    jrt_strictmath_sinh => crate::fdlibm::sinh,
    jrt_strictmath_cosh => crate::fdlibm::cosh,
    jrt_strictmath_tanh => crate::fdlibm::tanh,
    jrt_strictmath_cbrt => crate::fdlibm::cbrt,
);

binary!(
    jrt_strictmath_atan2 => crate::fdlibm::atan2,
    jrt_strictmath_hypot => crate::fdlibm::hypot,
);

binary!(
    jrt_math_ieee_remainder => libm::remainder,
    jrt_math_atan2 => libm::atan2,
    jrt_math_hypot => libm::hypot,
);

/// `pow` with Java's special cases, which follow fdlibm where C99 differs: a NaN exponent gives
/// NaN even for a base of 1, and a base of magnitude 1 with an infinite exponent gives NaN.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_math_pow(x: f64, y: f64) -> f64 {
    if y.is_nan() || (x.abs() == 1.0 && y.is_infinite()) {
        return f64::NAN;
    }
    libm::pow(x, y)
}

#[unsafe(no_mangle)]
pub extern "C" fn jrt_double_to_raw_long_bits(value: f64) -> i64 {
    value.to_bits() as i64
}

#[unsafe(no_mangle)]
pub extern "C" fn jrt_long_bits_to_double(bits: i64) -> f64 {
    f64::from_bits(bits as u64)
}

#[unsafe(no_mangle)]
pub extern "C" fn jrt_float_to_raw_int_bits(value: f32) -> i32 {
    value.to_bits() as i32
}

#[unsafe(no_mangle)]
pub extern "C" fn jrt_int_bits_to_float(bits: i32) -> f32 {
    f32::from_bits(bits as u32)
}

/// `sin`, `cos` and `tan` for a program that calls C, whose rounding mode C can have changed.
/// `libm` finds the multiple of π/2 to take from their argument by adding and subtracting a large
/// number, which needs round-to-nearest. In another mode the rest falls outside the range of its
/// polynomials, and the result can be wrong in its first digit. So they round to nearest whatever
/// the mode. Other programs call the entries above, which don't ask.
macro_rules! to_nearest {
    ($($name:ident => $f:path),* $(,)?) => {
        $(
            #[unsafe(no_mangle)]
            pub extern "C" fn $name(a: f64) -> f64 {
                crate::fp_control::in_ieee(|| $f(a))
            }
        )*
    };
}

to_nearest!(
    jrt_math_sin_c_calls => libm::sin,
    jrt_math_cos_c_calls => libm::cos,
    jrt_math_tan_c_calls => libm::tan,
);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[cfg_attr(miri, ignore = "libm uses inline assembly on x86_64")]
    fn exact_functions_match_ieee() {
        assert_eq!(jrt_math_sqrt(2.0), 2.0_f64.sqrt());
        assert_eq!(jrt_math_rint(2.5), 2.0);
        assert_eq!(jrt_math_rint(-0.5).to_bits(), (-0.0_f64).to_bits());
        assert_eq!(jrt_math_floor(-0.5), -1.0);
        assert_eq!(jrt_math_ceil(-0.5).to_bits(), (-0.0_f64).to_bits());
        assert_eq!(jrt_math_ieee_remainder(5.0, 3.0), -1.0);
        assert!(jrt_math_sqrt(-1.0).is_nan());
    }

    #[test]
    #[cfg_attr(miri, ignore = "libm uses inline assembly on x86_64")]
    fn pow_follows_java_not_c99() {
        assert!(jrt_math_pow(1.0, f64::NAN).is_nan());
        assert!(jrt_math_pow(1.0, f64::INFINITY).is_nan());
        assert!(jrt_math_pow(-1.0, f64::NEG_INFINITY).is_nan());
        assert_eq!(jrt_math_pow(f64::NAN, 0.0), 1.0);
        assert_eq!(jrt_math_pow(2.0, 10.0), 1024.0);
    }

    #[test]
    fn raw_bits_keep_nan_payloads() {
        let nan = 0x7ff8_0000_0000_1234_i64;
        assert_eq!(
            jrt_double_to_raw_long_bits(jrt_long_bits_to_double(nan)),
            nan
        );
        let fnan = 0x7fc0_1234_i32;
        assert_eq!(jrt_float_to_raw_int_bits(jrt_int_bits_to_float(fnan)), fnan);
    }
}
