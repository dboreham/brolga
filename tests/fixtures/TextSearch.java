/** Every `String.indexOf` form, at each offset within 16 positions and over surrogate pairs. */
public class TextSearch {
    static int digest;
    static int calls;

    static void see(int value) {
        digest = digest * 31 + value;
        calls++;
    }

    static void report(String label) {
        System.out.println(label + " " + calls + " " + digest);
        digest = 0;
        calls = 0;
    }

    static void searches(String text, String needle) {
        see(text.indexOf(needle));
        see(text.contains(needle) ? 1 : 0);
        for (int from = -2; from <= text.length() + 2; from += from < 3 || from > text.length() - 3 ? 1 : 7) {
            see(text.indexOf(needle, from));
        }
        int end = text.length();
        for (int cut = 0; cut <= Math.min(end, 3); cut++) {
            see(text.indexOf(needle, cut, end - cut >= cut ? end - cut : cut));
        }
    }

    static void searches(String text, int ch) {
        see(text.indexOf(ch));
        for (int from = -2; from <= text.length() + 2; from += from < 3 || from > text.length() - 3 ? 1 : 7) {
            see(text.indexOf(ch, from));
        }
        int end = text.length();
        for (int cut = 0; cut <= Math.min(end, 3); cut++) {
            see(text.indexOf(ch, cut, end - cut >= cut ? end - cut : cut));
        }
    }

    static void offsets() {
        String[] needles = {"b", "bc", "bcb", "aab", "baa", "abcdefghijklmnopq", "\u0100b"};
        for (String needle : needles) {
            for (int offset = 0; offset < 17; offset++) {
                for (int after : new int[] {0, 1, 15, 16, 33}) {
                    String text = "a".repeat(offset) + needle + "a".repeat(after);
                    searches(text, needle);
                    searches(text.substring(0, text.length() - after - 1), needle);
                    searches(text, needle.charAt(0));
                }
            }
            report("offsets " + needle.length() + " " + (int) needle.charAt(0));
        }
    }

    static void surrogates() {
        int pair = 0x1F600;
        String face = Character.toString(pair);
        char high = face.charAt(0);
        char low = face.charAt(1);
        for (int offset = 0; offset < 34; offset++) {
            String pad = "x".repeat(offset);
            String[] texts = {
                pad + face, pad + face + pad, pad + high, pad + low + high, pad + high + "x" + low,
                pad + high + high + low + low, pad + low + face,
            };
            for (String text : texts) {
                searches(text, pair);
                searches(text, (int) high);
                searches(text, (int) low);
                searches(text, face);
                searches(text, "" + low + high);
            }
        }
        for (int ch : new int[] {-1, 0x10000, 0x10FFFF, 0x110000, 0x1F600 + 0x10000, Integer.MIN_VALUE, Integer.MAX_VALUE, 'x' + 0x10000}) {
            searches("x\uD800\uDC00x\uDBFF\uDFFFx", ch);
        }
        report("surrogates");
    }

    static void worstCases() {
        String text = "a".repeat(200_000);
        for (int m : new int[] {1, 2, 17, 4_000, 50_000}) {
            String same = "a".repeat(m);
            see(text.indexOf(same));
            see(text.indexOf(same + "b"));
            see(text.indexOf("b" + same));
            see(text.indexOf(same + "b" + same));
            see((text + "b" + same).indexOf(same + "b" + same));
            report("repeated " + m);
        }
        String periodic = "aab".repeat(30_000);
        for (String needle : new String[] {"aab".repeat(100) + "b", "aab".repeat(100) + "aa", "ab".repeat(50), "aaab"}) {
            see(periodic.indexOf(needle));
            see((periodic + needle).indexOf(needle));
        }
        report("periodic");
        see("ab".repeat(1000).replace("ab", "c").length());
        see("a".repeat(100_000).replace("a".repeat(999) + "b", "c").length());
        see("a".repeat(100_000).replace("a".repeat(1000), "c").length());
        report("replace");
    }

    static void arguments() {
        String text = "hello";
        for (int[] range : new int[][] {{-1, 3}, {0, 6}, {4, 3}}) {
            try {
                text.indexOf('l', range[0], range[1]);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println(e.getMessage());
            }
            try {
                text.indexOf("l", range[0], range[1]);
            } catch (StringIndexOutOfBoundsException e) {
                System.out.println(e.getMessage());
            }
        }
        see(text.indexOf("", -4));
        see(text.indexOf("", 3));
        see(text.indexOf("", 99));
        see(text.indexOf("", 2, 2));
        see("".indexOf(""));
        see("".indexOf('a', -1));
        report("empty");
        String none = null;
        try {
            text.indexOf(none);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
        try {
            text.indexOf(none, 2);
        } catch (NullPointerException e) {
            System.out.println("NPE from");
        }
    }

    public static void main(String[] args) {
        offsets();
        surrogates();
        worstCases();
        arguments();
    }
}
