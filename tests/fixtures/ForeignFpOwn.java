import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.text.DecimalFormat;

/**
 * What a program gets here after a call to C changed the settings and a JVM does not promise: the
 * text of a number, the number a text names, and sin, cos and tan are those of the start. Then
 * what differs on a JVM: each thread starts with the process's x87 word, and a virtual thread has
 * settings of its own.
 */
public class ForeignFpOwn {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_FP")), Arena.global());
    static final MethodHandle ROUND = taking("fp_round");
    static final MethodHandle FLUSH = taking("fp_flush");
    static final MethodHandle GET_ROUND =
            LINKER.downcallHandle(LIBRARY.findOrThrow("fp_get_round"), FunctionDescriptor.of(ValueLayout.JAVA_INT));

    static MethodHandle taking(String name) {
        return LINKER.downcallHandle(LIBRARY.findOrThrow(name), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT));
    }

    static void call(MethodHandle handle, int argument) {
        try {
            handle.invokeExact(argument);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static int round() {
        try {
            return (int) GET_ROUND.invokeExact();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static final long[] DOUBLES = {1L, 0x8000000000000001L, 0x000fffffffffffffL, 0x0010000000000000L,
        0x3fb999999999999aL, 0x3fd3333333333333L, 0x3fd5555555555555L, 0x7fefffffffffffffL, 0x40f86a0ccccccccdL,
        0x4340000000000000L, 0x3ff921fb54442d18L, 0x40d6d17c0d9d2a96L, 0x3ff0000000000000L, 0L};
    static final int[] FLOATS = {1, 0x80000001, 0x007fffff, 0x00800000, 0x3dcccccd, 0x3e99999a, 0x7f7fffff,
        0x4b800000, 0x3f800001, 0};
    static final String[] TEXTS = {"0.1", "0.3", "4.9E-324", "-4.9E-324", "1e-320", "2.2250738585072011e-308",
        "1.4E-45", "1e-40", "7.0064923e-46", "0x1p-1074", "-0x1.8p-140", "0x1.fffffep-127", "3.4028235e38",
        "1.0E23", "-Infinity", "9007199254740993"};

    /** Around the smallest normal and subnormal numbers of double and float. */
    static final String[] DECIMALS = {"2.2250738585072014E-308", "2.2250738585072012e-308",
        "2.2250738585072011e-308", "2.225073858507201E-308", "4.9E-324", "7.4e-324", "2.4703282292062328E-324",
        "2.4703282292062327E-324", "1e-320", "1.17549435E-38", "1.17549428e-38", "1.1754942E-38",
        "1.4E-45", "2.1e-45", "7.006492321624086E-46", "7.006492321624085E-46", "1e-40", "1e-400"};

    /** {@code units} times two to the minus {@code power}, exactly. */
    static java.math.BigDecimal binary(long units, int power) {
        return new java.math.BigDecimal(java.math.BigInteger.valueOf(5).pow(power)
                .multiply(java.math.BigInteger.valueOf(units)), power);
    }

    static java.util.List<java.math.BigDecimal> decimals() {
        java.util.List<java.math.BigDecimal> out = new java.util.ArrayList<>();
        for (String text : DECIMALS) {
            out.add(new java.math.BigDecimal(text));
        }
        // Ties and exact values: at the smallest subnormal and below the smallest normal.
        for (long units : new long[] {1, 2, 3, 5}) {
            out.add(binary(units, 1075));
            out.add(binary(units, 150));
        }
        for (long off = -2; off <= 2; off++) {
            out.add(binary((1L << 53) + off, 1075));
            out.add(binary((1L << 24) + off, 150));
        }
        return out;
    }

    static String hex(double value) {
        return Long.toHexString(Double.doubleToRawLongBits(value));
    }

    static java.util.List<String> texts() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (long bits : DOUBLES) {
            double d = Double.longBitsToDouble(bits);
            out.add(Double.toString(d));
            out.add("" + d);
            out.add(new StringBuilder().append(d).toString());
            out.add(String.format("%.3f %e %.12g %a", d, d, d, d));
            out.add(Double.toHexString(d));
            out.add(new DecimalFormat("0.#####E0").format(d));
            out.add(new DecimalFormat("#,##0.###").format(d));
            out.add(java.math.BigDecimal.valueOf(d).toString());
            out.add(hex(Math.sin(d)) + " " + hex(Math.cos(d)) + " " + hex(Math.tan(d)));
        }
        for (int bits : FLOATS) {
            float f = Float.intBitsToFloat(bits);
            out.add(Float.toString(f));
            out.add("" + f);
            out.add(new StringBuilder().append(f).toString());
            // Not %a: the library widens a float in Java, which under flush-to-zero loses a
            // subnormal one, here as on a JVM.
            out.add(String.format("%.9f %s", f, f));
            out.add(Float.toHexString(f));
        }
        for (String text : TEXTS) {
            out.add(hex(Double.parseDouble(text)));
            out.add(hex(Double.valueOf(text)));
            out.add(Integer.toHexString(Float.floatToRawIntBits(Float.parseFloat(text))));
            out.add(hex(new java.math.BigDecimal(text.startsWith("-I") || text.contains("x") ? "1" : text).doubleValue()));
        }
        for (java.math.BigDecimal decimal : decimals()) {
            for (java.math.BigDecimal value : new java.math.BigDecimal[] {decimal, decimal.negate()}) {
                out.add(hex(value.doubleValue()) + " " + Integer.toHexString(Float.floatToRawIntBits(value.floatValue())));
            }
        }
        return out;
    }

    static void report(String mode, java.util.List<String> start) {
        java.util.List<String> now = texts();
        call(ROUND, 0);
        call(FLUSH, 0);
        int differ = 0;
        for (int i = 0; i < start.size(); i++) {
            if (!start.get(i).equals(now.get(i))) {
                System.out.println(mode + ": " + now.get(i) + " for " + start.get(i));
                differ++;
            }
        }
        System.out.println(mode + ": " + differ + " of " + (start.size() > 200) + " differ");
    }

    public static void main(String[] args) throws Exception {
        java.util.List<String> start = texts();
        String[] modes = {"nearest", "down", "up", "zero"};
        for (int mode = 1; mode < modes.length; mode++) {
            call(ROUND, mode);
            report(modes[mode], start);
        }
        call(FLUSH, 1);
        report("flush", start);

        call(ROUND, 2);
        Thread platform = new Thread(() -> System.out.println("a new thread reads " + round()));
        platform.start();
        platform.join();
        call(ROUND, 0);

        int[] reads = new int[2];
        Thread changed = Thread.ofVirtual().start(() -> {
            call(ROUND, 1);
            Thread.yield();
            reads[0] = round();
        });
        Thread other = Thread.ofVirtual().start(() -> reads[1] = round());
        changed.join();
        other.join();
        System.out.println("another reads " + reads[1]);
        System.out.println("the virtual thread that changed reads " + reads[0]);
        System.out.println("main reads " + round());
    }
}
