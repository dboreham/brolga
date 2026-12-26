import java.text.*;
import java.util.*;
/**
 * Patterns with quotes read back the same from {@code toPattern}. Where one has a literal closing
 * brace only the formatted text is printed, since the JVM leaves that brace bare.
 */
public class MessageQuoting {
    public static void main(String[] args) {
        for (String p : new String[]{"it''s {0}", "''{0}''", "'{' {0} '}'", "a''b", "{0} o''clock", "{0,number,0 'o''clock'}", "{0,choice,0#it''s zero|1#'{'x'}'}", "{0,date,''yy}"}) {
            t("round " + p, () -> { var m = new MessageFormat(p, Locale.US); String q = m.toPattern(); Object[] a = {p.contains("date") ? new Date(0) : (Object) 0}; return (p.equals("'{' {0} '}'") ? "" : q + " | ") + m.format(a) + " | " + new MessageFormat(q, Locale.US).format(a); });
        }
    }
    interface C { Object run() throws Throwable; }
    static void t(String l, C c) {
        try { System.out.println(l + " = " + c.run()); }
        catch (Throwable e) {
            String m = e instanceof NullPointerException ? "" : ": " + e.getMessage();
            System.out.println(l + " ! " + e.getClass().getName() + m);
        }
    }
}
