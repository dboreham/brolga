import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/** Every way of writing an int, long, short or byte as text, over the digit counts and radixes. */
public class NumberText {
    public static void main(String[] args) {
        List<Long> longs = new ArrayList<>(List.of(0L, -1L, Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE,
                (long) Integer.MIN_VALUE, (long) Integer.MAX_VALUE, Integer.MIN_VALUE - 1L, Integer.MAX_VALUE + 1L,
                0xffffffffL, 0x100000000L, (long) Short.MIN_VALUE, (long) Short.MAX_VALUE,
                (long) Byte.MIN_VALUE, (long) Byte.MAX_VALUE));
        long power = 1;
        for (int digits = 1; digits <= 19; digits++) {
            // power has this many digits, power - 1 one fewer.
            longs.add(power);
            longs.add(power - 1);
            longs.add(-power);
            longs.add(1 - power);
            longs.add(power + power / 3);
            power *= 10;
        }
        for (long value : longs) {
            decimal(value);
        }
        int[] radixes = new int[41];
        for (int i = 0; i < 35; i++) {
            radixes[i] = i + 2;
        }
        int[] outside = {Integer.MIN_VALUE, -16, 0, 1, 37, Integer.MAX_VALUE};
        System.arraycopy(outside, 0, radixes, 35, outside.length);
        for (int radix : radixes) {
            for (long value : longs) {
                radix(value, radix);
            }
        }
        for (long value : longs) {
            powersOfTwo(value);
        }
        builders(new long[] {0, -1, 7, -10, 99, 100, -12345, Integer.MIN_VALUE, Integer.MAX_VALUE,
                Long.MIN_VALUE, Long.MAX_VALUE});
        formatting(longs);
    }

    static void decimal(long l) {
        int i = (int) l;
        short s = (short) l;
        byte b = (byte) l;
        line("long", l, Long.toString(l), String.valueOf(l), Long.valueOf(l).toString(), Long.toUnsignedString(l),
                "" + l, "<" + Long.valueOf(l) + ">", new StringBuilder().append(l).toString(),
                new StringBuffer().append(l).toString(), String.valueOf((Object) l));
        line("int", i, Integer.toString(i), String.valueOf(i), Integer.valueOf(i).toString(),
                Integer.toUnsignedString(i), "" + i, "<" + Integer.valueOf(i) + ">",
                new StringBuilder().append(i).toString(), new StringBuffer().append(i).toString());
        line("short", s, Short.toString(s), String.valueOf(s), Short.valueOf(s).toString(), "" + s,
                "<" + Short.valueOf(s) + ">", new StringBuilder().append(s).toString(),
                new StringBuffer().append(s).toString());
        line("byte", b, Byte.toString(b), String.valueOf(b), Byte.valueOf(b).toString(), "" + b,
                "<" + Byte.valueOf(b) + ">", new StringBuilder().append(b).toString(),
                new StringBuffer().append(b).toString());
        System.out.print(i);
        System.out.print(' ');
        System.out.print(l);
        System.out.print(' ');
        System.out.print(s);
        System.out.print(' ');
        System.out.println(b);
        System.out.println(i);
        System.out.println(l);
    }

    static void radix(long l, int radix) {
        int i = (int) l;
        line("radix " + radix, l, Long.toString(l, radix), Long.toUnsignedString(l, radix),
                Integer.toString(i, radix), Integer.toUnsignedString(i, radix));
    }

    static void powersOfTwo(long l) {
        int i = (int) l;
        line("bits", l, Long.toHexString(l), Long.toOctalString(l), Long.toBinaryString(l),
                Integer.toHexString(i), Integer.toOctalString(i), Integer.toBinaryString(i));
    }

    static void builders(long[] values) {
        for (long l : values) {
            int i = (int) l;
            short s = (short) l;
            byte b = (byte) l;
            // Empty with no room, full, one short of full, roomy.
            for (StringBuilder sb : new StringBuilder[] {new StringBuilder(0), new StringBuilder(3).append("abc"),
                    new StringBuilder(4).append("abc"), new StringBuilder(64).append("abc")}) {
                String before = sb.toString();
                sb.append(i).append('|').append(l).append('|').append(s).append('|').append(b);
                String shared = sb.toString();
                for (int at : new int[] {0, 1, sb.length() / 2, sb.length()}) {
                    sb.insert(Math.min(at, sb.length()), i);
                    sb.insert(at, l);
                    sb.insert(at, s);
                    sb.insert(at, b);
                }
                sb.insert(sb.length(), i).insert(sb.length(), l);
                line("builder", l, before, shared, sb.toString(), String.valueOf(sb.length()));
                sb.setLength(1);
                sb.append(l);
                line("reused", l, shared, sb.toString());
            }
            for (StringBuffer sb : new StringBuffer[] {new StringBuffer(0), new StringBuffer(3).append("abc"),
                    new StringBuffer(64).append("abc")}) {
                sb.append(i).append(l).append(s).append(b);
                String shared = sb.toString();
                sb.insert(0, i).insert(1, l).insert(sb.length() / 2, s).insert(sb.length(), b);
                line("buffer", l, shared, sb.toString(), String.valueOf(sb.length()));
            }
            refused(l);
        }
    }

    static void refused(long l) {
        StringBuilder sb = new StringBuilder("abc");
        StringBuffer buffer = new StringBuffer("abc");
        for (int at : new int[] {-1, 4, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            try {
                sb.insert(at, (int) l);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println("builder int refused " + at);
            }
            try {
                sb.insert(at, l);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println("builder long refused " + at);
            }
            try {
                buffer.insert(at, (int) l);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println("buffer int refused " + at);
            }
            try {
                buffer.insert(at, l);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println("buffer long refused " + at);
            }
        }
        line("kept", l, sb.toString(), buffer.toString());
    }

    static void formatting(List<Long> longs) {
        for (long l : longs) {
            int i = (int) l;
            short s = (short) l;
            byte b = (byte) l;
            line("format", l, String.format("%d %d %d %d", l, i, s, b), String.format("%x %x %x %x", l, i, s, b),
                    String.format("%o %o %o %o", l, i, s, b), String.format("%022d|%+d|%-22d|", l, i, l));
            BigInteger big = BigInteger.valueOf(l);
            BigInteger wide = big.multiply(big).multiply(big);
            line("big", l, big.toString(), big.toString(16), big.toString(7), wide.toString(), wide.toString(36),
                    wide.toString(2));
        }
        Integer none = null;
        System.out.println("null " + none + String.valueOf((Object) none));
    }

    static void line(String what, long of, String... texts) {
        StringBuilder out = new StringBuilder(what).append(' ').append(of).append(':');
        for (String text : texts) {
            out.append(' ').append(text);
        }
        System.out.println(out);
    }
}
