import java.io.*;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.text.StringCharacterIterator;
import java.time.*;
import java.time.chrono.*;
import java.time.temporal.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Questions that FlaggedFacts leaves open about some small library methods. */
public class FlaggedRewrite {
    interface Body { Object run() throws Throwable; }

    static void show(String name, Body body) {
        String text;
        try {
            text = String.valueOf(body.run());
        } catch (Throwable t) {
            text = t.getClass().getName() + ": " + t.getMessage()
                    + (t.getSuppressed().length > 0 ? " suppressed " + Arrays.toString(t.getSuppressed()) : "");
        }
        System.out.println(name + " -> " + text);
    }

    static InputStream answering(int... answers) {
        int[] at = new int[1];
        return new InputStream() {
            @Override public int read() { System.out.print("{read} "); return at[0] < answers.length ? answers[at[0]++] : -1; }
            @Override public long skip(long n) { System.out.print("{skip " + n + "} "); return 0; }
        };
    }

    static void streams() {
        show("read answers -2 first", () -> { byte[] b = new byte[3]; return answering(-2, 5).read(b, 0, 3) + " " + Arrays.toString(b); });
        show("read answers -2 later", () -> { byte[] b = new byte[3]; return answering(5, -2, 6).read(b, 0, 3) + " " + Arrays.toString(b); });
        show("read answers 300", () -> { byte[] b = new byte[2]; return answering(300, 511).read(b, 0, 2) + " " + Arrays.toString(b); });
        show("read(b,0,0) at end", () -> answering().read(new byte[0], 0, 0));
        show("skipNBytes read answers -2", () -> { answering(-2, -2).skipNBytes(2); return "returned"; });
    }

    /** A reader whose close does what it is told. */
    static class Closing extends Reader {
        int closes;
        Body onClose = () -> null;
        @Override public int read(char[] b, int o, int n) { b[o] = 'x'; return 1; }
        @Override public void close() throws IOException {
            System.out.print("{close " + ++closes + "} ");
            try { onClose.run(); } catch (IOException | RuntimeException | Error e) { throw e; } catch (Throwable e) { throw new AssertionError(e); }
        }
    }

    static void readers() {
        Closing again = new Closing();
        BufferedReader r = new BufferedReader(again);
        again.onClose = () -> { if (again.closes < 3) r.close(); return null; };
        show("close from inside close", () -> { r.close(); r.close(); return again.closes; });
        Closing reading = new Closing();
        BufferedReader r2 = new BufferedReader(reading);
        reading.onClose = () -> { show("  read inside close", r2::read); show("  ready inside close", r2::ready); System.out.println("  holds lock " + Thread.holdsLock(reading)); return null; };
        show("read inside close", () -> { r2.close(); return "closed"; });
        Closing unchecked = new Closing();
        BufferedReader r3 = new BufferedReader(unchecked);
        unchecked.onClose = () -> { throw new IllegalStateException("unchecked " + unchecked.closes); };
        show("unchecked close", () -> { r3.close(); return "closed"; });
        show("  then read", r3::read);
        show("  then close", () -> { r3.close(); return "closed"; });
    }

    static class Sink extends OutputStream {
        final StringBuilder calls = new StringBuilder();
        RuntimeException onClose;
        @Override public void write(int b) { calls.append("write "); }
        @Override public void write(byte[] b, int o, int n) { calls.append("write[" + n + "] "); }
        @Override public void flush() { calls.append("flush(lock " + Thread.holdsLock(owner) + ") "); }
        @Override public void close() { calls.append("close "); if (onClose != null) throw onClose; }
        Object owner = this;
    }

    static void printers() {
        show("flush holds the stream", () -> { Sink s = new Sink(); PrintStream p = new PrintStream(s); s.owner = p; p.flush(); return s.calls; });
        show("after an unchecked close", () -> {
            Sink s = new Sink();
            s.onClose = new IllegalStateException("no");
            PrintStream p = new PrintStream(s);
            s.owner = p;
            show("  close", () -> { p.close(); return "closed"; });
            s.calls.append("| ");
            p.write(65);
            p.write(new byte[2], 0, 2);
            p.flush();
            return s.calls + "error " + p.checkError();
        });
        show("write(null) after close", () -> { PrintStream p = new PrintStream(new Sink()); p.close(); p.write(null, 0, 1); return p.checkError(); });
        show("write bad range after close", () -> { PrintStream p = new PrintStream(new Sink()); p.close(); p.write(new byte[1], 3, 4); return p.checkError(); });
        show("null out, null charset name", () -> new PrintStream((OutputStream) null, false, (String) null));
        show("null out, known charset name", () -> new PrintStream((OutputStream) null, true, "UTF-8"));
    }

    static void threads() {
        show("counter at the top", () -> { Thread.Builder b = Thread.ofPlatform().name("p", Long.MAX_VALUE); return b.unstarted(() -> {}).getName() + " " + b.unstarted(() -> {}).getName() + " " + b.unstarted(() -> {}).getName() + " " + b.unstarted(() -> {}).getName(); });
        show("virtual counter at the top", () -> { ThreadFactory f = Thread.ofVirtual().name("v", Long.MAX_VALUE).factory(); return f.newThread(() -> {}).getName() + " " + f.newThread(() -> {}).getName() + " " + f.newThread(() -> {}).getName(); });
        show("name(null)", () -> Thread.ofPlatform().name(null));
        show("name(null, 1)", () -> Thread.ofPlatform().name(null, 1));
        show("name(null, -1)", () -> Thread.ofPlatform().name(null, -1));
        show("name(x, -1)", () -> Thread.ofPlatform().name("x", -1));
        show("plain then prefix", () -> { Thread.Builder b = Thread.ofPlatform().name("a").name("p", 7); return b.unstarted(() -> {}).getName() + " " + b.unstarted(() -> {}).getName(); });
        show("prefix then plain", () -> { Thread.Builder b = Thread.ofPlatform().name("p", 7).name("a"); return b.unstarted(() -> {}).getName() + " " + b.unstarted(() -> {}).getName(); });
        show("null task", () -> { Thread.Builder b = Thread.ofPlatform().name("p", 1); try { b.unstarted(null); } catch (NullPointerException e) { System.out.print("NPE "); } return b.unstarted(() -> {}).getName(); });
        show("factory copy", () -> { Thread.Builder b = Thread.ofPlatform().name("p", 1); ThreadFactory f = b.factory(); return f.newThread(() -> {}).getName() + " " + f.newThread(() -> {}).getName() + " " + b.unstarted(() -> {}).getName(); });
        show("no name", () -> "[" + Thread.ofVirtual().unstarted(() -> {}).getName() + "] " + Thread.ofPlatform().unstarted(() -> {}).getName().startsWith("Thread-"));
    }

    static void paths() {
        show("nul after slashes", () -> Path.of("a//", "b\0/"));
        show("empties only", () -> "[" + Path.of("", "", "") + "]");
        show("trailing empty", () -> Path.of("a/", ""));
    }

    static class Dated implements Temporal {
        LocalDate date = LocalDate.of(2000, 1, 2);
        @Override public boolean isSupported(TemporalUnit u) { return false; }
        @Override public boolean isSupported(TemporalField f) { System.out.print("{isSupported " + f + "} "); return date.isSupported(f); }
        @Override public long getLong(TemporalField f) { System.out.print("{getLong " + f + "} "); return date.getLong(f); }
        @SuppressWarnings("unchecked")
        @Override public <R> R query(TemporalQuery<R> q) { System.out.print("{query} "); return Temporal.super.query(q); }
        @Override public Temporal with(TemporalAdjuster a) { System.out.print("{with adjuster " + a + "} "); return this; }
        @Override public Temporal with(TemporalField f, long v) { System.out.print("{with " + f + " " + v + "} "); return this; }
        @Override public Temporal plus(long v, TemporalUnit u) { return this; }
        @Override public long until(Temporal t, TemporalUnit u) { return 0; }
        @Override public String toString() { return "dated"; }
    }

    static void dates() {
        show("ofDateAdjuster(null)", () -> TemporalAdjusters.ofDateAdjuster(null));
        show("steps", () -> TemporalAdjusters.ofDateAdjuster(d -> { System.out.print("{apply " + d + "} "); return d.plusDays(1); }).adjustInto(new Dated()));
        show("operator gives null", () -> TemporalAdjusters.ofDateAdjuster(d -> null).adjustInto(new Dated()));
        show("operator gives null, date", () -> TemporalAdjusters.ofDateAdjuster(d -> null).adjustInto(LocalDate.of(2000, 1, 1)));
        show("adjustInto(null)", () -> TemporalAdjusters.ofDateAdjuster(d -> d).adjustInto(null));
        show("no date in it", () -> TemporalAdjusters.ofDateAdjuster(d -> d).adjustInto(LocalTime.NOON));
        show("thai date", () -> TemporalAdjusters.ofDateAdjuster(d -> d.plusDays(1)).adjustInto(ThaiBuddhistDate.of(2543, 1, 1)));
    }

    static void sets() {
        show("subclass equals", () -> { BitSet a = new BitSet() {}; a.set(5); BitSet b = new BitSet(900); b.set(5); return a.equals(b) + " " + b.equals(a) + " " + b.equals("x"); });
        show("length at the top", () -> { BitSet a = new BitSet(); a.set(Integer.MAX_VALUE); return a.length() + " " + a.intersects(a); });
        show("text iterator empty", () -> { StringCharacterIterator i = new StringCharacterIterator(""); return (int) i.next() + "@" + i.getIndex(); });
        show("random generator ranges", () -> {
            java.util.random.RandomGenerator g = () -> 0L;
            StringBuilder out = new StringBuilder();
            for (double[] b : new double[][] {{0, Double.POSITIVE_INFINITY}, {Double.NEGATIVE_INFINITY, 0}, {Double.NaN, 1}, {1, 1}, {-Double.MAX_VALUE, Double.MAX_VALUE}}) {
                try { g.doubles(b[0], b[1]); out.append("ok; "); } catch (IllegalArgumentException e) { out.append(e.getMessage()).append("; "); }
            }
            return out;
        });
    }

    static String name(Object o, List<Object> known) {
        if (o == null || o instanceof String) return String.valueOf(o);
        for (int i = 0; i < known.size(); i += 2) if (known.get(i) == o) return (String) known.get(i + 1);
        if (o instanceof Throwable t) return t.getClass().getSimpleName() + "(" + t.getMessage() + ")";
        if (o instanceof BiFunction) return "bifunction";
        if (o instanceof Function) return "function";
        return o.getClass().getSimpleName();
    }

    /** A stage that writes down each call. handle and handleAsync report different failures. */
    @SuppressWarnings("unchecked")
    static CompletionStage<String> logged(String label, boolean failed, boolean runs, List<Object> known) {
        Object[] self = new Object[1];
        InvocationHandler h = (proxy, method, args) -> {
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            if (method.getDeclaringClass() == Object.class) return method.getName().equals("hashCode") ? 1 : method.getName().equals("equals") ? proxy == args[0] : label;
            StringBuilder line = new StringBuilder("{" + label + "." + method.getName() + "(");
            for (int i = 0; args != null && i < args.length; i++) line.append(i > 0 ? ", " : "").append(name(args[i], known));
            System.out.print(line + ")} ");
            CompletionStage<String> next = logged(label + "'", failed, runs, known);
            if (!runs) return next;
            if (method.getName().startsWith("handle")) {
                Throwable t = failed ? new IllegalStateException("from " + method.getName()) : null;
                Object result = ((BiFunction<String, Throwable, Object>) args[0]).apply(failed ? null : "value", t);
                System.out.print("=" + name(result, known) + " ");
                known.add(result);
                known.add("handled");
            } else if (method.getName().equals("thenCompose")) {
                Object input = known.size() > 0 && known.contains("handled") ? known.get(known.indexOf("handled") - 1) : null;
                Object result = ((Function<Object, Object>) args[0]).apply(input);
                System.out.print("=" + (result == input ? "its input" : name(result, known)) + " ");
            }
            return next;
        };
        CompletionStage<String> stage = (CompletionStage<String>) Proxy.newProxyInstance(FlaggedRewrite.class.getClassLoader(), new Class<?>[] {CompletionStage.class}, h);
        known.add(stage);
        known.add(label);
        return stage;
    }

    static void stages() {
        Executor executor = Runnable::run;
        Function<Throwable, String> fn = t -> { System.out.print("{fn " + t.getMessage() + "} "); return "recovered"; };
        for (boolean runs : new boolean[] {true, false}) for (boolean failed : new boolean[] {false, true}) for (int form = 0; form < 4; form++) {
            List<Object> known = new ArrayList<>(List.of(executor, "executor", fn, "fn"));
            CompletionStage<String> s = logged("s", failed, runs, known);
            int f = form;
            show("\nrecover runs " + runs + " failed " + failed + " form " + f, () -> {
                Object out = switch (f) {
                    case 0 -> s.exceptionallyAsync(fn);
                    case 1 -> s.exceptionallyAsync(fn, executor);
                    case 2 -> s.exceptionallyAsync(null);
                    default -> s.exceptionallyAsync(fn, null);
                };
                return "gives " + name(out, known);
            });
        }
    }

    static void functions() {
        Function<String, String> a = s -> { System.out.print("{a " + s + "} "); return s + "a"; };
        Function<String, String> b = s -> { System.out.print("{b " + s + "} "); return s + "b"; };
        show("andThen", () -> a.andThen(b).apply("x"));
        show("compose", () -> a.compose(b).apply("x"));
        show("andThen(null)", () -> a.andThen(null));
        show("compose(null)", () -> a.compose(null));
        Function<String, String> own = new Function<>() {
            @Override public String apply(String s) { return s + "o"; }
            @Override public <V> Function<String, V> andThen(Function<? super String, ? extends V> after) { System.out.print("{own andThen} "); return null; }
            @Override public <V> Function<V, String> compose(Function<? super V, ? extends String> before) { System.out.print("{own compose} "); return null; }
        };
        show("compose(own)", () -> a.compose(own).apply("x"));
        show("andThen(own)", () -> a.andThen(own).apply("x"));
    }

    public static void main(String[] args) {
        streams(); readers(); printers(); threads(); paths(); dates(); sets(); stages(); functions();
    }
}
