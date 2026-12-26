import java.util.logging.*;

/** Which logp call Logger.entering(String, String, Object[]) makes for no array, an empty one and a filled one. */
public class EnteringNull {
    static class Seen extends Logger {
        Seen() { super("seen", null); setLevel(Level.FINER); setUseParentHandlers(false); }
        @Override public boolean isLoggable(Level l) { System.out.println("  isLoggable " + l); return super.isLoggable(l); }
        @Override public void logp(Level l, String c, String m, String s) { System.out.println("  logp/4 " + s); super.logp(l, c, m, s); }
        @Override public void logp(Level l, String c, String m, String s, Object p) { System.out.println("  logp/5 one " + s); super.logp(l, c, m, s, p); }
        @Override public void logp(Level l, String c, String m, String s, Object[] p) { System.out.println("  logp/5 array " + s + " " + (p == null ? "null" : p.length)); super.logp(l, c, m, s, p); }
        @Override public void log(LogRecord r) { System.out.println("  log " + r.getMessage() + " " + (r.getParameters() == null ? "null" : r.getParameters().length)); }
    }
    public static void main(String[] a) {
        Seen seen = new Seen();
        for (Object[] p : new Object[][] {null, {}, {"x"}, {"x", null, "z"}}) {
            System.out.println("params " + (p == null ? "null" : p.length));
            seen.entering("C", "m", p);
        }
        seen.setLevel(Level.INFO);
        System.out.println("not loggable");
        seen.entering("C", "m", (Object[]) null);
        seen.entering("C", "m", new Object[] {"x"});
    }
}
