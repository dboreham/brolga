import java.net.IDN;
import java.text.ParseException;

/**
 * Every step of ToASCII and ToUnicode (RFC 3490 section 4) with an input that makes it fail, and
 * the steps of Nameprep in the order they are judged: the exception, its message and its cause.
 */
public class IdnErrors {
    public static void main(String[] args) {
        // ToASCII step 2: an unassigned code point, a prohibited one, the right-to-left rules.
        String[] nameprep = {
            "ab\u0221c", "x.ab\u0221c", "a\u00ad\u0221", "\ud83d\ude00\u0221", "a\u0221\ud83d\ude00",
            "ab\u200ec", "ok.ab\u200ec.d", "AB\u00adC\u200e", "\uff21\u200e", "ab\ud800", "\u05d0\ud800",
            "a\u200eb", "ab\u00ad\u200e", "\u00a0\u1680", "\ue000", "\uf8ff", "\ufdd0", "\ufffd", "\u2ff0", "\u2000a",
            "\udb40\udc01", "\udbff\udffd",
            // Which of two faults is named.
            "\u0221\u200e", "\u200e\u0221", "\u05d0a\u200e", "\u05d0a\u0221", "\u0221\u05d0a", "\u200e\u05d0a",
            // RFC 3454 section 6: no letter of the other direction, and right-to-left at both ends.
            "\u05d0a", "ab.cd\u05d0a", "\u05d0abc", "abc\u05d0", "\u05d0ab\u05d0", "\u05d01", "1\u05d0",
            "a\u05d0b", "\u05d0\u05d0a1", "ab\u05d0cd1", "\u05d0\u00ad\u00ada", "\u00df\u05d0", "\u05d0 1",
            "\u0627\u0031", "\u05d0\ud840\udc00", "\u05d0-",
        };
        for (String name : nameprep) {
            step("2", name, 0);
        }
        // The same rules where they hold.
        for (String name : new String[] {"\u05d0", "\u0627\u0031\u0628", "\u05d0-\u05d0", "\u05d0.abc",
                "\u05d01\u05d1", "\u05d0\u0660"}) {
            step("2 holds", name, 0);
        }
        // Step 3: the host name rules, non-LDH before the hyphens.
        for (String name : new String[] {"a b", "a_b", "a,b", "a/b", "a:b", "a@b", "a[b", "a`b", "a{b", "a\u007fb",
                "a\u0001b", "-a", "a-", "-", "-_", "_-", "-\u00fc", "\u00fc-", "\u00fc_", "a\u2024b", "xn--\u00fc-",
                "-" + "a".repeat(70), "a".repeat(70) + "_", "\u00ad", "0z9AZ"}) {
            step("3", name, IDN.USE_STD3_ASCII_RULES);
            step("3 off", name, 0);
        }
        // Step 5: the ACE prefix on a label that is still to be encoded.
        for (String name : new String[] {"xn--\u00fc", "XN--\u00fc", "xN--a\u00df\u00fc", "\uff58\uff4e\uff0d\uff0d\u00fc",
                "xn--" + "\u00fc".repeat(70)}) {
            step("5", name, 0);
        }
        // Step 8: no character, or more than 63.
        for (String name : new String[] {"..", "a..", "a..b", ".a", "\u00ad.a", "\u1806", "a\uff0e\uff0e",
                "a".repeat(64), "\u00fc".repeat(58), "\u00fc".repeat(100), "a".repeat(64) + ".b"}) {
            step("8", name, 0);
        }
        // Faults in two labels of a name: the earlier one is named.
        for (String name : new String[] {"a b.\u200e", "\u200e.a b", "..a b", "a b..", "a..\u200e", "\u200e..",
                "a_b\u3002" + "a".repeat(64), "a".repeat(64) + "\uff61a_b", "\u0221\uff0exn--\u00fc"}) {
            step("first", name, 0);
            step("first", name, IDN.USE_STD3_ASCII_RULES);
        }
        System.out.println("ToUnicode");
        // Step 2: Nameprep refuses. Step 3: no prefix, also after Nameprep.
        unchanged("2", "xn--mnchen-3ya\u200e", "xn--\u0221", "\u05d0xn--a");
        unchanged("3", "example", "M\u00dcNCHEN", "xn-", "xn-a", "axn--mnchen-3ya", "\uff21\uff22");
        // Step 5: no Punycode: no digit, an early end, an overflow, a value outside Unicode, a
        // surrogate, a delimiter with nothing before it, a basic code point that is not ASCII.
        unchanged("5", "xn--a!", "xn--a_b", "xn--9", "xn--zz", "xn--99999999", "xn--99999999999999999999",
                "xn--zzzzzzzzzzzzzzzz", "xn--en32c", "xn--ab-cdefghijk", "xn--ib9b", "xn---a", "xn--\u00fc-a",
                "xn--a\u00ad\u00fc-", "xn--" + "a".repeat(60), "xn--" + "a".repeat(100_000) + "-tda");
        // Step 6: ToASCII refuses what was decoded: empty, prohibited, unassigned, too long.
        unchanged("6", "xn--", "xn--ks9h", "xn--6la", "xn--e28h", "xn--mnchen-3ya" + "a".repeat(80));
        // Step 7: ToASCII gives something else: ASCII alone, or text Nameprep changes.
        unchanged("7", "xn--abc-", "xn--ascii-", "xn--ida", "xn--nca", "xn--zca", "xn--tda-", "xn--mnchen-3yaa");
        System.out.println("with the host name rules");
        for (String label : new String[] {"xn--_-dha", "xn----eha", "xn--mnchen-3ya", "xn--_-", "xn---a-"}) {
            System.out.println(escape(label) + " " + escape(IDN.toUnicode(label, 0)) + " "
                    + escape(IDN.toUnicode(label, IDN.USE_STD3_ASCII_RULES)));
        }
    }

    private static void unchanged(String step, String... labels) {
        for (String label : labels) {
            for (int flag = 0; flag < 4; flag++) {
                String text = IDN.toUnicode(label, flag);
                System.out.println(step + " [" + flag + "] " + label.length() + " "
                        + (label.length() > 80 ? "" : escape(text)) + " " + text.equals(label));
            }
        }
    }

    private static void step(String step, String name, int flag) {
        try {
            System.out.println(step + " " + escape(name) + " -> " + escape(IDN.toASCII(name, flag)));
        } catch (IllegalArgumentException e) {
            StringBuilder line = new StringBuilder(step).append(' ').append(escape(name)).append(" !! ")
                    .append(e.getClass().getName()).append(": ").append(escape(e.getMessage()));
            if (e.getCause() instanceof ParseException cause) {
                line.append(" / ").append(escape(cause.getMessage())).append(" at ").append(cause.getErrorOffset());
            }
            System.out.println(line);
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
