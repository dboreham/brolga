/** parse*, valueOf, decode and toString in every radix, with overflow and malformed input. */
public class NumberParsing {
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
        t("pi null", () -> Integer.parseInt(null));
        t("pi empty", () -> Integer.parseInt(""));
        t("pi abc", () -> Integer.parseInt("abc"));
        t("pi -", () -> Integer.parseInt("-"));
        t("pi +", () -> Integer.parseInt("+"));
        t("pi big", () -> Integer.parseInt("2147483648"));
        t("pi min", () -> Integer.parseInt("-2147483648"));
        t("pi radix", () -> Integer.parseInt("zz", 37));
        t("pi radix1", () -> Integer.parseInt("1", 1));
        t("pi r36 big", () -> Integer.parseInt("zzzzzzz", 36));
        t("pi r16 bad", () -> Integer.parseInt("fg", 16));
        t("pi space", () -> Integer.parseInt(" 1"));
        t("pi unicode digit", () -> Integer.parseInt("٣٤"));
        t("pi range", () -> Integer.parseInt("x123y", 1, 4, 10));
        t("pi range bad", () -> Integer.parseInt("x123y", 1, 9, 10));
        t("pi range bad2", () -> Integer.parseInt("x12a3y", 1, 5, 10));
        t("pi range empty", () -> Integer.parseInt("x123y", 2, 2, 10));
        t("pui -1", () -> Integer.parseUnsignedInt("-1"));
        t("pui big", () -> Integer.parseUnsignedInt("4294967296"));
        t("pui max", () -> Integer.parseUnsignedInt("4294967295"));
        t("pui r16", () -> Integer.parseUnsignedInt("ffffffff", 16));
        t("pui r16 big", () -> Integer.parseUnsignedInt("100000000", 16));
        t("pui empty", () -> Integer.parseUnsignedInt(""));
        t("pui null", () -> Integer.parseUnsignedInt(null));
        t("decode", () -> Integer.decode("0x1F") + " " + Integer.decode("-#10") + " " + Integer.decode("010") + " " + Integer.decode("-0") + " " + Integer.decode("+0X7fffffff"));
        t("decode bad", () -> Integer.decode("0x"));
        t("decode empty", () -> Integer.decode(""));
        t("decode --", () -> Integer.decode("--1"));
        t("decode sign after", () -> Integer.decode("0x-1"));
        t("decode min", () -> Integer.decode("-0x80000000"));
        t("decode over", () -> Integer.decode("0x80000000"));
        t("decode null", () -> Integer.decode(null));
        t("pl big", () -> Long.parseLong("9223372036854775808"));
        t("pl r", () -> Long.parseLong("-zzzzzzzzzzzzz", 36));
        t("pl abc", () -> Long.parseLong("12L"));
        t("pul big", () -> Long.parseUnsignedLong("18446744073709551616"));
        t("pul max", () -> Long.parseUnsignedLong("18446744073709551615"));
        t("pul -", () -> Long.parseUnsignedLong("-0"));
        t("ps big", () -> Short.parseShort("40000"));
        t("ps r", () -> Short.parseShort("-8000", 16));
        t("pb big", () -> Byte.parseByte("200"));
        t("pb r", () -> Byte.parseByte("80", 16));
        t("pb abc", () -> Byte.parseByte("x"));
        t("sdecode", () -> Short.decode("0x8000"));
        t("bdecode", () -> Byte.decode("0x80"));
        t("toString r", () -> Integer.toString(-255, 16) + " " + Integer.toString(255, 99) + " " + Long.toString(Long.MIN_VALUE, 36) + " " + Integer.toUnsignedString(-1, 2) + " " + Long.toUnsignedString(-1L, 36));
        t("hex", () -> Integer.toHexString(-1) + " " + Integer.toOctalString(-1) + " " + Integer.toBinaryString(5) + " " + Long.toHexString(Long.MIN_VALUE));
        t("misc", () -> Integer.reverse(1) + " " + Integer.highestOneBit(100) + " " + Integer.signum(-5) + " " + Integer.compress(0xCAFEBABE, 0xFF00FFF0) + " " + Integer.expand(0xCAFEBABE, 0xFF00FFF0) + " " + Long.compress(-1L, 0xF0F0L) + " " + Integer.rotateLeft(1, 33) + " " + Integer.toUnsignedLong(-1) + " " + Integer.hashCode(5) + " " + Long.hashCode(-1L));
        t("pi null r1", () -> Integer.parseInt(null, 1));
        t("pi empty r1", () -> Integer.parseInt("", 1));
        t("pi empty r16", () -> Integer.parseInt("", 16));
        t("pi cs null", () -> Integer.parseInt(null, 0, 1, 10));
        t("pi cs r1", () -> Integer.parseInt("12", 0, 2, 1));
        t("pi cs badrange r1", () -> Integer.parseInt("12", 0, 5, 1));
        t("pi cs over", () -> Integer.parseInt("x2147483648y", 1, 11, 10));
        t("pi cs over16", () -> Integer.parseInt("x80000000y", 1, 9, 16));
        t("pi cs minus", () -> Integer.parseInt("x-y", 1, 2, 10));
        t("pi cs minus16", () -> Integer.parseInt("x-y", 1, 2, 16));
        t("pi cs bad16", () -> Integer.parseInt("xfgy", 1, 3, 16));
        t("pi cs min", () -> Integer.parseInt("x-2147483648y", 1, 12, 10));
        t("pi cs neg begin", () -> Integer.parseInt("12", -1, 2, 10));
        t("pi cs empty r16", () -> Integer.parseInt("x", 1, 1, 16));
        t("pi cs plus", () -> Integer.parseInt("+5", 0, 2, 10));
        t("pi cs leading sign err", () -> Integer.parseInt("x+a", 1, 3, 16) );
        t("pi cs err at 0", () -> Integer.parseInt("xay", 1, 2, 10) );
        t("pi cs over long", () -> Integer.parseInt("x99999999999y", 1, 12, 10));
        t("pui long", () -> Integer.parseUnsignedInt("99999999999999999999"));
        t("pui long16", () -> Integer.parseUnsignedInt("1ffffffffffffffff", 16));
        t("pui bad", () -> Integer.parseUnsignedInt("12x"));
        t("pui +", () -> Integer.parseUnsignedInt("+5") + " " + Integer.parseUnsignedInt("+"));
        t("pui plus", () -> Integer.parseUnsignedInt("+"));
        t("pui r1", () -> Integer.parseUnsignedInt("1", 1));
        t("pui null r1", () -> Integer.parseUnsignedInt(null, 1));
        t("pui cs", () -> Integer.parseUnsignedInt("x4294967295y", 1, 11, 10));
        t("pui cs over", () -> Integer.parseUnsignedInt("x4294967296y", 1, 11, 10));
        t("pui cs minus", () -> Integer.parseUnsignedInt("x-1y", 1, 3, 10));
        t("pui cs bad", () -> Integer.parseUnsignedInt("x1a1y", 1, 4, 10));
        t("pui cs empty", () -> Integer.parseUnsignedInt("x", 1, 1, 10));
        t("pul long", () -> Long.parseUnsignedLong("999999999999999999999"));
        t("pul cs over", () -> Long.parseUnsignedLong("x18446744073709551616y", 1, 21, 10));
        t("pul bad", () -> Long.parseUnsignedLong("1x"));
        t("pl cs bad", () -> Long.parseLong("x1a1y", 1, 4, 10));
        t("pl cs over", () -> Long.parseLong("x9223372036854775808y", 1, 20, 10));
        t("decode -over", () -> Integer.decode("-0x80000001"));
        t("decode over10", () -> Integer.decode("2147483648"));
        t("decode -over10", () -> Integer.decode("-2147483649"));
        t("decode oct over", () -> Integer.decode("040000000000"));
        t("decode #", () -> Integer.decode("#"));
        t("decode -", () -> Integer.decode("-"));
        t("decode +", () -> Integer.decode("+"));
        t("decode 0", () -> Integer.decode("0") + " " + Integer.decode("00") + " " + Integer.decode("-00"));
        t("decode 08", () -> Integer.decode("08"));
        t("decode 0x+", () -> Integer.decode("0x+1"));
        t("decode #-", () -> Integer.decode("#-1"));
        t("decode 0-", () -> Integer.decode("0-1"));
        t("decode space", () -> Integer.decode(" 1"));
        t("ldecode", () -> Long.decode("-0x8000000000000000") + " " + Long.decode("#7fffffffffffffff"));
        t("ldecode over", () -> Long.decode("0x8000000000000000"));
        t("sdecode bad", () -> Short.decode("0xg"));
        t("sdecode neg", () -> Short.decode("-0x8001"));
        t("bdecode -", () -> Byte.decode("-129"));
        t("ps bad", () -> Short.parseShort("1x", 16));
        t("ps r", () -> Short.parseShort("1", 99));
        t("ps null", () -> Short.parseShort(null));
        t("pb over int", () -> Byte.parseByte("99999999999"));
        t("compare", () -> Integer.compare(5, 3) + " " + Integer.compare(-5, 3) + " " + Long.compare(1, 9) + " " + Integer.compareUnsigned(-1, 1) + " " + Long.compareUnsigned(1, -1) + " " + Short.compare((short)1,(short)9) + " " + Byte.compare((byte)-100,(byte)100) + " " + Character.compare('a','z') + " " + Short.compareUnsigned((short)-1,(short)1) + " " + Byte.compareUnsigned((byte)-1,(byte)1));
        t("divu", () -> Integer.divideUnsigned(-1, 3) + " " + Integer.remainderUnsigned(-1, 3) + " " + Long.divideUnsigned(-1L, 3) + " " + Long.remainderUnsigned(-1L, 3) + " " + Long.divideUnsigned(-1L, -2L) + " " + Long.remainderUnsigned(-1L, -2L) + " " + Long.divideUnsigned(5, -1L));
        t("divu0", () -> Integer.divideUnsigned(1, 0));
        t("remu0", () -> Long.remainderUnsigned(1, 0));
        t("ldivu0", () -> Long.divideUnsigned(1, 0));
        t("ceil", () -> Integer.toString(Integer.MIN_VALUE, 2) + " " + Integer.toString(0, 37) + " " + Long.toString(-0L, 36) + " " + Integer.toUnsignedString(0, 99) + " " + Long.toUnsignedString(5, 1));
        t("nlz", () -> Long.numberOfLeadingZeros(0) + " " + Long.numberOfTrailingZeros(Long.MIN_VALUE) + " " + Long.bitCount(-1L) + " " + Long.reverse(1L) + " " + Long.reverseBytes(1L) + " " + Long.highestOneBit(-1L) + " " + Long.lowestOneBit(12) + " " + Long.signum(-9) + " " + Long.rotateRight(1L, 1) + " " + Long.expand(0xFFL, 0xF0F0L));
        t("lmisc", () -> Long.toBinaryString(-1L).length() + " " + Long.toOctalString(Long.MIN_VALUE) + " " + Long.toUnsignedString(Long.MIN_VALUE) + " " + Long.toString(Long.MIN_VALUE));
        t("short", () -> Short.reverseBytes((short) 0x1234) + " " + Short.toUnsignedInt((short) -1) + " " + Short.hashCode((short) -1) + " " + Byte.toUnsignedInt((byte) -1) + " " + Byte.toUnsignedLong((byte) -1) + " " + Short.toString((short) -5) + " " + Byte.hashCode((byte) -3));
        radixes();
        boundaries();
        random();
    }

    /** A string, as a sequence that is not a {@code String}. */
    record Letters(String text) implements CharSequence {
        public int length() {
            return text.length();
        }

        public char charAt(int index) {
            return text.charAt(index);
        }

        public CharSequence subSequence(int begin, int end) {
            return text.subSequence(begin, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    static void all(String s, int radix) {
        String n = "\"" + s + "\" r" + radix;
        t("i " + n, () -> Integer.parseInt(s, radix));
        t("l " + n, () -> Long.parseLong(s, radix));
        t("ui " + n, () -> Integer.parseUnsignedInt(s, radix));
        t("ul " + n, () -> Long.parseUnsignedLong(s, radix));
        t("vi " + n, () -> Integer.valueOf(s, radix));
        t("vl " + n, () -> Long.valueOf(s, radix));
        t("di " + n, () -> Integer.decode(s));
        t("dl " + n, () -> Long.decode(s));
        if (radix == 10) {
            t("i1 " + n, () -> Integer.parseInt(s) + " " + Integer.valueOf(s));
            t("l1 " + n, () -> Long.parseLong(s) + " " + Long.valueOf(s));
        }
        for (CharSequence c : new CharSequence[] {s, new StringBuilder(s), new Letters(s)}) {
            t("ri " + n, () -> Integer.parseInt(c, 0, c.length(), radix));
            t("rl " + n, () -> Long.parseLong(c, 0, c.length(), radix));
            t("rui " + n, () -> Integer.parseUnsignedInt(c, 0, c.length(), radix));
            t("rul " + n, () -> Long.parseUnsignedLong(c, 0, c.length(), radix));
        }
    }

    /** Lengths around 9 and 18 digits, both ends of each range, signs and characters past ASCII. */
    static void boundaries() {
        String[] strings = {
            "999999999", "-999999999", "+999999999", "1000000000", "-1000000000", "0000000001",
            "00000000000000000001", "999999999999999999", "-999999999999999999",
            "1000000000000000000", "-1000000000000000000", "2147483646", "2147483647",
            "2147483648", "-2147483648", "-2147483649", "4294967295", "4294967296",
            "9223372036854775806", "9223372036854775807", "9223372036854775808",
            "-9223372036854775808", "-9223372036854775809", "18446744073709551615",
            "18446744073709551616", "+", "-", "+-1", "-+1", "++", "", "0", "+0", "-0", "1-",
            "12345678x", "x12345678", "1234567890x", "/", ":", "1:", "1/", "\u0663\u0664",
            "-\uff11\uff12", "1\u0663", "\uff21", "\uff5a", "\u00b2", "\u2164", "\ud835\udfcf",
            "1\ud835\udfcf", "\ud835", "-\udfcf", "\u2212\u0031"};
        for (String s : strings) {
            all(s, 10);
            all(s, 16);
            all(s, 36);
        }
        for (int radix : new int[] {-1, 0, 1, 2, 36, 37}) {
            all("1", radix);
            all("", radix);
        }
        t("i null", () -> Integer.parseInt((String) null, 10));
        t("l null", () -> Long.parseLong((String) null, 10));
        for (int radix = 2; radix <= 36; radix++) {
            for (long end : new long[] {Integer.MAX_VALUE, Integer.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE}) {
                String s = Long.toString(end, radix);
                all(s, radix);
                all(s + "0", radix);
                all(s.substring(0, s.length() - 1) + Character.forDigit(
                        (Character.digit(s.charAt(s.length() - 1), radix) + 1) % radix, radix), radix);
            }
        }
    }

    /** Random strings, mostly digits, with a fixed seed. */
    static void random() {
        String alphabet = "0123456789012345678901234567890123456789+-aAfFzZ xX#\u0663\uff15\ud835\udfcf";
        java.util.Random random = new java.util.Random(696);
        for (int k = 0; k < 1500; k++) {
            StringBuilder b = new StringBuilder(k % 3 == 0 ? "-" : k % 7 == 0 ? "+" : "");
            int length = random.nextInt(22);
            boolean decimal = k % 2 == 0;
            for (int i = 0; i < length; i++) {
                b.append(alphabet.charAt(random.nextInt(decimal ? 10 : alphabet.length())));
            }
            all(b.toString(), k % 5 == 0 ? 2 + random.nextInt(35) : 10);
        }
    }

    static void radixes() {
        int[] ints = {0, 1, -1, 7, -36, 255, Integer.MAX_VALUE, Integer.MIN_VALUE, 0x12345678, -0x12345678};
        long[] longs = {0, -1, Long.MAX_VALUE, Long.MIN_VALUE, 0x123456789ABCDEFL, -1234567890123L};
        for (int radix = -1; radix <= 38; radix++) {
            StringBuilder line = new StringBuilder("radix " + radix + ":");
            for (int v : ints) {
                String s = Integer.toString(v, radix);
                String u = Integer.toUnsignedString(v, radix);
                line.append(' ').append(s).append('/').append(u);
                int r = radix;
                t("  parseInt " + s + " r" + radix, () -> Integer.parseInt(s, r) + " " + Integer.valueOf(s, r) + " "
                        + Integer.parseUnsignedInt(u, r) + " " + Integer.parseInt(s.toUpperCase(), r));
            }
            for (long v : longs) {
                String s = Long.toString(v, radix);
                String u = Long.toUnsignedString(v, radix);
                line.append(' ').append(s).append('/').append(u);
                int r = radix;
                t("  parseLong " + s + " r" + radix, () -> Long.parseLong(s, r) + " " + Long.valueOf(s, r) + " "
                        + Long.parseUnsignedLong(u, r));
            }
            System.out.println(line);
        }
        for (int v : ints) {
            System.out.println("bits " + Integer.toHexString(v) + " " + Integer.toOctalString(v) + " "
                    + Integer.toBinaryString(v) + " " + Integer.bitCount(v) + " " + Integer.numberOfLeadingZeros(v) + " "
                    + Integer.numberOfTrailingZeros(v) + " " + Integer.reverse(v) + " " + Integer.reverseBytes(v) + " "
                    + Integer.highestOneBit(v) + " " + Integer.lowestOneBit(v) + " " + Integer.rotateLeft(v, 5) + " "
                    + Integer.rotateRight(v, -3) + " " + Integer.signum(v) + " " + Integer.toUnsignedLong(v) + " "
                    + Integer.compress(v, 0x0F0F0F0F) + " " + Integer.expand(v, 0xF0F0F0F0) + " "
                    + Integer.divideUnsigned(v, 7) + " " + Integer.remainderUnsigned(v, 7) + " "
                    + Integer.compareUnsigned(v, 1) + " " + Integer.hashCode(v) + " " + Integer.sum(v, 1) + " "
                    + Integer.max(v, 3) + " " + Integer.min(v, 3));
        }
        for (long v : longs) {
            System.out.println("lbits " + Long.toHexString(v) + " " + Long.toOctalString(v) + " "
                    + Long.toBinaryString(v) + " " + Long.bitCount(v) + " " + Long.numberOfLeadingZeros(v) + " "
                    + Long.numberOfTrailingZeros(v) + " " + Long.reverse(v) + " " + Long.reverseBytes(v) + " "
                    + Long.highestOneBit(v) + " " + Long.lowestOneBit(v) + " " + Long.rotateLeft(v, 5) + " "
                    + Long.signum(v) + " " + Long.compress(v, 0x0F0F0F0F0F0F0F0FL) + " " + Long.expand(v, -2L) + " "
                    + Long.divideUnsigned(v, 7) + " " + Long.remainderUnsigned(v, 7) + " " + Long.divideUnsigned(v, -7)
                    + " " + Long.remainderUnsigned(v, -7) + " " + Long.compareUnsigned(v, 1) + " " + Long.hashCode(v));
        }
        String[] decodes = {"0", "-0", "+0", "0x10", "0X10", "#10", "-#10", "010", "-010", "08", "0x", "#", "-", "+", "",
            "0x-1", "--1", "2147483647", "2147483648", "-2147483648", "0x7fffffff", "-0x80000000", "0x80000000",
            "037777777777", "9223372036854775807", "-9223372036854775808", " 1", "1 ", "0x1g"};
        for (String d : decodes) {
            t("decode " + d, () -> Integer.decode(d) + " " + Long.decode(d));
            t("ldecode " + d, () -> Long.decode(d));
            t("sdecode " + d, () -> Short.decode(d) + " " + Byte.decode(d));
        }
        String[] shorts = {"32767", "-32768", "32768", "-32769", "127", "-128", "128", "ff", "-80", "x"};
        for (String s : shorts) {
            t("short " + s, () -> Short.parseShort(s) + " " + Short.valueOf(s));
            t("short16 " + s, () -> Short.parseShort(s, 16));
            t("byte " + s, () -> Byte.parseByte(s) + " " + Byte.valueOf(s));
            t("byte16 " + s, () -> Byte.parseByte(s, 16));
        }
    }
}
