import java.util.function.Supplier;

/**
 * Math.min, max and clamp, and the double operations on widened floats that are narrowed at once,
 * over every pair of a table of special values, with constant and with run-time operands. Prints
 * raw bits, and "NaN" for any NaN, whose bits the API leaves open.
 */
public class FloatOps {
    interface FloatOp {
        float apply(float a, float b);
    }

    interface DoubleOp {
        double apply(double a, double b);
    }

    static final StringBuilder line = new StringBuilder();

    static void put(float r) {
        if (Float.isNaN(r)) {
            line.append(" NaN");
        } else {
            line.append(' ').append(Integer.toHexString(Float.floatToRawIntBits(r)));
        }
    }

    static void put(double r) {
        if (Double.isNaN(r)) {
            line.append(" NaN");
        } else {
            line.append(' ').append(Long.toHexString(Double.doubleToRawLongBits(r)));
        }
    }

    static void end(String name) {
        System.out.println(name + line);
        line.setLength(0);
    }

    static void clamped(Supplier<?> call) {
        try {
            Object r = call.get();
            if (r instanceof Float f) {
                put((float) f);
            } else {
                put((double) (Double) r);
            }
        } catch (IllegalArgumentException e) {
            line.append(' ').append(e.getMessage());
        }
    }

    static final float[] FLOATS = new float[23];

    static void fillFloats() {
        FLOATS[0] = 0.0f;
        FLOATS[1] = -0.0f;
        FLOATS[2] = 1.0f;
        FLOATS[3] = -1.0f;
        FLOATS[4] = Float.POSITIVE_INFINITY;
        FLOATS[5] = Float.NEGATIVE_INFINITY;
        FLOATS[6] = Float.MAX_VALUE;
        FLOATS[7] = -Float.MAX_VALUE;
        FLOATS[8] = Float.MIN_VALUE;
        FLOATS[9] = -Float.MIN_VALUE;
        FLOATS[10] = Float.MIN_NORMAL;
        FLOATS[11] = 0x0.fffffep-126f;
        FLOATS[12] = Float.NaN;
        FLOATS[13] = Float.intBitsToFloat(0x7fc01234);
        FLOATS[14] = Float.intBitsToFloat(0xffc00000);
        FLOATS[15] = Float.intBitsToFloat(0x7f800001);
        FLOATS[16] = 0x1.000002p0f;
        FLOATS[17] = 0x1.fffffep-1f;
        FLOATS[18] = 0.5f;
        FLOATS[19] = -0.5f;
        FLOATS[20] = 1.5f;
        FLOATS[21] = -2.5f;
        FLOATS[22] = 3.0f;
    }

    static void floatPairs() {
        for (float x : FLOATS) {
            for (float y : FLOATS) {
                put(Math.max(x, y));
                put(Math.max(y, x));
                put(Math.min(x, y));
                put(Math.min(y, x));
                put(StrictMath.max(x, y));
                put(StrictMath.min(x, y));
                put(Float.max(x, y));
                put(Float.min(x, y));
                // One operand read twice.
                put(Math.max(x, x));
                put(Math.min(y, y));
            }
            end("float pairs");
        }
        FloatOp max = Math::max;
        FloatOp min = Math::min;
        for (float x : FLOATS) {
            for (float y : FLOATS) {
                put(max.apply(x, y));
                put(min.apply(x, y));
            }
            end("float references");
        }
        float high = Float.NEGATIVE_INFINITY;
        float low = Float.POSITIVE_INFINITY;
        for (float x : FLOATS) {
            high = Math.max(high, x);
            low = Math.min(x, low);
            put(high);
            put(low);
        }
        for (int i = FLOATS.length - 1; i >= 0; i--) {
            high = Math.max(FLOATS[i], -high);
            low = Math.min(-low, FLOATS[i]);
            put(high);
            put(low);
        }
        end("float running");
    }

    static void floatConstant0(float x) {
        put(Math.max(x, 0.0f));
        put(Math.max(0.0f, x));
        put(Math.min(x, 0.0f));
        put(Math.min(0.0f, x));
    }

    static void floatConstant1(float x) {
        put(Math.max(x, -0.0f));
        put(Math.max(-0.0f, x));
        put(Math.min(x, -0.0f));
        put(Math.min(-0.0f, x));
    }

    static void floatConstant2(float x) {
        put(Math.max(x, 1.0f));
        put(Math.max(1.0f, x));
        put(Math.min(x, 1.0f));
        put(Math.min(1.0f, x));
    }

    static void floatConstant3(float x) {
        put(Math.max(x, -1.0f));
        put(Math.max(-1.0f, x));
        put(Math.min(x, -1.0f));
        put(Math.min(-1.0f, x));
    }

    static void floatConstant4(float x) {
        put(Math.max(x, Float.POSITIVE_INFINITY));
        put(Math.max(Float.POSITIVE_INFINITY, x));
        put(Math.min(x, Float.POSITIVE_INFINITY));
        put(Math.min(Float.POSITIVE_INFINITY, x));
    }

    static void floatConstant5(float x) {
        put(Math.max(x, Float.NEGATIVE_INFINITY));
        put(Math.max(Float.NEGATIVE_INFINITY, x));
        put(Math.min(x, Float.NEGATIVE_INFINITY));
        put(Math.min(Float.NEGATIVE_INFINITY, x));
    }

    static void floatConstant6(float x) {
        put(Math.max(x, Float.MAX_VALUE));
        put(Math.max(Float.MAX_VALUE, x));
        put(Math.min(x, Float.MAX_VALUE));
        put(Math.min(Float.MAX_VALUE, x));
    }

    static void floatConstant7(float x) {
        put(Math.max(x, -Float.MAX_VALUE));
        put(Math.max(-Float.MAX_VALUE, x));
        put(Math.min(x, -Float.MAX_VALUE));
        put(Math.min(-Float.MAX_VALUE, x));
    }

    static void floatConstant8(float x) {
        put(Math.max(x, Float.MIN_VALUE));
        put(Math.max(Float.MIN_VALUE, x));
        put(Math.min(x, Float.MIN_VALUE));
        put(Math.min(Float.MIN_VALUE, x));
    }

    static void floatConstant9(float x) {
        put(Math.max(x, -Float.MIN_VALUE));
        put(Math.max(-Float.MIN_VALUE, x));
        put(Math.min(x, -Float.MIN_VALUE));
        put(Math.min(-Float.MIN_VALUE, x));
    }

    static void floatConstant10(float x) {
        put(Math.max(x, Float.MIN_NORMAL));
        put(Math.max(Float.MIN_NORMAL, x));
        put(Math.min(x, Float.MIN_NORMAL));
        put(Math.min(Float.MIN_NORMAL, x));
    }

    static void floatConstant11(float x) {
        put(Math.max(x, 0x0.fffffep-126f));
        put(Math.max(0x0.fffffep-126f, x));
        put(Math.min(x, 0x0.fffffep-126f));
        put(Math.min(0x0.fffffep-126f, x));
    }

    static void floatConstant12(float x) {
        put(Math.max(x, Float.NaN));
        put(Math.max(Float.NaN, x));
        put(Math.min(x, Float.NaN));
        put(Math.min(Float.NaN, x));
    }

    static void floatConstant13(float x) {
        put(Math.max(x, Float.intBitsToFloat(0x7fc01234)));
        put(Math.max(Float.intBitsToFloat(0x7fc01234), x));
        put(Math.min(x, Float.intBitsToFloat(0x7fc01234)));
        put(Math.min(Float.intBitsToFloat(0x7fc01234), x));
    }

    static void floatConstant14(float x) {
        put(Math.max(x, Float.intBitsToFloat(0xffc00000)));
        put(Math.max(Float.intBitsToFloat(0xffc00000), x));
        put(Math.min(x, Float.intBitsToFloat(0xffc00000)));
        put(Math.min(Float.intBitsToFloat(0xffc00000), x));
    }

    static void floatConstant15(float x) {
        put(Math.max(x, Float.intBitsToFloat(0x7f800001)));
        put(Math.max(Float.intBitsToFloat(0x7f800001), x));
        put(Math.min(x, Float.intBitsToFloat(0x7f800001)));
        put(Math.min(Float.intBitsToFloat(0x7f800001), x));
    }

    static void floatConstant16(float x) {
        put(Math.max(x, 0x1.000002p0f));
        put(Math.max(0x1.000002p0f, x));
        put(Math.min(x, 0x1.000002p0f));
        put(Math.min(0x1.000002p0f, x));
    }

    static void floatConstant17(float x) {
        put(Math.max(x, 0x1.fffffep-1f));
        put(Math.max(0x1.fffffep-1f, x));
        put(Math.min(x, 0x1.fffffep-1f));
        put(Math.min(0x1.fffffep-1f, x));
    }

    static void floatConstant18(float x) {
        put(Math.max(x, 0.5f));
        put(Math.max(0.5f, x));
        put(Math.min(x, 0.5f));
        put(Math.min(0.5f, x));
    }

    static void floatConstant19(float x) {
        put(Math.max(x, -0.5f));
        put(Math.max(-0.5f, x));
        put(Math.min(x, -0.5f));
        put(Math.min(-0.5f, x));
    }

    static void floatConstant20(float x) {
        put(Math.max(x, 1.5f));
        put(Math.max(1.5f, x));
        put(Math.min(x, 1.5f));
        put(Math.min(1.5f, x));
    }

    static void floatConstant21(float x) {
        put(Math.max(x, -2.5f));
        put(Math.max(-2.5f, x));
        put(Math.min(x, -2.5f));
        put(Math.min(-2.5f, x));
    }

    static void floatConstant22(float x) {
        put(Math.max(x, 3.0f));
        put(Math.max(3.0f, x));
        put(Math.min(x, 3.0f));
        put(Math.min(3.0f, x));
    }

    static void floatConstants() {
        for (float x : FLOATS) {
            floatConstant0(x);
        }
        end("float constant 0");
        for (float x : FLOATS) {
            floatConstant1(x);
        }
        end("float constant 1");
        for (float x : FLOATS) {
            floatConstant2(x);
        }
        end("float constant 2");
        for (float x : FLOATS) {
            floatConstant3(x);
        }
        end("float constant 3");
        for (float x : FLOATS) {
            floatConstant4(x);
        }
        end("float constant 4");
        for (float x : FLOATS) {
            floatConstant5(x);
        }
        end("float constant 5");
        for (float x : FLOATS) {
            floatConstant6(x);
        }
        end("float constant 6");
        for (float x : FLOATS) {
            floatConstant7(x);
        }
        end("float constant 7");
        for (float x : FLOATS) {
            floatConstant8(x);
        }
        end("float constant 8");
        for (float x : FLOATS) {
            floatConstant9(x);
        }
        end("float constant 9");
        for (float x : FLOATS) {
            floatConstant10(x);
        }
        end("float constant 10");
        for (float x : FLOATS) {
            floatConstant11(x);
        }
        end("float constant 11");
        for (float x : FLOATS) {
            floatConstant12(x);
        }
        end("float constant 12");
        for (float x : FLOATS) {
            floatConstant13(x);
        }
        end("float constant 13");
        for (float x : FLOATS) {
            floatConstant14(x);
        }
        end("float constant 14");
        for (float x : FLOATS) {
            floatConstant15(x);
        }
        end("float constant 15");
        for (float x : FLOATS) {
            floatConstant16(x);
        }
        end("float constant 16");
        for (float x : FLOATS) {
            floatConstant17(x);
        }
        end("float constant 17");
        for (float x : FLOATS) {
            floatConstant18(x);
        }
        end("float constant 18");
        for (float x : FLOATS) {
            floatConstant19(x);
        }
        end("float constant 19");
        for (float x : FLOATS) {
            floatConstant20(x);
        }
        end("float constant 20");
        for (float x : FLOATS) {
            floatConstant21(x);
        }
        end("float constant 21");
        for (float x : FLOATS) {
            floatConstant22(x);
        }
        end("float constant 22");
    }

    static void floatClamps() {
        for (float x : FLOATS) {
            for (float lo : FLOATS) {
                for (float hi : FLOATS) {
                    clamped(() -> Math.clamp(x, lo, hi));
                }
                end("float clamp");
            }
        }
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, -0.0f, 0.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 0.0f, 0.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, -0.0f, -0.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, -1.0f, 1.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 0.5f, 3.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, -2.5f, -0.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 0.0f, Float.MIN_VALUE));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 0.0f, -0.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 1.0f, -1.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, Float.NaN, 1.0f));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
        for (float x : FLOATS) {
            try {
                put(Math.clamp(x, 0.0f, Float.NaN));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("float clamp constant bounds");
    }

    static final double[] DOUBLES = new double[23];

    static void fillDoubles() {
        DOUBLES[0] = 0.0;
        DOUBLES[1] = -0.0;
        DOUBLES[2] = 1.0;
        DOUBLES[3] = -1.0;
        DOUBLES[4] = Double.POSITIVE_INFINITY;
        DOUBLES[5] = Double.NEGATIVE_INFINITY;
        DOUBLES[6] = Double.MAX_VALUE;
        DOUBLES[7] = -Double.MAX_VALUE;
        DOUBLES[8] = Double.MIN_VALUE;
        DOUBLES[9] = -Double.MIN_VALUE;
        DOUBLES[10] = Double.MIN_NORMAL;
        DOUBLES[11] = 0x0.fffffffffffffp-1022;
        DOUBLES[12] = Double.NaN;
        DOUBLES[13] = Double.longBitsToDouble(0x7ff8000000001234L);
        DOUBLES[14] = Double.longBitsToDouble(0xfff8000000000000L);
        DOUBLES[15] = Double.longBitsToDouble(0x7ff0000000000001L);
        DOUBLES[16] = 0x1.0000000000001p0;
        DOUBLES[17] = 0x1.fffffffffffffp-1;
        DOUBLES[18] = 0.5;
        DOUBLES[19] = -0.5;
        DOUBLES[20] = 1.5;
        DOUBLES[21] = -2.5;
        DOUBLES[22] = 3.0;
    }

    static void doublePairs() {
        for (double x : DOUBLES) {
            for (double y : DOUBLES) {
                put(Math.max(x, y));
                put(Math.max(y, x));
                put(Math.min(x, y));
                put(Math.min(y, x));
                put(StrictMath.max(x, y));
                put(StrictMath.min(x, y));
                put(Double.max(x, y));
                put(Double.min(x, y));
                // One operand read twice.
                put(Math.max(x, x));
                put(Math.min(y, y));
            }
            end("double pairs");
        }
        DoubleOp max = Math::max;
        DoubleOp min = Math::min;
        for (double x : DOUBLES) {
            for (double y : DOUBLES) {
                put(max.apply(x, y));
                put(min.apply(x, y));
            }
            end("double references");
        }
        double high = Double.NEGATIVE_INFINITY;
        double low = Double.POSITIVE_INFINITY;
        for (double x : DOUBLES) {
            high = Math.max(high, x);
            low = Math.min(x, low);
            put(high);
            put(low);
        }
        for (int i = DOUBLES.length - 1; i >= 0; i--) {
            high = Math.max(DOUBLES[i], -high);
            low = Math.min(-low, DOUBLES[i]);
            put(high);
            put(low);
        }
        end("double running");
    }

    static void doubleConstant0(double x) {
        put(Math.max(x, 0.0));
        put(Math.max(0.0, x));
        put(Math.min(x, 0.0));
        put(Math.min(0.0, x));
    }

    static void doubleConstant1(double x) {
        put(Math.max(x, -0.0));
        put(Math.max(-0.0, x));
        put(Math.min(x, -0.0));
        put(Math.min(-0.0, x));
    }

    static void doubleConstant2(double x) {
        put(Math.max(x, 1.0));
        put(Math.max(1.0, x));
        put(Math.min(x, 1.0));
        put(Math.min(1.0, x));
    }

    static void doubleConstant3(double x) {
        put(Math.max(x, -1.0));
        put(Math.max(-1.0, x));
        put(Math.min(x, -1.0));
        put(Math.min(-1.0, x));
    }

    static void doubleConstant4(double x) {
        put(Math.max(x, Double.POSITIVE_INFINITY));
        put(Math.max(Double.POSITIVE_INFINITY, x));
        put(Math.min(x, Double.POSITIVE_INFINITY));
        put(Math.min(Double.POSITIVE_INFINITY, x));
    }

    static void doubleConstant5(double x) {
        put(Math.max(x, Double.NEGATIVE_INFINITY));
        put(Math.max(Double.NEGATIVE_INFINITY, x));
        put(Math.min(x, Double.NEGATIVE_INFINITY));
        put(Math.min(Double.NEGATIVE_INFINITY, x));
    }

    static void doubleConstant6(double x) {
        put(Math.max(x, Double.MAX_VALUE));
        put(Math.max(Double.MAX_VALUE, x));
        put(Math.min(x, Double.MAX_VALUE));
        put(Math.min(Double.MAX_VALUE, x));
    }

    static void doubleConstant7(double x) {
        put(Math.max(x, -Double.MAX_VALUE));
        put(Math.max(-Double.MAX_VALUE, x));
        put(Math.min(x, -Double.MAX_VALUE));
        put(Math.min(-Double.MAX_VALUE, x));
    }

    static void doubleConstant8(double x) {
        put(Math.max(x, Double.MIN_VALUE));
        put(Math.max(Double.MIN_VALUE, x));
        put(Math.min(x, Double.MIN_VALUE));
        put(Math.min(Double.MIN_VALUE, x));
    }

    static void doubleConstant9(double x) {
        put(Math.max(x, -Double.MIN_VALUE));
        put(Math.max(-Double.MIN_VALUE, x));
        put(Math.min(x, -Double.MIN_VALUE));
        put(Math.min(-Double.MIN_VALUE, x));
    }

    static void doubleConstant10(double x) {
        put(Math.max(x, Double.MIN_NORMAL));
        put(Math.max(Double.MIN_NORMAL, x));
        put(Math.min(x, Double.MIN_NORMAL));
        put(Math.min(Double.MIN_NORMAL, x));
    }

    static void doubleConstant11(double x) {
        put(Math.max(x, 0x0.fffffffffffffp-1022));
        put(Math.max(0x0.fffffffffffffp-1022, x));
        put(Math.min(x, 0x0.fffffffffffffp-1022));
        put(Math.min(0x0.fffffffffffffp-1022, x));
    }

    static void doubleConstant12(double x) {
        put(Math.max(x, Double.NaN));
        put(Math.max(Double.NaN, x));
        put(Math.min(x, Double.NaN));
        put(Math.min(Double.NaN, x));
    }

    static void doubleConstant13(double x) {
        put(Math.max(x, Double.longBitsToDouble(0x7ff8000000001234L)));
        put(Math.max(Double.longBitsToDouble(0x7ff8000000001234L), x));
        put(Math.min(x, Double.longBitsToDouble(0x7ff8000000001234L)));
        put(Math.min(Double.longBitsToDouble(0x7ff8000000001234L), x));
    }

    static void doubleConstant14(double x) {
        put(Math.max(x, Double.longBitsToDouble(0xfff8000000000000L)));
        put(Math.max(Double.longBitsToDouble(0xfff8000000000000L), x));
        put(Math.min(x, Double.longBitsToDouble(0xfff8000000000000L)));
        put(Math.min(Double.longBitsToDouble(0xfff8000000000000L), x));
    }

    static void doubleConstant15(double x) {
        put(Math.max(x, Double.longBitsToDouble(0x7ff0000000000001L)));
        put(Math.max(Double.longBitsToDouble(0x7ff0000000000001L), x));
        put(Math.min(x, Double.longBitsToDouble(0x7ff0000000000001L)));
        put(Math.min(Double.longBitsToDouble(0x7ff0000000000001L), x));
    }

    static void doubleConstant16(double x) {
        put(Math.max(x, 0x1.0000000000001p0));
        put(Math.max(0x1.0000000000001p0, x));
        put(Math.min(x, 0x1.0000000000001p0));
        put(Math.min(0x1.0000000000001p0, x));
    }

    static void doubleConstant17(double x) {
        put(Math.max(x, 0x1.fffffffffffffp-1));
        put(Math.max(0x1.fffffffffffffp-1, x));
        put(Math.min(x, 0x1.fffffffffffffp-1));
        put(Math.min(0x1.fffffffffffffp-1, x));
    }

    static void doubleConstant18(double x) {
        put(Math.max(x, 0.5));
        put(Math.max(0.5, x));
        put(Math.min(x, 0.5));
        put(Math.min(0.5, x));
    }

    static void doubleConstant19(double x) {
        put(Math.max(x, -0.5));
        put(Math.max(-0.5, x));
        put(Math.min(x, -0.5));
        put(Math.min(-0.5, x));
    }

    static void doubleConstant20(double x) {
        put(Math.max(x, 1.5));
        put(Math.max(1.5, x));
        put(Math.min(x, 1.5));
        put(Math.min(1.5, x));
    }

    static void doubleConstant21(double x) {
        put(Math.max(x, -2.5));
        put(Math.max(-2.5, x));
        put(Math.min(x, -2.5));
        put(Math.min(-2.5, x));
    }

    static void doubleConstant22(double x) {
        put(Math.max(x, 3.0));
        put(Math.max(3.0, x));
        put(Math.min(x, 3.0));
        put(Math.min(3.0, x));
    }

    static void doubleConstants() {
        for (double x : DOUBLES) {
            doubleConstant0(x);
        }
        end("double constant 0");
        for (double x : DOUBLES) {
            doubleConstant1(x);
        }
        end("double constant 1");
        for (double x : DOUBLES) {
            doubleConstant2(x);
        }
        end("double constant 2");
        for (double x : DOUBLES) {
            doubleConstant3(x);
        }
        end("double constant 3");
        for (double x : DOUBLES) {
            doubleConstant4(x);
        }
        end("double constant 4");
        for (double x : DOUBLES) {
            doubleConstant5(x);
        }
        end("double constant 5");
        for (double x : DOUBLES) {
            doubleConstant6(x);
        }
        end("double constant 6");
        for (double x : DOUBLES) {
            doubleConstant7(x);
        }
        end("double constant 7");
        for (double x : DOUBLES) {
            doubleConstant8(x);
        }
        end("double constant 8");
        for (double x : DOUBLES) {
            doubleConstant9(x);
        }
        end("double constant 9");
        for (double x : DOUBLES) {
            doubleConstant10(x);
        }
        end("double constant 10");
        for (double x : DOUBLES) {
            doubleConstant11(x);
        }
        end("double constant 11");
        for (double x : DOUBLES) {
            doubleConstant12(x);
        }
        end("double constant 12");
        for (double x : DOUBLES) {
            doubleConstant13(x);
        }
        end("double constant 13");
        for (double x : DOUBLES) {
            doubleConstant14(x);
        }
        end("double constant 14");
        for (double x : DOUBLES) {
            doubleConstant15(x);
        }
        end("double constant 15");
        for (double x : DOUBLES) {
            doubleConstant16(x);
        }
        end("double constant 16");
        for (double x : DOUBLES) {
            doubleConstant17(x);
        }
        end("double constant 17");
        for (double x : DOUBLES) {
            doubleConstant18(x);
        }
        end("double constant 18");
        for (double x : DOUBLES) {
            doubleConstant19(x);
        }
        end("double constant 19");
        for (double x : DOUBLES) {
            doubleConstant20(x);
        }
        end("double constant 20");
        for (double x : DOUBLES) {
            doubleConstant21(x);
        }
        end("double constant 21");
        for (double x : DOUBLES) {
            doubleConstant22(x);
        }
        end("double constant 22");
    }

    static void doubleClamps() {
        for (double x : DOUBLES) {
            for (double lo : DOUBLES) {
                for (double hi : DOUBLES) {
                    clamped(() -> Math.clamp(x, lo, hi));
                }
                end("double clamp");
            }
        }
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, -0.0, 0.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 0.0, 0.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, -0.0, -0.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, -1.0, 1.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 0.5, 3.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, -2.5, -0.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 0.0, Double.MIN_VALUE));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 0.0, -0.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 1.0, -1.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, Double.NaN, 1.0));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
        for (double x : DOUBLES) {
            try {
                put(Math.clamp(x, 0.0, Double.NaN));
            } catch (IllegalArgumentException e) {
                line.append(' ').append(e.getMessage());
            }
        }
        end("double clamp constant bounds");
    }

    static void narrowedUnary() {
        for (float x : FLOATS) {
            put((float) Math.sqrt(x));
            put((float) StrictMath.sqrt(x));
            put((float) Math.floor(x));
            put((float) Math.ceil(x));
            put((float) Math.rint(x));
            put((float) StrictMath.floor(x));
            put((float) StrictMath.ceil(x));
            put((float) StrictMath.rint(x));
            put((float) Math.abs((double) x));
            put((float) -(double) x);
            end("narrowed unary");
        }
        put((float) Math.sqrt((0.0f)));
        put((float) StrictMath.sqrt((0.0f)));
        put((float) Math.floor((0.0f)));
        put((float) Math.ceil((0.0f)));
        put((float) Math.rint((0.0f)));
        put((float) StrictMath.floor((0.0f)));
        put((float) StrictMath.ceil((0.0f)));
        put((float) StrictMath.rint((0.0f)));
        put((float) Math.abs((double) (0.0f)));
        put((float) -(double) (0.0f));
        end("narrowed unary constant");
        put((float) Math.sqrt((-0.0f)));
        put((float) StrictMath.sqrt((-0.0f)));
        put((float) Math.floor((-0.0f)));
        put((float) Math.ceil((-0.0f)));
        put((float) Math.rint((-0.0f)));
        put((float) StrictMath.floor((-0.0f)));
        put((float) StrictMath.ceil((-0.0f)));
        put((float) StrictMath.rint((-0.0f)));
        put((float) Math.abs((double) (-0.0f)));
        put((float) -(double) (-0.0f));
        end("narrowed unary constant");
        put((float) Math.sqrt((1.0f)));
        put((float) StrictMath.sqrt((1.0f)));
        put((float) Math.floor((1.0f)));
        put((float) Math.ceil((1.0f)));
        put((float) Math.rint((1.0f)));
        put((float) StrictMath.floor((1.0f)));
        put((float) StrictMath.ceil((1.0f)));
        put((float) StrictMath.rint((1.0f)));
        put((float) Math.abs((double) (1.0f)));
        put((float) -(double) (1.0f));
        end("narrowed unary constant");
        put((float) Math.sqrt((-1.0f)));
        put((float) StrictMath.sqrt((-1.0f)));
        put((float) Math.floor((-1.0f)));
        put((float) Math.ceil((-1.0f)));
        put((float) Math.rint((-1.0f)));
        put((float) StrictMath.floor((-1.0f)));
        put((float) StrictMath.ceil((-1.0f)));
        put((float) StrictMath.rint((-1.0f)));
        put((float) Math.abs((double) (-1.0f)));
        put((float) -(double) (-1.0f));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.POSITIVE_INFINITY)));
        put((float) StrictMath.sqrt((Float.POSITIVE_INFINITY)));
        put((float) Math.floor((Float.POSITIVE_INFINITY)));
        put((float) Math.ceil((Float.POSITIVE_INFINITY)));
        put((float) Math.rint((Float.POSITIVE_INFINITY)));
        put((float) StrictMath.floor((Float.POSITIVE_INFINITY)));
        put((float) StrictMath.ceil((Float.POSITIVE_INFINITY)));
        put((float) StrictMath.rint((Float.POSITIVE_INFINITY)));
        put((float) Math.abs((double) (Float.POSITIVE_INFINITY)));
        put((float) -(double) (Float.POSITIVE_INFINITY));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.NEGATIVE_INFINITY)));
        put((float) StrictMath.sqrt((Float.NEGATIVE_INFINITY)));
        put((float) Math.floor((Float.NEGATIVE_INFINITY)));
        put((float) Math.ceil((Float.NEGATIVE_INFINITY)));
        put((float) Math.rint((Float.NEGATIVE_INFINITY)));
        put((float) StrictMath.floor((Float.NEGATIVE_INFINITY)));
        put((float) StrictMath.ceil((Float.NEGATIVE_INFINITY)));
        put((float) StrictMath.rint((Float.NEGATIVE_INFINITY)));
        put((float) Math.abs((double) (Float.NEGATIVE_INFINITY)));
        put((float) -(double) (Float.NEGATIVE_INFINITY));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.MAX_VALUE)));
        put((float) StrictMath.sqrt((Float.MAX_VALUE)));
        put((float) Math.floor((Float.MAX_VALUE)));
        put((float) Math.ceil((Float.MAX_VALUE)));
        put((float) Math.rint((Float.MAX_VALUE)));
        put((float) StrictMath.floor((Float.MAX_VALUE)));
        put((float) StrictMath.ceil((Float.MAX_VALUE)));
        put((float) StrictMath.rint((Float.MAX_VALUE)));
        put((float) Math.abs((double) (Float.MAX_VALUE)));
        put((float) -(double) (Float.MAX_VALUE));
        end("narrowed unary constant");
        put((float) Math.sqrt((-Float.MAX_VALUE)));
        put((float) StrictMath.sqrt((-Float.MAX_VALUE)));
        put((float) Math.floor((-Float.MAX_VALUE)));
        put((float) Math.ceil((-Float.MAX_VALUE)));
        put((float) Math.rint((-Float.MAX_VALUE)));
        put((float) StrictMath.floor((-Float.MAX_VALUE)));
        put((float) StrictMath.ceil((-Float.MAX_VALUE)));
        put((float) StrictMath.rint((-Float.MAX_VALUE)));
        put((float) Math.abs((double) (-Float.MAX_VALUE)));
        put((float) -(double) (-Float.MAX_VALUE));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.MIN_VALUE)));
        put((float) StrictMath.sqrt((Float.MIN_VALUE)));
        put((float) Math.floor((Float.MIN_VALUE)));
        put((float) Math.ceil((Float.MIN_VALUE)));
        put((float) Math.rint((Float.MIN_VALUE)));
        put((float) StrictMath.floor((Float.MIN_VALUE)));
        put((float) StrictMath.ceil((Float.MIN_VALUE)));
        put((float) StrictMath.rint((Float.MIN_VALUE)));
        put((float) Math.abs((double) (Float.MIN_VALUE)));
        put((float) -(double) (Float.MIN_VALUE));
        end("narrowed unary constant");
        put((float) Math.sqrt((-Float.MIN_VALUE)));
        put((float) StrictMath.sqrt((-Float.MIN_VALUE)));
        put((float) Math.floor((-Float.MIN_VALUE)));
        put((float) Math.ceil((-Float.MIN_VALUE)));
        put((float) Math.rint((-Float.MIN_VALUE)));
        put((float) StrictMath.floor((-Float.MIN_VALUE)));
        put((float) StrictMath.ceil((-Float.MIN_VALUE)));
        put((float) StrictMath.rint((-Float.MIN_VALUE)));
        put((float) Math.abs((double) (-Float.MIN_VALUE)));
        put((float) -(double) (-Float.MIN_VALUE));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.MIN_NORMAL)));
        put((float) StrictMath.sqrt((Float.MIN_NORMAL)));
        put((float) Math.floor((Float.MIN_NORMAL)));
        put((float) Math.ceil((Float.MIN_NORMAL)));
        put((float) Math.rint((Float.MIN_NORMAL)));
        put((float) StrictMath.floor((Float.MIN_NORMAL)));
        put((float) StrictMath.ceil((Float.MIN_NORMAL)));
        put((float) StrictMath.rint((Float.MIN_NORMAL)));
        put((float) Math.abs((double) (Float.MIN_NORMAL)));
        put((float) -(double) (Float.MIN_NORMAL));
        end("narrowed unary constant");
        put((float) Math.sqrt((0x0.fffffep-126f)));
        put((float) StrictMath.sqrt((0x0.fffffep-126f)));
        put((float) Math.floor((0x0.fffffep-126f)));
        put((float) Math.ceil((0x0.fffffep-126f)));
        put((float) Math.rint((0x0.fffffep-126f)));
        put((float) StrictMath.floor((0x0.fffffep-126f)));
        put((float) StrictMath.ceil((0x0.fffffep-126f)));
        put((float) StrictMath.rint((0x0.fffffep-126f)));
        put((float) Math.abs((double) (0x0.fffffep-126f)));
        put((float) -(double) (0x0.fffffep-126f));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.NaN)));
        put((float) StrictMath.sqrt((Float.NaN)));
        put((float) Math.floor((Float.NaN)));
        put((float) Math.ceil((Float.NaN)));
        put((float) Math.rint((Float.NaN)));
        put((float) StrictMath.floor((Float.NaN)));
        put((float) StrictMath.ceil((Float.NaN)));
        put((float) StrictMath.rint((Float.NaN)));
        put((float) Math.abs((double) (Float.NaN)));
        put((float) -(double) (Float.NaN));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.intBitsToFloat(0x7fc01234))));
        put((float) StrictMath.sqrt((Float.intBitsToFloat(0x7fc01234))));
        put((float) Math.floor((Float.intBitsToFloat(0x7fc01234))));
        put((float) Math.ceil((Float.intBitsToFloat(0x7fc01234))));
        put((float) Math.rint((Float.intBitsToFloat(0x7fc01234))));
        put((float) StrictMath.floor((Float.intBitsToFloat(0x7fc01234))));
        put((float) StrictMath.ceil((Float.intBitsToFloat(0x7fc01234))));
        put((float) StrictMath.rint((Float.intBitsToFloat(0x7fc01234))));
        put((float) Math.abs((double) (Float.intBitsToFloat(0x7fc01234))));
        put((float) -(double) (Float.intBitsToFloat(0x7fc01234)));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.intBitsToFloat(0xffc00000))));
        put((float) StrictMath.sqrt((Float.intBitsToFloat(0xffc00000))));
        put((float) Math.floor((Float.intBitsToFloat(0xffc00000))));
        put((float) Math.ceil((Float.intBitsToFloat(0xffc00000))));
        put((float) Math.rint((Float.intBitsToFloat(0xffc00000))));
        put((float) StrictMath.floor((Float.intBitsToFloat(0xffc00000))));
        put((float) StrictMath.ceil((Float.intBitsToFloat(0xffc00000))));
        put((float) StrictMath.rint((Float.intBitsToFloat(0xffc00000))));
        put((float) Math.abs((double) (Float.intBitsToFloat(0xffc00000))));
        put((float) -(double) (Float.intBitsToFloat(0xffc00000)));
        end("narrowed unary constant");
        put((float) Math.sqrt((Float.intBitsToFloat(0x7f800001))));
        put((float) StrictMath.sqrt((Float.intBitsToFloat(0x7f800001))));
        put((float) Math.floor((Float.intBitsToFloat(0x7f800001))));
        put((float) Math.ceil((Float.intBitsToFloat(0x7f800001))));
        put((float) Math.rint((Float.intBitsToFloat(0x7f800001))));
        put((float) StrictMath.floor((Float.intBitsToFloat(0x7f800001))));
        put((float) StrictMath.ceil((Float.intBitsToFloat(0x7f800001))));
        put((float) StrictMath.rint((Float.intBitsToFloat(0x7f800001))));
        put((float) Math.abs((double) (Float.intBitsToFloat(0x7f800001))));
        put((float) -(double) (Float.intBitsToFloat(0x7f800001)));
        end("narrowed unary constant");
        put((float) Math.sqrt((0x1.000002p0f)));
        put((float) StrictMath.sqrt((0x1.000002p0f)));
        put((float) Math.floor((0x1.000002p0f)));
        put((float) Math.ceil((0x1.000002p0f)));
        put((float) Math.rint((0x1.000002p0f)));
        put((float) StrictMath.floor((0x1.000002p0f)));
        put((float) StrictMath.ceil((0x1.000002p0f)));
        put((float) StrictMath.rint((0x1.000002p0f)));
        put((float) Math.abs((double) (0x1.000002p0f)));
        put((float) -(double) (0x1.000002p0f));
        end("narrowed unary constant");
        put((float) Math.sqrt((0x1.fffffep-1f)));
        put((float) StrictMath.sqrt((0x1.fffffep-1f)));
        put((float) Math.floor((0x1.fffffep-1f)));
        put((float) Math.ceil((0x1.fffffep-1f)));
        put((float) Math.rint((0x1.fffffep-1f)));
        put((float) StrictMath.floor((0x1.fffffep-1f)));
        put((float) StrictMath.ceil((0x1.fffffep-1f)));
        put((float) StrictMath.rint((0x1.fffffep-1f)));
        put((float) Math.abs((double) (0x1.fffffep-1f)));
        put((float) -(double) (0x1.fffffep-1f));
        end("narrowed unary constant");
        put((float) Math.sqrt((0.5f)));
        put((float) StrictMath.sqrt((0.5f)));
        put((float) Math.floor((0.5f)));
        put((float) Math.ceil((0.5f)));
        put((float) Math.rint((0.5f)));
        put((float) StrictMath.floor((0.5f)));
        put((float) StrictMath.ceil((0.5f)));
        put((float) StrictMath.rint((0.5f)));
        put((float) Math.abs((double) (0.5f)));
        put((float) -(double) (0.5f));
        end("narrowed unary constant");
        put((float) Math.sqrt((-0.5f)));
        put((float) StrictMath.sqrt((-0.5f)));
        put((float) Math.floor((-0.5f)));
        put((float) Math.ceil((-0.5f)));
        put((float) Math.rint((-0.5f)));
        put((float) StrictMath.floor((-0.5f)));
        put((float) StrictMath.ceil((-0.5f)));
        put((float) StrictMath.rint((-0.5f)));
        put((float) Math.abs((double) (-0.5f)));
        put((float) -(double) (-0.5f));
        end("narrowed unary constant");
        put((float) Math.sqrt((1.5f)));
        put((float) StrictMath.sqrt((1.5f)));
        put((float) Math.floor((1.5f)));
        put((float) Math.ceil((1.5f)));
        put((float) Math.rint((1.5f)));
        put((float) StrictMath.floor((1.5f)));
        put((float) StrictMath.ceil((1.5f)));
        put((float) StrictMath.rint((1.5f)));
        put((float) Math.abs((double) (1.5f)));
        put((float) -(double) (1.5f));
        end("narrowed unary constant");
        put((float) Math.sqrt((-2.5f)));
        put((float) StrictMath.sqrt((-2.5f)));
        put((float) Math.floor((-2.5f)));
        put((float) Math.ceil((-2.5f)));
        put((float) Math.rint((-2.5f)));
        put((float) StrictMath.floor((-2.5f)));
        put((float) StrictMath.ceil((-2.5f)));
        put((float) StrictMath.rint((-2.5f)));
        put((float) Math.abs((double) (-2.5f)));
        put((float) -(double) (-2.5f));
        end("narrowed unary constant");
        put((float) Math.sqrt((3.0f)));
        put((float) StrictMath.sqrt((3.0f)));
        put((float) Math.floor((3.0f)));
        put((float) Math.ceil((3.0f)));
        put((float) Math.rint((3.0f)));
        put((float) StrictMath.floor((3.0f)));
        put((float) StrictMath.ceil((3.0f)));
        put((float) StrictMath.rint((3.0f)));
        put((float) Math.abs((double) (3.0f)));
        put((float) -(double) (3.0f));
        end("narrowed unary constant");
    }

    static void narrowedPairs() {
        for (float x : FLOATS) {
            for (float y : FLOATS) {
                put((float) ((double) x + (double) y));
                put((float) ((double) x - (double) y));
                put((float) ((double) x * (double) y));
                put((float) ((double) x / (double) y));
                put((float) ((double) y - (double) x));
                put((float) ((double) y / (double) x));
                put((float) Math.sqrt((double) x + (double) y));
                put((float) Math.sqrt(x * y));
                put((float) Math.floor((double) x / (double) y));
                // The sum inside is not narrowed, so these stay in double.
                put((float) Math.sqrt((double) x * x + (double) y * y));
                put((float) (((double) x + y) + x));
                // The double has a second reader.
                double sum = (double) x + y;
                put((float) sum);
                put(sum);
                double root = Math.sqrt(x);
                put((float) root);
                put(root * y);
                // 0.1 and 1e300 are not floats.
                put((float) (x + 0.1));
                put((float) (x * 1e300));
            }
            end("narrowed pairs");
        }
    }

    static void narrowedConstant0(float x) {
        put((float) ((double) x + (double) (0.0f)));
        put((float) ((double) (0.0f) - x));
        put((float) (x * (double) (0.0f)));
        put((float) ((double) (0.0f) / x));
        put((float) (x / (double) (0.0f)));
    }

    static void narrowedConstant1(float x) {
        put((float) ((double) x + (double) (-0.0f)));
        put((float) ((double) (-0.0f) - x));
        put((float) (x * (double) (-0.0f)));
        put((float) ((double) (-0.0f) / x));
        put((float) (x / (double) (-0.0f)));
    }

    static void narrowedConstant2(float x) {
        put((float) ((double) x + (double) (1.0f)));
        put((float) ((double) (1.0f) - x));
        put((float) (x * (double) (1.0f)));
        put((float) ((double) (1.0f) / x));
        put((float) (x / (double) (1.0f)));
    }

    static void narrowedConstant3(float x) {
        put((float) ((double) x + (double) (-1.0f)));
        put((float) ((double) (-1.0f) - x));
        put((float) (x * (double) (-1.0f)));
        put((float) ((double) (-1.0f) / x));
        put((float) (x / (double) (-1.0f)));
    }

    static void narrowedConstant4(float x) {
        put((float) ((double) x + (double) (Float.POSITIVE_INFINITY)));
        put((float) ((double) (Float.POSITIVE_INFINITY) - x));
        put((float) (x * (double) (Float.POSITIVE_INFINITY)));
        put((float) ((double) (Float.POSITIVE_INFINITY) / x));
        put((float) (x / (double) (Float.POSITIVE_INFINITY)));
    }

    static void narrowedConstant5(float x) {
        put((float) ((double) x + (double) (Float.NEGATIVE_INFINITY)));
        put((float) ((double) (Float.NEGATIVE_INFINITY) - x));
        put((float) (x * (double) (Float.NEGATIVE_INFINITY)));
        put((float) ((double) (Float.NEGATIVE_INFINITY) / x));
        put((float) (x / (double) (Float.NEGATIVE_INFINITY)));
    }

    static void narrowedConstant6(float x) {
        put((float) ((double) x + (double) (Float.MAX_VALUE)));
        put((float) ((double) (Float.MAX_VALUE) - x));
        put((float) (x * (double) (Float.MAX_VALUE)));
        put((float) ((double) (Float.MAX_VALUE) / x));
        put((float) (x / (double) (Float.MAX_VALUE)));
    }

    static void narrowedConstant7(float x) {
        put((float) ((double) x + (double) (-Float.MAX_VALUE)));
        put((float) ((double) (-Float.MAX_VALUE) - x));
        put((float) (x * (double) (-Float.MAX_VALUE)));
        put((float) ((double) (-Float.MAX_VALUE) / x));
        put((float) (x / (double) (-Float.MAX_VALUE)));
    }

    static void narrowedConstant8(float x) {
        put((float) ((double) x + (double) (Float.MIN_VALUE)));
        put((float) ((double) (Float.MIN_VALUE) - x));
        put((float) (x * (double) (Float.MIN_VALUE)));
        put((float) ((double) (Float.MIN_VALUE) / x));
        put((float) (x / (double) (Float.MIN_VALUE)));
    }

    static void narrowedConstant9(float x) {
        put((float) ((double) x + (double) (-Float.MIN_VALUE)));
        put((float) ((double) (-Float.MIN_VALUE) - x));
        put((float) (x * (double) (-Float.MIN_VALUE)));
        put((float) ((double) (-Float.MIN_VALUE) / x));
        put((float) (x / (double) (-Float.MIN_VALUE)));
    }

    static void narrowedConstant10(float x) {
        put((float) ((double) x + (double) (Float.MIN_NORMAL)));
        put((float) ((double) (Float.MIN_NORMAL) - x));
        put((float) (x * (double) (Float.MIN_NORMAL)));
        put((float) ((double) (Float.MIN_NORMAL) / x));
        put((float) (x / (double) (Float.MIN_NORMAL)));
    }

    static void narrowedConstant11(float x) {
        put((float) ((double) x + (double) (0x0.fffffep-126f)));
        put((float) ((double) (0x0.fffffep-126f) - x));
        put((float) (x * (double) (0x0.fffffep-126f)));
        put((float) ((double) (0x0.fffffep-126f) / x));
        put((float) (x / (double) (0x0.fffffep-126f)));
    }

    static void narrowedConstant12(float x) {
        put((float) ((double) x + (double) (Float.NaN)));
        put((float) ((double) (Float.NaN) - x));
        put((float) (x * (double) (Float.NaN)));
        put((float) ((double) (Float.NaN) / x));
        put((float) (x / (double) (Float.NaN)));
    }

    static void narrowedConstant13(float x) {
        put((float) ((double) x + (double) (Float.intBitsToFloat(0x7fc01234))));
        put((float) ((double) (Float.intBitsToFloat(0x7fc01234)) - x));
        put((float) (x * (double) (Float.intBitsToFloat(0x7fc01234))));
        put((float) ((double) (Float.intBitsToFloat(0x7fc01234)) / x));
        put((float) (x / (double) (Float.intBitsToFloat(0x7fc01234))));
    }

    static void narrowedConstant14(float x) {
        put((float) ((double) x + (double) (Float.intBitsToFloat(0xffc00000))));
        put((float) ((double) (Float.intBitsToFloat(0xffc00000)) - x));
        put((float) (x * (double) (Float.intBitsToFloat(0xffc00000))));
        put((float) ((double) (Float.intBitsToFloat(0xffc00000)) / x));
        put((float) (x / (double) (Float.intBitsToFloat(0xffc00000))));
    }

    static void narrowedConstant15(float x) {
        put((float) ((double) x + (double) (Float.intBitsToFloat(0x7f800001))));
        put((float) ((double) (Float.intBitsToFloat(0x7f800001)) - x));
        put((float) (x * (double) (Float.intBitsToFloat(0x7f800001))));
        put((float) ((double) (Float.intBitsToFloat(0x7f800001)) / x));
        put((float) (x / (double) (Float.intBitsToFloat(0x7f800001))));
    }

    static void narrowedConstant16(float x) {
        put((float) ((double) x + (double) (0x1.000002p0f)));
        put((float) ((double) (0x1.000002p0f) - x));
        put((float) (x * (double) (0x1.000002p0f)));
        put((float) ((double) (0x1.000002p0f) / x));
        put((float) (x / (double) (0x1.000002p0f)));
    }

    static void narrowedConstant17(float x) {
        put((float) ((double) x + (double) (0x1.fffffep-1f)));
        put((float) ((double) (0x1.fffffep-1f) - x));
        put((float) (x * (double) (0x1.fffffep-1f)));
        put((float) ((double) (0x1.fffffep-1f) / x));
        put((float) (x / (double) (0x1.fffffep-1f)));
    }

    static void narrowedConstant18(float x) {
        put((float) ((double) x + (double) (0.5f)));
        put((float) ((double) (0.5f) - x));
        put((float) (x * (double) (0.5f)));
        put((float) ((double) (0.5f) / x));
        put((float) (x / (double) (0.5f)));
    }

    static void narrowedConstant19(float x) {
        put((float) ((double) x + (double) (-0.5f)));
        put((float) ((double) (-0.5f) - x));
        put((float) (x * (double) (-0.5f)));
        put((float) ((double) (-0.5f) / x));
        put((float) (x / (double) (-0.5f)));
    }

    static void narrowedConstant20(float x) {
        put((float) ((double) x + (double) (1.5f)));
        put((float) ((double) (1.5f) - x));
        put((float) (x * (double) (1.5f)));
        put((float) ((double) (1.5f) / x));
        put((float) (x / (double) (1.5f)));
    }

    static void narrowedConstant21(float x) {
        put((float) ((double) x + (double) (-2.5f)));
        put((float) ((double) (-2.5f) - x));
        put((float) (x * (double) (-2.5f)));
        put((float) ((double) (-2.5f) / x));
        put((float) (x / (double) (-2.5f)));
    }

    static void narrowedConstant22(float x) {
        put((float) ((double) x + (double) (3.0f)));
        put((float) ((double) (3.0f) - x));
        put((float) (x * (double) (3.0f)));
        put((float) ((double) (3.0f) / x));
        put((float) (x / (double) (3.0f)));
    }

    static void narrowedConstants() {
        for (float x : FLOATS) {
            narrowedConstant0(x);
        }
        end("narrowed constant 0");
        for (float x : FLOATS) {
            narrowedConstant1(x);
        }
        end("narrowed constant 1");
        for (float x : FLOATS) {
            narrowedConstant2(x);
        }
        end("narrowed constant 2");
        for (float x : FLOATS) {
            narrowedConstant3(x);
        }
        end("narrowed constant 3");
        for (float x : FLOATS) {
            narrowedConstant4(x);
        }
        end("narrowed constant 4");
        for (float x : FLOATS) {
            narrowedConstant5(x);
        }
        end("narrowed constant 5");
        for (float x : FLOATS) {
            narrowedConstant6(x);
        }
        end("narrowed constant 6");
        for (float x : FLOATS) {
            narrowedConstant7(x);
        }
        end("narrowed constant 7");
        for (float x : FLOATS) {
            narrowedConstant8(x);
        }
        end("narrowed constant 8");
        for (float x : FLOATS) {
            narrowedConstant9(x);
        }
        end("narrowed constant 9");
        for (float x : FLOATS) {
            narrowedConstant10(x);
        }
        end("narrowed constant 10");
        for (float x : FLOATS) {
            narrowedConstant11(x);
        }
        end("narrowed constant 11");
        for (float x : FLOATS) {
            narrowedConstant12(x);
        }
        end("narrowed constant 12");
        for (float x : FLOATS) {
            narrowedConstant13(x);
        }
        end("narrowed constant 13");
        for (float x : FLOATS) {
            narrowedConstant14(x);
        }
        end("narrowed constant 14");
        for (float x : FLOATS) {
            narrowedConstant15(x);
        }
        end("narrowed constant 15");
        for (float x : FLOATS) {
            narrowedConstant16(x);
        }
        end("narrowed constant 16");
        for (float x : FLOATS) {
            narrowedConstant17(x);
        }
        end("narrowed constant 17");
        for (float x : FLOATS) {
            narrowedConstant18(x);
        }
        end("narrowed constant 18");
        for (float x : FLOATS) {
            narrowedConstant19(x);
        }
        end("narrowed constant 19");
        for (float x : FLOATS) {
            narrowedConstant20(x);
        }
        end("narrowed constant 20");
        for (float x : FLOATS) {
            narrowedConstant21(x);
        }
        end("narrowed constant 21");
        for (float x : FLOATS) {
            narrowedConstant22(x);
        }
        end("narrowed constant 22");
    }

    /** Values of every magnitude and sign, as a generator with a fixed seed gives their bits. */
    static void narrowedRandom() {
        int state = 1;
        int hash = 0;
        for (int i = 0; i < 200_000; i++) {
            state ^= state << 13;
            state ^= state >>> 17;
            state ^= state << 5;
            float x = Float.intBitsToFloat(state);
            state ^= state << 13;
            state ^= state >>> 17;
            state ^= state << 5;
            // Every other pair has exponents close together, so that sums round.
            float y = Float.intBitsToFloat((i & 1) == 0 ? state : state & 0x807fffff | Float.floatToRawIntBits(x) & 0x7f800000);
            hash = hash * 31 + Float.floatToIntBits((float) ((double) x + y));
            hash = hash * 31 + Float.floatToIntBits((float) ((double) x - y));
            hash = hash * 31 + Float.floatToIntBits((float) ((double) x * y));
            hash = hash * 31 + Float.floatToIntBits((float) ((double) x / y));
            hash = hash * 31 + Float.floatToIntBits((float) Math.sqrt(x));
            hash = hash * 31 + Float.floatToIntBits(Math.max(x, y));
            hash = hash * 31 + Float.floatToIntBits(Math.min(x, y));
        }
        System.out.println("random " + hash);
    }

    static double sum(double a, double b) {
        return a + b;
    }

    static void bits(float x) {
        System.out.print(' ');
        System.out.print(Integer.toHexString(Float.floatToRawIntBits(x)));
    }

    /** The bits of a narrowed result, which keep a NaN's payload. */
    static void narrowedBits() {
        int[] patterns = {0x7fc00000, 0x7fc01111, 0xffc02222, 0x7f802222, 0xff801111, 0x7fffffff, 0x7f800000, 0xff800000,
                0x4affffff, 0xcaffffff, 0x4b000000, 0x3f000000, 0xbf000000, 0x40200000, 0xbfc00000, 1, 0x80000001, 0x007fffff};
        for (int pattern : patterns) {
            float x = Float.intBitsToFloat(pattern);
            bits((float) Math.sqrt(x));
            bits((float) Math.floor(x));
            bits((float) Math.ceil(x));
            // A JVM drops the sign of a NaN here.
            bits(x != x ? 0 : (float) Math.rint(x));
            bits((float) (x * 0.5));
            bits((float) (0.5 * x));
            bits((float) (x + 1.5));
            bits((float) (1.5 + x));
            bits((float) (x - 1.5));
            bits((float) (1.5 - x));
            bits((float) (x / 3.0));
            bits((float) (3.0 / x));
            end("narrowed bits");
            for (int other : patterns) {
                float y = Float.intBitsToFloat(other);
                bits((float) ((double) x - (double) y));
                bits((float) ((double) x / (double) y));
            }
            end("narrowed bits of two");
        }
        bits((float) ((double) 0.5f + (double) 1.5f));
        end("narrowed constants");
    }

    static Object kept;

    /** The operation and its narrowing apart: by a branch, a call that allocates, a loop, a second reader. */
    static float apart(float x, float y, int shape) {
        double root = Math.sqrt(x);
        double wide = y;
        for (int i = 0; i < 20; i++) {
            kept = new byte[64];
        }
        double scaled = wide * 0.5;
        if (shape == 0) {
            return (float) root;
        }
        if (shape == 1) {
            return (float) scaled + (float) scaled;
        }
        if (shape == 2) {
            return (float) (scaled + root);
        }
        float total = 0;
        for (int i = 0; i < shape; i++) {
            total += (float) root;
            total -= (float) sum(total, 0.25);
        }
        return total;
    }

    static void narrowedApart() {
        for (float x : FLOATS) {
            for (int shape = 0; shape < 6; shape++) {
                put(apart(x, -x, shape));
                put(apart(-x, x, shape));
            }
            end("narrowed apart");
        }
    }

    public static void main(String[] args) {
        fillFloats();
        fillDoubles();
        floatPairs();
        floatConstants();
        floatClamps();
        doublePairs();
        doubleConstants();
        doubleClamps();
        narrowedUnary();
        narrowedPairs();
        narrowedConstants();
        narrowedRandom();
        narrowedBits();
        narrowedApart();
    }
}
