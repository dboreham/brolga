/** parseDouble and parseFloat, their round trips, toString, toHexString and binary16. */
public class FloatParsing {
    interface Body {
        Object run() throws Throwable;
    }

    static void t(String n, Body r) {
        try {
            Object o = r.run();
            System.out.println(n + " = " + o);
        } catch (NullPointerException e) {
            // The JVM's helpful messages name its own locals, so only the type is compared.
            System.out.println(n + " -> NullPointerException");
        } catch (Throwable e) {
            System.out.println(n + " -> " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        t("pd null", () -> Double.parseDouble(null));
        t("pd empty", () -> Double.parseDouble(""));
        t("pd spaces", () -> Double.parseDouble("   "));
        t("pd abc", () -> Double.parseDouble("abc"));
        t("pd 1e", () -> Double.parseDouble("1e"));
        t("pd dot", () -> Double.parseDouble("."));
        t("pd hex no p", () -> Double.parseDouble("0x1.8"));
        t("pd hex", () -> Double.parseDouble("0x1.8p1") + " " + Double.parseDouble("-0X.8P-1074") + " " + Double.parseDouble("0x1.fffffffffffff8p1023") + " " + Double.parseDouble("0x0.0000000000001p-1022d") + " " + Double.parseDouble("0x1p-1075") + " " + Double.parseDouble("0x1.000000000000081p0"));
        t("pd forms", () -> Double.parseDouble(" 1. ") + " " + Double.parseDouble(".5f") + " " + Double.parseDouble("+1e+3D") + " " + Double.parseDouble("-Infinity") + " " + Double.parseDouble("NaN") + " " + Double.parseDouble("1e400") + " " + Double.parseDouble("4.9e-324") + " " + Double.parseDouble("2.4703282292062328e-324") + " " + Double.parseDouble("1_0".replace("_","")));
        t("pd naNd", () -> Double.parseDouble("NaNd"));
        t("pd inff", () -> Double.parseDouble("Infinityf"));
        t("pd tab", () -> Double.parseDouble("\t1.5\n"));
        t("pd nbsp", () -> Double.parseDouble(" 1.5"));
        t("pd -", () -> Double.parseDouble("-"));
        t("pd 1e+", () -> Double.parseDouble("1e+"));
        t("pd ++", () -> Double.parseDouble("++1"));
        t("pd longexp", () -> Double.parseDouble("1e-99999999999") + " " + Double.parseDouble("1e99999999999") + " " + Double.parseDouble("0.000000000000000000000000000000000000000001e40"));
        t("pf", () -> Float.parseFloat("1.17549435E-38") + " " + Float.parseFloat("3.4028235e38") + " " + Float.parseFloat("3.4028236e38") + " " + Float.parseFloat("1.4e-45") + " " + Float.parseFloat("0x1.fffffep127") + " " + Float.parseFloat("0x1.ffffffp127") + " " + Float.parseFloat("1.00000017881393432617187499"));
        t("pf abc", () -> Float.parseFloat("1.0x"));
        t("fhex", () -> Float.toHexString(1.0f) + " " + Float.toHexString(Float.MIN_VALUE) + " " + Float.toHexString(-0.0f) + " " + Double.toHexString(Double.MIN_VALUE) + " " + Double.toHexString(-1.5) + " " + Float.toHexString(Float.MIN_NORMAL) + " " + Double.toHexString(Double.MAX_VALUE));
        t("f16", () -> Float.floatToFloat16(1.5f) + " " + Float.float16ToFloat((short) 0x3c00));
        t("dtoS", () -> Double.toString(1e21) + " " + Double.toString(1e-5) + " " + Double.toString(123456789.0) + " " + Double.toString(1e7) + " " + Double.toString(0.001) + " " + Double.toString(-0.0) + " " + Double.toString(2e-323) + " " + Float.toString(1e10f) + " " + Float.toString(1.1f) + " " + Float.toString(1e-4f) + " " + Double.toString(Math.PI) + " " + Double.toString(1.0E23) + " " + Double.toString(9007199254740993.0));
        t("dcmp", () -> Double.compare(0.0, -0.0) + " " + Double.compare(Double.NaN, 1) + " " + new Double(Double.NaN).equals(Double.NaN) + " " + new Double(0.0).equals(-0.0) + " " + Double.hashCode(-0.0) + " " + Float.hashCode(Float.NaN) + " " + Double.doubleToRawLongBits(Double.longBitsToDouble(0x7ff0000000000001L)) + " " + Double.MIN_NORMAL + " " + Float.compare(Float.NaN, Float.NaN) + " " + Double.isFinite(1/0.0));
        literals();
        float16();
        roundTrips();
    }

    static void literals() {
        String[] in = {" x ", "1.5 x", "0x", "0x.p1", "0xp1", "0x1p", "1e5f ", "1f5", "Infinity ", " -NaN", "+NaN", "1.0e1.0", "0x1.0P+1F", ".e1", "1.e1", "00x1p1", "0X1P1", "-0x1p-1074", "0x1.fffffffffffff7ffffp1023", "0x1.0000000000000800000000001p0", "0x0.00000000000008p-1022", "0x1p-1075", "0x1.0000000001p-1075", "0x1p1024", "1e-400", "-1e-400", "0x00000000000000000000001p0", "123456789012345678901234567890e-30", "1e+0010", "0x1.8p-1074", "0x1.4p-1074", "1E", "e1", "1e1d", "1d1", "1dd", "+.5", "-.e", "\u0000 1 \u0000", "١", "1_0", "0x1.p0", "0x.1p4", "0X1P-0", "NaN ", "1 2", "Infinityd", "infinity", "1e2147483648", "0.0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000049406564584124654e-308", "2.2250738585072011e-308", "1.7976931348623158e308", "1.7976931348623159e308"};
        for (String s : in) {
            String d;
            String f;
            try { d = Double.toString(Double.parseDouble(s)) + "/" + Long.toHexString(Double.doubleToRawLongBits(Double.parseDouble(s))); } catch (Exception e) { d = e.getClass().getSimpleName() + ": " + e.getMessage(); }
            try { f = Float.toString(Float.parseFloat(s)); } catch (Exception e) { f = e.getClass().getSimpleName() + ": " + e.getMessage(); }
            System.out.println("[" + s.replace("\u0000", "\\0") + "] D " + d.replace("\u0000", "\\0") + " | F " + f.replace("\u0000", "\\0"));
        }
        String[] fl = {"3.4028235677973366e38", "3.4028235677973367e38", "1.4e-45", "7.0e-46", "7.006492321624085e-46", "7.006492321624086e-46", "0x1.fffffefp127", "0x1.ffffffp127", "0x1p-149", "0x1p-150", "0x1.000001p-150", "0x1.7ffffep-149", "1.00000005960464477539062500001", "1.000000059604644775390625"};
        for (String s : fl) System.out.println("F[" + s + "] " + Float.toString(Float.parseFloat(s)) + "/" + Integer.toHexString(Float.floatToRawIntBits(Float.parseFloat(s))));
    }

    static void float16() {
        float[] fs = {0f, -0f, 1f, 1.5f, 65504f, 65520f, 65519.99f, 1e-8f, 5.96e-8f, 2.98e-8f, 2.99e-8f, 6.1e-5f, 6.103515625E-5f, Float.NaN, Float.intBitsToFloat(0x7f800001), Float.intBitsToFloat(0xffc12345), Float.POSITIVE_INFINITY, -1e10f, 0.1f, 3.0001f, 1.0009766f, 1.00048828125f, 1.00146484375f, 1e-7f};
        StringBuilder sb = new StringBuilder();
        for (float f : fs) sb.append(Integer.toHexString(Float.floatToFloat16(f) & 0xffff)).append(' ');
        System.out.println("f2h " + sb);
        short[] hs = {0, (short)0x8000, 0x3c00, 0x7bff, 0x7c00, (short)0xfc00, 0x7e00, 0x7c01, 0x7d23, (short)0xfe55, 0x0001, 0x03ff, 0x0400, 0x3555};
        sb.setLength(0);
        for (short h : hs) sb.append(Float.float16ToFloat(h)).append('/').append(Integer.toHexString(Float.floatToRawIntBits(Float.float16ToFloat(h)))).append(' ');
        System.out.println("h2f " + sb);
    }

    static void roundTrips() {
        double[] doubles = {0.0, -0.0, 1.0, 0.1, 1.0 / 3, Math.PI, Double.MIN_VALUE, Double.MIN_NORMAL, Double.MAX_VALUE,
            1e-300, 1e300, 123456789012345678.0, 4.35, 2.5e-5, 9.999999999999999e22, 1e23, 5e-324, 1.7976931348623157e308,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (double d : doubles) {
            String s = Double.toString(d);
            String hex = Double.toHexString(d);
            t("double " + s, () -> s + " " + hex + " " + (Double.doubleToLongBits(Double.parseDouble(s)) == Double.doubleToLongBits(d))
                    + " " + (Double.doubleToLongBits(Double.parseDouble(hex)) == Double.doubleToLongBits(d))
                    + " " + Double.valueOf(s).equals(d) + " " + Double.hashCode(d) + " " + Double.compare(d, 0.0)
                    + " " + Double.isNaN(d) + Double.isInfinite(d) + Double.isFinite(d) + " " + (float) d
                    + " " + Double.valueOf(d).intValue() + " " + Double.valueOf(d).longValue()
                    + " " + Double.valueOf(d).byteValue() + " " + Double.valueOf(d).shortValue());
        }
        float[] floats = {0f, -0f, 1f, 0.1f, 1f / 3, (float) Math.PI, Float.MIN_VALUE, Float.MIN_NORMAL, Float.MAX_VALUE,
            1e-40f, 3e38f, 16777217f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY};
        for (float f : floats) {
            String s = Float.toString(f);
            String hex = Float.toHexString(f);
            t("float " + s, () -> s + " " + hex + " " + (Float.floatToIntBits(Float.parseFloat(s)) == Float.floatToIntBits(f))
                    + " " + (Float.floatToIntBits(Float.parseFloat(hex)) == Float.floatToIntBits(f))
                    + " " + Float.valueOf(s).equals(f) + " " + Float.hashCode(f) + " " + Float.compare(f, 0f)
                    + " " + Float.isNaN(f) + Float.isInfinite(f) + Float.isFinite(f) + " " + (double) f
                    + " " + Float.valueOf(f).intValue() + " " + Float.sum(f, 1f) + " " + Float.max(f, 2f));
        }
        t("constants", () -> Double.MIN_NORMAL + " " + Double.MAX_EXPONENT + " " + Double.MIN_EXPONENT + " "
                + Double.PRECISION + " " + Double.SIZE + " " + Double.BYTES + " " + Float.MIN_NORMAL + " " + Float.PRECISION);
        t("Double(String)", () -> new Double("1e3") + " " + new Float("2.5") + " " + Double.valueOf("  -7 "));
        t("parseDouble null", () -> Double.parseDouble(null));
        t("parseFloat empty", () -> Float.parseFloat(" "));
        // Hexadecimal digits by the hundred thousand, which an exponent as large brings back.
        String zeros = "0".repeat(300_000);
        for (String text : new String[] {"0x0." + zeros + "1p1200004", "0x0." + zeros + "1p1199000",
                "0x1" + zeros + "p-1200000", "-0x1" + zeros + ".8p-1200001", "0x0." + zeros + "p1200004",
                "0x1p99999999999999999999", "0x1p-99999999999999999999",
                "0x0." + zeros + "1p99999999999999999999", "0x1" + zeros + "p-99999999999999999999"}) {
            t("long hex", () -> Double.parseDouble(text) + " " + Float.parseFloat(text));
        }
    }
}
