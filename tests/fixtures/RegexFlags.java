import java.util.regex.Pattern;

/** Pattern.compile with flags no constant names: the message, and which error comes first. */
public class RegexFlags {
    static void compile(String regex, int flags) {
        String result;
        try {
            result = Pattern.compile(regex, flags).pattern();
        } catch (NullPointerException e) {
            result = "NPE";
        } catch (IllegalArgumentException e) {
            result = e.getClass().getName() + " " + e.getMessage().lines().findFirst().orElse("");
        }
        System.out.println(Integer.toHexString(flags) + " " + result);
    }

    public static void main(String[] args) {
        for (int flags : new int[] {0, 0x200, 0x202, 0x102, 0x17f, 0x400, -1, Integer.MIN_VALUE | 1}) {
            compile(null, flags);
            compile("a", flags);
            compile("(", flags);
        }
        try {
            Pattern.compile(null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
    }
}
