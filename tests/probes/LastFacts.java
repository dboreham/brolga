import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.text.CharacterIterator;
import java.text.StringCharacterIterator;
import java.util.logging.*;
import java.util.regex.*;

/** What the JVM does where the last methods to be written again have a choice. */
public class LastFacts {
    static final class Value extends Level {
        Value(String name, int value) { super(name, value); }
    }

    static class Traced extends Handler {
        final StringBuilder calls = new StringBuilder();
        @Override public void publish(LogRecord record) { }
        @Override public void flush() { }
        @Override public void close() { }
        @Override public Level getLevel() { calls.append("getLevel "); return super.getLevel(); }
        @Override public Filter getFilter() { calls.append("getFilter "); return super.getFilter(); }
    }

    static String show(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) out.append(c < ' ' || c > '~' ? String.format("<%04x>", (int) c) : "" + c);
        return out.toString();
    }

    static void levels() {
        Level nearOff = new Value("NEAR_OFF", Integer.MAX_VALUE - 1), likeOff = new Value("LIKE_OFF", Integer.MAX_VALUE),
                likeAll = new Value("LIKE_ALL", Integer.MIN_VALUE);
        Level[] all = {Level.ALL, likeAll, Level.INFO, Level.SEVERE, nearOff, likeOff, Level.OFF};
        for (Level of : all) {
            StringBuilder line = new StringBuilder("handler " + of.getName() + ":");
            for (Level on : all) {
                Traced handler = new Traced();
                handler.setLevel(of);
                handler.setFilter(r -> { handler.calls.append("filter "); return true; });
                LogRecord record = new LogRecord(on, "m") {
                    @Override public Level getLevel() { handler.calls.append("record.getLevel "); return super.getLevel(); }
                };
                handler.calls.setLength(0);
                boolean answer = handler.isLoggable(record);
                line.append("\n    record ").append(on.getName()).append(" ").append(answer).append(" [").append(handler.calls.toString().trim()).append("]");
            }
            System.out.println(line);
        }
        Traced handler = new Traced();
        System.out.println("null record " + handler.isLoggable(null) + " [" + handler.calls.toString().trim() + "]");
        handler.setFilter(r -> { throw new IllegalStateException("filter"); });
        try { System.out.println(handler.isLoggable(new LogRecord(Level.INFO, "m"))); } catch (RuntimeException e) { System.out.println("filter throws: " + e); }
    }

    static void paths() {
        String[][] cases = {{""}, {"", ""}, {"", "a"}, {"a", ""}, {"a", "", "b"}, {"/"}, {"//"}, {"///a"}, {"a//b///c"}, {"a/"}, {"a///"}, {"/", "/"},
                {"/", "a"}, {"a/", "/b/"}, {"a", "/"}, {"", "/"}, {"", "/a"}, {".", ".."}, {"a\\b"}, {"\0"}, {"a\0//b", "c/"}, {"a//", "", "b\0/"},
                {"a\ud800b"}, {"a//\udc00/"}, {"\0\ud800"}, {"\ud83d\ude00/"}, {"\u00e9//"}};
        for (String[] c : cases) {
            String[] more = java.util.Arrays.copyOfRange(c, 1, c.length);
            String name = show(String.join("|", c));
            try {
                Path p = Path.of(c[0], more);
                System.out.println("path " + name + " -> [" + show(p.toString()) + "] names " + p.getNameCount() + " absolute " + p.isAbsolute());
            } catch (InvalidPathException e) {
                System.out.println("path " + name + " -> input [" + show(e.getInput()) + "] index " + e.getIndex() + " reason " + e.getReason());
            }
        }
    }

    static void escapes() {
        String[] patterns = {"\\u0041", "\\u00e9", "\\u004", "\\u", "\\u004g", "\\ud83d\\ude00", "\\ud83d\\ude0", "\\ud83d\\u0041", "\\ud83d\\u",
                "\\ud83d\\", "\\ud83d", "\\ude00", "\\ude00\\ud83d", "\\ud83d\\ud83d\\ude00", "\\ud83dx", "\\ud83d\ude00", "\ud83d" + "\\ude00",
                "\\ud83d\\ude00+", "[\\ud83d\\ude00]", "[\\ud83d\\ude00-\\ud83d\\ude02]", "[\\ud83d\\u0041]", "[\\ud83d]", "\\ud83d\\\\ude00",
                "\\ud83d\\Qx\\E", "\\ud83d \\ude00", "\\u0041{2}", "\\u0028", "\\ud83d\\ude00\\u0041", "\\ud83d\\ug", "\\ud83d(\\ude00)", "\\uD83D\\uDE00", "\\u 0041"};
        String[] texts = {"A", "AA", "\u00e9", "\ud83d\ude00", "\ud83d", "\ude00", "\ud83dA", "\ud83d\ude00A", "\ud83d\ude00\ud83d\ude00", "\ud83d\ud83d\ude00", "\ud83d\ude01", "\ude00\ud83d", "\ud83dx", "("};
        for (int flags : new int[] {0, Pattern.COMMENTS}) {
            for (String p : patterns) {
                StringBuilder line = new StringBuilder("escape " + (flags == 0 ? "" : "(COMMENTS) ") + show(p) + " ->");
                try {
                    Pattern compiled = Pattern.compile(p, flags);
                    for (String t : texts) {
                        Matcher m = compiled.matcher(t);
                        if (m.matches()) line.append(" matches ").append(show(t));
                        else if (m.reset().find()) line.append(" finds ").append(m.start()).append("-").append(m.end()).append(" in ").append(show(t));
                    }
                } catch (PatternSyntaxException e) {
                    line.append(" ").append(e.getDescription()).append(" at ").append(e.getIndex());
                }
                System.out.println(line);
            }
        }
        String[] commented = {"\\ud83d#c\n\\ude00", "\\u00#c\n41", "\\ud83d\\ude#c\n00", "\\u0 0 4 1"};
        for (String p : commented) {
            try { System.out.println("comment " + show(p) + " emoji " + Pattern.compile(p, Pattern.COMMENTS).matcher("\ud83d\ude00").matches() + " A " + Pattern.compile(p, Pattern.COMMENTS).matcher("A").matches()); }
            catch (PatternSyntaxException e) { System.out.println("comment " + show(p) + " " + e.getDescription() + " at " + e.getIndex()); }
        }
    }

    static void previous() {
        StringCharacterIterator it = new StringCharacterIterator("abcd", 1, 3, 3);
        for (int i = 0; i < 4; i++) { char c = it.previous(); System.out.println("previous " + (c == CharacterIterator.DONE ? "DONE" : "" + c) + " at " + it.getIndex()); }
        it = new StringCharacterIterator("");
        System.out.println("empty previous " + (it.previous() == CharacterIterator.DONE) + " at " + it.getIndex());
    }

    public static void main(String[] args) { levels(); paths(); escapes(); previous(); }
}
