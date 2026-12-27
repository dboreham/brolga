import java.net.IDN;
import java.util.List;

/**
 * Whole names through the four methods of {@code IDN}, with the four combinations of the flags:
 * the four dots, empty labels, a trailing dot and a root alone, labels of 63 and 64 characters
 * before and after encoding, the ACE prefix in any case, decoded text that is no label, and names
 * far longer than a label, which take time in proportion to their length.
 */
public class IdnNames {
    public static void main(String[] args) {
        String[] dots = {".", "\u3002", "\uff0e", "\uff61"};
        for (String dot : dots) {
            for (String name : new String[] {"_", "_a", "a_", "a_b", "a__b", "__", "_a_b_", "m\u00fcnchen_de",
                    "xn--mnchen-3ya_DE", "_xn--mnchen-3ya"}) {
                show(name.replace("_", dot));
            }
        }
        for (String name : List.of("", "a", "example.com", "M\u00dcNCHEN.Example.", "a\u3002b\uff0ec\uff61d",
                "xn--mnchen-3ya.example", "XN--MNCHEN-3YA.EXAMPLE", "Xn--MnChEn-3Ya", "xN--maana-pta.com",
                "\uff58\uff4e\uff0d\uff0dmnchen-3ya", "xn--mnchen\u00ad-3ya", "\uff58\uff4e\uff0d\uff0dabc",
                "xn--", "xn---", "xn----", "xn--a", "xn---abc", "xn--abc-", "xn--ascii-", "xn--\u00fc", "xn--a\u00fc-",
                "XN--\u00fc", "\u00fc-xn--", "xn--\u00df", "\u00df", "xn--zzzzzzzzzz", "xn--99999999999999",
                "xn--nxasmq6b", "xn--mnchen-3ya.xn--\u00fc.xn--a", "xn--q6jb", "xn--71n-8y3bh", "a\u2024b.c",
                "\u2488com", "a b", "-a", "a-", "-", "_a", "a\u0000b", "-\u00fc", "\u00fc-", "\u00fc_", "a.-\u00fc.b",
                "\u00ad", "a\u00ad", "\u00ad.a", "\ud800", "a\udc00b", "\udc00\ud800", "\ud83d\ude00",
                "xn--ls8h", "\u0221.a", "a.\u05d0", "\u05d0.a", "a..b\u200e", "\u200e..b")) {
            show(name);
        }
        for (String unit : new String[] {"a", "\u00fc", "\u4e00", "\ud840\udc00"}) {
            for (int count : new int[] {1, 14, 15, 27, 28, 29, 55, 56, 57, 58, 59, 62, 63, 64, 65, 70}) {
                String label = unit.repeat(count);
                lengths(unit, count, label);
                lengths(unit, count, label + ".b");
                lengths(unit, count, "a" + label);
            }
        }
        // The prefix and the encoded form of a long label, and one character more.
        for (int count = 50; count <= 60; count++) {
            String label = "a".repeat(count) + "\u00fc";
            lengths("a\u00fc", count, label);
            String ace = "xn--" + "a".repeat(count) + "-eha";
            System.out.println(count + " back " + IDN.toUnicode(ace).length());
        }
        for (int flag : new int[] {-1, 4, 7, 8, Integer.MIN_VALUE}) {
            System.out.println("flag " + flag + " " + ascii("\u00fc\u0221", flag) + " " + ascii("_\u00fc", flag));
        }
        System.out.println(IDN.ALLOW_UNASSIGNED + " " + IDN.USE_STD3_ASCII_RULES);
        System.out.println(escape(IDN.toASCII("B\u00fccher.de")) + " " + escape(IDN.toUnicode("xn--bcher-kva.de")));
        longNames(args.length > 0 ? Integer.parseInt(args[0]) : 100_000);
        nulls();
    }

    private static void longNames(int length) {
        String[] units = {"a", ".a", "a.", "\u00fc", "\u00fc.", "\u00ad", "a\u0301\u0323", "\u0301", "\ufdfa",
                "\u1100\u1161\u11a8", "\u05d0", "\ud800", "\u0221", "xn--", "xn--mnchen-3ya."};
        for (String unit : units) {
            // Many labels, or one label of ASCII, to the length the argument gives, or 100,000. A single label that needs
            // Nameprep stays within what OpenJDK 25 takes; IdnDifferences goes further.
            boolean far = unit.indexOf('.') >= 0 || unit.equals("a") || unit.equals("xn--");
            int size = far ? length : unit.equals("\ufdfa") ? 10 : 200;
            String name = unit.repeat(size / unit.length());
            for (int flag : new int[] {0, 1}) {
                String ascii;
                try {
                    ascii = "length " + IDN.toASCII(name, flag).length();
                } catch (IllegalArgumentException e) {
                    ascii = "refused " + e.getMessage().length();
                }
                System.out.println(escape(unit) + " " + flag + " " + ascii + " " + IDN.toUnicode(name, flag).length());
            }
        }
        // Nothing but what Nameprep deletes, around one letter.
        System.out.println(IDN.toASCII("\u00ad".repeat(1_000) + "A" + "\u200c".repeat(1_000)));
        String ace = "xn--" + "9".repeat(1_000);
        System.out.println(IDN.toUnicode(ace).length() + " " + IDN.toUnicode("xn--" + "a-".repeat(500)).length());
    }

    private static void nulls() {
        for (Runnable call : new Runnable[] {() -> IDN.toASCII(null), () -> IDN.toASCII(null, 3),
                () -> IDN.toUnicode(null), () -> IDN.toUnicode(null, 3)}) {
            try {
                call.run();
                System.out.println("no exception");
            } catch (NullPointerException e) {
                System.out.println("NullPointerException");
            }
        }
    }

    private static void lengths(String unit, int count, String name) {
        System.out.println(escape(unit) + " " + count + " " + ascii(name, 0) + " | "
                + escape(IDN.toUnicode(name)).length());
        try {
            String ace = IDN.toASCII(name);
            System.out.println("  back " + (IDN.toUnicode(ace).length()) + " " + IDN.toASCII(ace).equals(ace));
        } catch (IllegalArgumentException e) {
            System.out.println("  no way back");
        }
    }

    private static void show(String name) {
        for (int flag = 0; flag < 4; flag++) {
            System.out.println(escape(name) + " [" + flag + "] " + ascii(name, flag) + " | "
                    + escape(IDN.toUnicode(name, flag)));
        }
        System.out.println("  " + (IDN.toUnicode(name).equals(IDN.toUnicode(name, 0))) + " "
                + ascii(name, 0).equals(plain(name)));
    }

    private static String plain(String name) {
        try {
            return escape(IDN.toASCII(name));
        } catch (IllegalArgumentException e) {
            return escape(e.getMessage());
        }
    }

    private static String ascii(String name, int flag) {
        try {
            return escape(IDN.toASCII(name, flag));
        } catch (IllegalArgumentException e) {
            return escape(e.getMessage());
        }
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }
}
