import java.io.*;
import java.nio.file.*;
import java.text.StringCharacterIterator;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.logging.*;

/** Small library methods: the order of calls, what is refused, and the state after a failure. */
public class FlaggedMethods {
    interface Body { Object run() throws Throwable; }

    /** A NullPointerException's message is printed by show's callers only where the JDK chooses it. */
    static void show(String name, Body body) {
        String text;
        try {
            text = String.valueOf(body.run());
        } catch (NullPointerException e) {
            text = "NullPointerException";
        } catch (Throwable t) {
            text = t.getClass().getName() + ": " + t.getMessage();
        }
        System.out.println(name + " -> " + text);
    }

    static class Scripted extends InputStream {
        final Deque<Object> answers = new ArrayDeque<>();
        final StringBuilder calls = new StringBuilder();
        Scripted(Object... script) { answers.addAll(List.of(script)); }
        private Object answer(int otherwise) throws IOException {
            Object a = answers.isEmpty() ? Integer.valueOf(otherwise) : answers.poll();
            if (a instanceof IOException e) throw e;
            if (a instanceof RuntimeException e) throw e;
            return a;
        }
        @Override public int read() throws IOException {
            calls.append("read() ");
            return (Integer) answer(-1);
        }
        @Override public long skip(long n) throws IOException {
            calls.append("skip(" + n + ") ");
            return (Integer) answer(0);
        }
    }

    static void streams() {
        for (Object[] script : new Object[][] {{7, 8, -1}, {new IOException("first")}, {7, new IOException("second"), 9},
                {7, new IllegalStateException("unchecked"), 9}, {-1}, {-2, 5}, {300, 511, 1, 2}}) {
            Scripted s = new Scripted(script);
            byte[] b = new byte[5];
            show("read " + Arrays.toString(script), () -> s.read(b, 1, 3));
            System.out.println("  " + Arrays.toString(b) + " " + s.calls);
        }
        show("read nothing", () -> { Scripted s = new Scripted(7); return s.read(new byte[5], 1, 0) + " " + s.calls; });
        show("read past the array", () -> new Scripted(7).read(new byte[5], 4, 3));
        show("read into null", () -> new Scripted(7).read(null, 0, 0));
        for (int[] c : new int[][] {{5, 5}, {5, 2, 3}, {5, 2, 0, 65, 2}, {5, 2, 0, -1}, {5, 6}, {5, -1}, {5, 0, -1},
                {0}, {-3}, {2, 0, -2, 0, -2}}) {
            Scripted s = new Scripted(Arrays.stream(c).skip(1).boxed().toArray());
            show("skipNBytes " + Arrays.toString(c), () -> { s.skipNBytes(c[0]); return "returned"; });
            System.out.println("  " + s.calls);
        }
        show("skipNBytes, skip throws", () -> { new Scripted(new IOException("skip")).skipNBytes(3); return "returned"; });
    }

    static class Closing extends Reader {
        int closes;
        Body onClose = () -> null;
        @Override public int read(char[] b, int o, int n) { b[o] = 'x'; return 1; }
        @Override public void close() throws IOException {
            System.out.print("{close " + ++closes + "} ");
            try {
                onClose.run();
            } catch (IOException | RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
        }
    }

    static void readers() {
        for (Throwable failure : new Throwable[] {new IOException("checked"), new IllegalStateException("unchecked")}) {
            Closing source = new Closing();
            BufferedReader r = new BufferedReader(source);
            source.onClose = () -> { throw failure; };
            show("close fails", () -> { r.close(); return "closed"; });
            show("  read", r::read);
            show("  ready", r::ready);
            show("  mark", () -> { r.mark(1); return "marked"; });
            show("  skip", () -> r.skip(0));
            show("  reset", () -> { r.reset(); return "reset"; });
            show("  close again", () -> { r.close(); return "closed"; });
        }
        Closing again = new Closing();
        BufferedReader outer = new BufferedReader(again);
        again.onClose = () -> { if (again.closes < 3) outer.close(); return null; };
        show("close from inside close", () -> { outer.close(); outer.close(); return again.closes; });
        Closing reading = new Closing();
        BufferedReader r2 = new BufferedReader(reading);
        reading.onClose = () -> { show("  read inside close", r2::read); return Thread.holdsLock(reading); };
        show("read inside close", () -> { r2.close(); return "closed"; });
    }

    static class Sink extends OutputStream {
        final StringBuilder calls = new StringBuilder();
        Object owner = this;
        IOException onFlush;
        RuntimeException onClose;
        @Override public void write(int b) { calls.append("write "); }
        @Override public void write(byte[] b, int o, int n) { calls.append("write[" + n + "] "); }
        @Override public void flush() throws IOException {
            calls.append("flush(lock " + Thread.holdsLock(owner) + ") ");
            if (onFlush != null) throw onFlush;
        }
        @Override public void close() { calls.append("close "); if (onClose != null) throw onClose; }
    }

    static class Loud extends PrintStream {
        Loud(OutputStream o) { super(o); }
        @Override protected void setError() { System.out.print("{setError} "); super.setError(); }
        @Override public void flush() { System.out.print("{flush} "); super.flush(); }
    }

    static void printers() {
        for (IOException failure : new IOException[] {null, new IOException("no"), new InterruptedIOException("no")}) {
            Sink s = new Sink();
            s.onFlush = failure;
            Loud p = new Loud(s);
            s.owner = p;
            show("flush", () -> { p.flush(); return s.calls + "error " + p.checkError() + " " + Thread.interrupted(); });
        }
        Sink s = new Sink();
        Loud p = new Loud(s);
        s.owner = p;
        p.close();
        show("closed, checkError", () -> p.checkError() + " " + s.calls);
        show("closed, flush", () -> { p.flush(); return p.checkError() + " " + s.calls; });
        Sink t = new Sink();
        PrintStream q = new PrintStream(t);
        q.close();
        show("closed, write", () -> { q.write(65); return q.checkError() + " " + t.calls; });
        show("closed, write bytes", () -> { PrintStream x = new PrintStream(new Sink()); x.close(); x.write(new byte[2], 0, 2); return x.checkError(); });
        show("closed, write null", () -> { q.write(null, 0, 1); return q.checkError(); });
        show("after an unchecked close", () -> {
            Sink u = new Sink();
            u.onClose = new IllegalStateException("no");
            PrintStream r = new PrintStream(u);
            u.owner = r;
            show("  close", () -> { r.close(); return "closed"; });
            r.write(65);
            r.write(new byte[2], 0, 2);
            r.flush();
            return u.calls + "error " + r.checkError();
        });
        for (String name : new String[] {"no-such", null, "UTF-8"}) {
            try {
                new PrintStream((OutputStream) null, false, name);
            } catch (NullPointerException e) {
                System.out.println("null stream, charset " + name + " -> " + e.getMessage());
            } catch (UnsupportedEncodingException e) {
                System.out.println("null stream, charset " + name + " -> " + e);
            }
        }
    }

    static void loggers() {
        class L implements System.Logger {
            boolean on;
            @Override public String getName() { return "n"; }
            @Override public boolean isLoggable(System.Logger.Level l) { System.out.print("{isLoggable " + l + "} "); return on; }
            @Override public void log(System.Logger.Level l, ResourceBundle b, String m, Throwable t) { System.out.print("{log " + l + " " + b + " " + m + " " + t + "} "); }
            @Override public void log(System.Logger.Level l, ResourceBundle b, String f, Object... p) { System.out.print("{log " + l + " " + b + " " + f + " " + Arrays.toString(p) + "} "); }
        }
        L l = new L();
        Supplier<String> text = () -> { System.out.print("{get} "); return "text"; };
        Supplier<String> none = null, givesNull = () -> null;
        Object told = new Object() { @Override public String toString() { System.out.print("{toString} "); return "object"; } };
        for (boolean on : new boolean[] {true, false}) {
            l.on = on;
            for (System.Logger.Level v : new System.Logger.Level[] {System.Logger.Level.INFO, null}) {
                String at = on + " " + v;
                show(at + " object", () -> { l.log(v, told); return "ok"; });
                show(at + " null object", () -> { l.log(v, (Object) null); return "ok"; });
                show(at + " supplier", () -> { l.log(v, text); return "ok"; });
                show(at + " null supplier", () -> { l.log(v, none); return "ok"; });
                show(at + " supplier of null", () -> { l.log(v, givesNull); return "ok"; });
                show(at + " supplier, throwable", () -> { l.log(v, text, new IOException("t")); return "ok"; });
                show(at + " null supplier, throwable", () -> { l.log(v, none, new IOException("t")); return "ok"; });
                show(at + " supplier, null throwable", () -> { l.log(v, text, (Throwable) null); return "ok"; });
            }
        }
    }

    static class Told extends Handler {
        @Override public synchronized Level getLevel() { System.out.print("{getLevel} "); return super.getLevel(); }
        @Override public Filter getFilter() { System.out.print("{getFilter} "); return r -> { System.out.print("{filter} "); return false; }; }
        @Override public void publish(LogRecord r) {}
        @Override public void flush() {}
        @Override public void close() {}
    }

    static void handlers() {
        Told h = new Told();
        show("isLoggable null", () -> h.isLoggable(null));
        show("isLoggable with a filter of the getter", () -> h.isLoggable(new LogRecord(Level.INFO, "m")));
        h.setLevel(Level.WARNING);
        show("isLoggable below the level", () -> h.isLoggable(new LogRecord(Level.INFO, "m")));
        Level[] levels = {Level.ALL, new Value("LIKE_ALL", Integer.MIN_VALUE), Level.INFO, Level.SEVERE,
                new Value("NEAR_OFF", Integer.MAX_VALUE - 1), new Value("LIKE_OFF", Integer.MAX_VALUE), Level.OFF};
        for (Level of : levels) {
            h.setLevel(of);
            for (Level on : levels) {
                LogRecord record = new LogRecord(on, "m") {
                    @Override public Level getLevel() { System.out.print("{record.getLevel} "); return super.getLevel(); }
                };
                show("handler " + of.getName() + ", record " + on.getName(), () -> h.isLoggable(record));
            }
        }
        Handler plain = new Handler() {
            @Override public void publish(LogRecord r) {}
            @Override public void flush() {}
            @Override public void close() {}
        };
        show("no filter", () -> plain.isLoggable(new LogRecord(Level.INFO, "m")));
        plain.setFilter(r -> true);
        show("accepting filter", () -> plain.isLoggable(new LogRecord(Level.INFO, "m")));
        plain.setFilter(r -> { throw new IllegalStateException("filter"); });
        show("throwing filter", () -> plain.isLoggable(new LogRecord(Level.INFO, "m")));
    }

    static final class Value extends Level {
        Value(String name, int value) { super(name, value); }
    }

    static String escaped(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) out.append(c < ' ' || c > '~' ? "<" + Integer.toHexString(c) + ">" : String.valueOf(c));
        return out.toString();
    }

    static void spellings() {
        String[][] cases = {{"//"}, {"//a"}, {"///a"}, {"a//b///c"}, {"a///"}, {".", ".."}, {"a\\b"}, {"", "", "//x//", "", "y//"},
                {"\0"}, {"a\0//b", "c/"}, {"a//", "", "b\0/"}, {"a//\0//"}, {"a\ud800b"}, {"a//\udc00/"}, {"a/", "/\udc00/"},
                {"\0\ud800"}, {"\ud800\0"}, {"a//\ud800", "\0"}, {"\ud83d\ude00/"}, {"\u00e9//"},
                {"/", "", "//"}, {"", "/a//"}, {"//", "a"}, {"\ud800", "\udc00"}, {"", "//\0"}, {"/", "\0", ""}};
        for (String[] c : cases) {
            String name = escaped(String.join("|", c));
            try {
                Path p = Path.of(c[0], Arrays.copyOfRange(c, 1, c.length));
                System.out.println("path " + name + " -> [" + escaped(p.toString()) + "] " + p.getNameCount() + " " + p.isAbsolute());
            } catch (InvalidPathException e) {
                System.out.println("path " + name + " -> [" + escaped(e.getInput()) + "] " + e.getIndex() + " " + e.getReason());
            }
        }
        show("NUL and null element", () -> Path.of("\0", (String) null));
        show("empty, name, null element", () -> Path.of("", "a", null));
        show("null first", () -> Path.of(null, "a"));
    }

    static String names(Thread.Builder b, int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) out.append('[').append(b.unstarted(() -> {}).getName()).append(']');
        return out.toString();
    }

    static void threads() {
        show("counter at the top", () -> names(Thread.ofPlatform().name("p", Long.MAX_VALUE), 4));
        show("plain then prefix", () -> names(Thread.ofPlatform().name("a").name("p", 7), 2));
        show("prefix then plain", () -> names(Thread.ofVirtual().name("p", 7).name("a"), 2));
        show("no name", () -> names(Thread.ofVirtual(), 2));
        show("null name", () -> Thread.ofPlatform().name(null));
        show("null prefix, negative start", () -> Thread.ofPlatform().name(null, -1));
        show("negative start", () -> Thread.ofPlatform().name("x", -1));
        show("null task", () -> {
            Thread.Builder b = Thread.ofPlatform().name("p", 1);
            show("  unstarted", () -> b.unstarted(null));
            return names(b, 1);
        });
    }

    static void paths() throws IOException {
        for (String[] a : new String[][] {{""}, {"", ""}, {"", "a"}, {"a", ""}, {"a", "", "b"}, {"/", "a"}, {"/", "/"},
                {"a/", "/b/"}, {"", "", "/x"}, {"a", "b", "c"}, {"a\0"}, {"a//", "b\0/"}}) {
            show("Path.of " + Arrays.toString(a).replace('\0', '0'), () -> {
                Path p = Path.of(a[0], Arrays.copyOfRange(a, 1, a.length));
                return "[" + p + "] " + p.getNameCount();
            });
        }
        show("Path.of null", () -> Path.of(null, new String[0]));
        show("Path.of null array", () -> Path.of("a", (String[]) null));
        show("Path.of null element", () -> Path.of("a", "b", null));
        show("Path.of empty and null element", () -> Path.of("", (String) null));
        Path folder = Files.createTempDirectory("flagged");
        Files.createDirectory(folder.resolve("x"));
        try (DirectoryStream<Path> d = Files.newDirectoryStream(folder)) {
            @SuppressWarnings("unchecked")
            SecureDirectoryStream<Path> s = (SecureDirectoryStream<Path>) d;
            Path x = Path.of("x");
            show("no options", () -> { s.newDirectoryStream(x).close(); return "opened"; });
            show("NOFOLLOW twice", () -> { s.newDirectoryStream(x, LinkOption.NOFOLLOW_LINKS, LinkOption.NOFOLLOW_LINKS).close(); return "opened"; });
            show("null array", () -> s.newDirectoryStream(x, (LinkOption[]) null));
            show("null element", () -> s.newDirectoryStream(x, (LinkOption) null));
            show("NOFOLLOW, null", () -> s.newDirectoryStream(x, LinkOption.NOFOLLOW_LINKS, null));
            show("view, NOFOLLOW, null", () -> s.getFileAttributeView(x, java.nio.file.attribute.BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS, null));
        }
        Files.delete(folder.resolve("x"));
        Files.delete(folder);
    }

    static class Dated implements Temporal {
        LocalDate date = LocalDate.of(2000, 1, 2);
        @Override public boolean isSupported(TemporalUnit u) { return false; }
        @Override public boolean isSupported(TemporalField f) { System.out.print("{isSupported " + f + "} "); return date.isSupported(f); }
        @Override public long getLong(TemporalField f) { System.out.print("{getLong " + f + "} "); return date.getLong(f); }
        @Override public <R> R query(TemporalQuery<R> q) { System.out.print("{query} "); return Temporal.super.query(q); }
        @Override public Temporal with(TemporalAdjuster a) { System.out.print("{with " + a + "} "); return this; }
        @Override public Temporal with(TemporalField f, long v) { return this; }
        @Override public Temporal plus(long v, TemporalUnit u) { return this; }
        @Override public long until(Temporal t, TemporalUnit u) { return 0; }
        @Override public String toString() { return "dated"; }
    }

    static void dates() {
        try {
            TemporalAdjusters.ofDateAdjuster(null);
        } catch (NullPointerException e) {
            System.out.println("null adjuster -> " + e.getMessage());
        }
        show("steps", () -> TemporalAdjusters.ofDateAdjuster(d -> { System.out.print("{apply " + d + "} "); return d.plusDays(1); }).adjustInto(new Dated()));
        show("operator gives null", () -> TemporalAdjusters.ofDateAdjuster(d -> null).adjustInto(new Dated()));
        show("nothing to adjust", () -> TemporalAdjusters.ofDateAdjuster(d -> d).adjustInto(null));
        show("no date in it", () -> TemporalAdjusters.ofDateAdjuster(d -> d).adjustInto(LocalTime.NOON));
    }

    static void iterators() {
        for (int[] range : new int[][] {{1, 3, 1}, {0, 0, 0}, {2, 2, 2}, {0, 4, 4}}) {
            StringCharacterIterator i = new StringCharacterIterator("abcd", range[0], range[1], range[2]);
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < 4; k++) b.append((int) i.next()).append('@').append(i.getIndex()).append(' ');
            System.out.println("next " + Arrays.toString(range) + " " + b);
        }
        for (int[] range : new int[][] {{1, 3, 3}, {0, 0, 0}, {2, 2, 2}, {0, 4, 4}, {1, 4, 2}}) {
            StringCharacterIterator i = new StringCharacterIterator("abcd", range[0], range[1], range[2]);
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < 4; k++) b.append((int) i.previous()).append('@').append(i.getIndex()).append(' ');
            System.out.println("previous " + Arrays.toString(range) + " " + b);
        }
    }

    static void sets() {
        Random random = new Random(5);
        int[] sizes = {0, 1, 63, 64, 65, 200, 700};
        for (int round = 0; round < 200; round++) {
            BitSet a = new BitSet(), b = new BitSet();
            for (BitSet set : new BitSet[] {a, b}) {
                int size = sizes[random.nextInt(sizes.length)];
                for (int k = random.nextInt(4); k > 0 && size > 0; k--) set.set(random.nextInt(size));
            }
            BitSet difference = (BitSet) a.clone();
            difference.andNot(b);
            System.out.println(a + " " + b + " " + difference + " " + difference.length() + " " + difference.hashCode()
                    + " " + a.intersects(b) + " " + a.equals(b) + " " + a.equals(difference) + " " + a.length());
        }
        show("andNot itself", () -> { BitSet z = new BitSet(); z.set(200); z.andNot(z); return z + " " + z.length() + " " + z.size(); });
        show("andNot null", () -> { BitSet z = new BitSet(); z.set(1); z.andNot(null); return "ok"; });
        show("intersects null", () -> { BitSet z = new BitSet(); z.set(1); return z.intersects(null); });
        show("empty andNot null", () -> { new BitSet().andNot(null); return "ok"; });
        show("empty intersects null", () -> new BitSet().intersects(null));
        show("equals others", () -> { BitSet a = new BitSet() {}; a.set(5); BitSet b = new BitSet(900); b.set(5);
            return a.equals(b) + " " + b.equals(a) + " " + b.equals("x") + " " + b.equals(null); });
        show("length at the top", () -> { BitSet a = new BitSet(); a.set(Integer.MAX_VALUE); return a.length() + " " + a.intersects(a); });
    }

    static void ranges() {
        Random random = new Random(1);
        java.util.random.RandomGenerator own = () -> 0x4000000000000000L;
        for (double[] b : new double[][] {{0, 0}, {1, 0}, {Double.NaN, 1}, {0, Double.NaN}, {0, Double.POSITIVE_INFINITY},
                {Double.NEGATIVE_INFINITY, 0}, {-Double.MAX_VALUE, Double.MAX_VALUE}, {-0.0, 0.0}, {1, 2}}) {
            for (java.util.random.RandomGenerator g : new java.util.random.RandomGenerator[] {random, own}) {
                show("range " + Arrays.toString(b), () -> {
                    String stream;
                    try { g.doubles(b[0], b[1]); stream = "ok"; } catch (IllegalArgumentException e) { stream = e.getMessage(); }
                    String one;
                    try { g.nextDouble(b[0], b[1]); one = "ok"; } catch (IllegalArgumentException e) { one = e.getMessage(); }
                    return stream + " / " + one;
                });
            }
        }
    }

    static void views() {
        ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>(Map.of("a", "b"));
        System.out.println("same views " + (map.keySet() == map.keySet()) + (map.values() == map.values())
                + (map.entrySet() == map.entrySet()) + " " + map.keySet() + map.values() + map.entrySet());
        map.put("c", "d");
        System.out.println("views follow " + map.keySet().size() + map.values().size() + map.entrySet().size());
    }

    static void functions() {
        Function<String, String> a = s -> { System.out.print("{a " + s + "} "); return s + "a"; };
        Function<String, String> b = s -> { System.out.print("{b " + s + "} "); return s + "b"; };
        show("andThen", () -> a.andThen(b).apply("x"));
        show("compose", () -> a.compose(b).apply("x"));
        show("andThen null", () -> a.andThen(null));
        show("compose null", () -> a.compose(null));
        Function<String, String> own = new Function<>() {
            @Override public String apply(String s) { return s + "o"; }
            @Override public <V> Function<String, V> andThen(Function<? super String, ? extends V> after) { throw new AssertionError(); }
            @Override public <V> Function<V, String> compose(Function<? super V, ? extends String> before) { throw new AssertionError(); }
        };
        show("compose own", () -> a.compose(own).apply("x"));
        show("andThen own", () -> a.andThen(own).apply("x"));
    }

    public static void main(String[] args) throws IOException {
        streams(); readers(); printers(); loggers(); handlers(); threads(); paths(); spellings(); dates(); iterators();
        sets(); ranges(); views(); functions();
    }
}
