import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.text.MessageFormat;
import java.time.*;
import java.time.chrono.*;
import java.time.temporal.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * How many frames of a public method's name a trace has, for each method of the library that
 * reaches a helper which could share that name, as the JVM's traces have.
 */
public class HelperFrames {
    interface Call {
        void run() throws Throwable;
    }

    static void report(String label, String type, String method, Call call) {
        try {
            call.run();
            System.out.println(label + " returned");
        } catch (Throwable e) {
            int n = 0;
            for (StackTraceElement f : e.getStackTrace()) {
                if (f.getClassName().startsWith(type) && f.getMethodName().equals(method)) {
                    n++;
                }
            }
            System.out.println(label + " " + e.getClass().getSimpleName() + " " + n);
        }
    }

    static class Bad {
        public boolean equals(Object o) { throw new IllegalStateException(); }
        public int hashCode() { throw new IllegalStateException(); }
        public String toString() { throw new IllegalStateException(); }
    }

    public static void main(String[] args) throws IOException {
        String bad = args.length > 0 ? args[0] : "{";
        report("applyPattern", "java.text.MessageFormat", "applyPattern",
                () -> new MessageFormat("{0}").applyPattern(bad));
        report("delete", "java.nio.file.Files", "delete", () -> Files.delete(Path.of("/no/such")));
        Duration max = Duration.ofSeconds(Long.MAX_VALUE);
        report("duration plus", "java.time.Duration", "plus", () -> max.plus(max));
        report("duration plus unit", "java.time.Duration", "plus",
                () -> max.plus(1, ChronoUnit.SECONDS));
        report("instant plus", "java.time.Instant", "plus",
                () -> Instant.MAX.plus(Long.MAX_VALUE, ChronoUnit.SECONDS));
        report("duration parse", "java.time.Duration", "parse", () -> Duration.parse("x"));
        report("japanese with", "java.time.chrono.JapaneseDate", "with",
                () -> JapaneseDate.of(2000, 1, 1).with(ChronoField.YEAR, 1800));
        report("local chrono with", "java.time.chrono.ChronoLocalDateTimeImpl", "with",
                () -> JapaneseDate.of(2000, 1, 1).atTime(LocalTime.NOON)
                        .with(ChronoField.YEAR, 1800));
        report("deepToString", "java.util.Arrays", "deepToString",
                () -> Arrays.deepToString(new Object[] {new Bad()}));
        byte[] junk = "!!!!".getBytes();
        report("decode", "java.util.Base64$Decoder", "decode", () -> Base64.getDecoder().decode(junk));
        report("decode into", "java.util.Base64$Decoder", "decode",
                () -> Base64.getDecoder().decode(junk, new byte[8]));
        report("decode buffer", "java.util.Base64$Decoder", "decode",
                () -> Base64.getDecoder().decode(ByteBuffer.wrap(junk)));
        report("chm put", "java.util.concurrent.ConcurrentHashMap", "put",
                () -> new ConcurrentHashMap<String, String>().put(null, "a"));
        CopyOnWriteArrayList<Object> list = new CopyOnWriteArrayList<>(List.of("a", "b"));
        CopyOnWriteArrayList<Object> throwing = new CopyOnWriteArrayList<>();
        throwing.add(new Bad());
        for (int view = 0; view < 2; view++) {
            List<Object> l = view == 0 ? list : list.subList(0, 2);
            List<Object> t = view == 0 ? throwing : throwing.subList(0, 1);
            String at = view == 0 ? "cow " : "view ";
            String type = "java.util.concurrent.CopyOnWriteArrayList";
            report(at + "containsAll", type, "containsAll", () -> l.containsAll(List.of(new Bad())));
            report(at + "equals", type, "equals", () -> t.equals(List.of("a")));
            report(at + "forEach", type, "forEach", () -> l.forEach(x -> { throw new IllegalStateException(); }));
            report(at + "hashCode", type, "hashCode", () -> t.hashCode());
            report(at + "indexOf", type, "indexOf", () -> l.indexOf(new Bad()));
            report(at + "lastIndexOf", type, "lastIndexOf", () -> l.lastIndexOf(new Bad()));
            report(at + "toArray", type, "toArray", () -> l.toArray(new Integer[0]));
            report(at + "toString", type, "toString", () -> t.toString());
        }
        report("cow indexOf from", "java.util.concurrent.CopyOnWriteArrayList", "indexOf",
                () -> list.indexOf("a", -1));
        report("cow lastIndexOf from", "java.util.concurrent.CopyOnWriteArrayList", "lastIndexOf",
                () -> list.lastIndexOf("a", 9));
        report("cow size", "java.util.concurrent.CopyOnWriteArrayList", "size", () -> {
            List<Object> sub = list.subList(0, 2);
            list.add("c");
            sub.size();
        });
        InputStream in = new InputStream() {
            public int read() throws IOException { throw new IOException(); }
        };
        Reader reader = new Reader() {
            public int read(char[] c, int o, int n) throws IOException { throw new IOException(); }
            public void close() {}
        };
        OutputStream out = new OutputStream() {
            public void write(int b) throws IOException { throw new IOException(); }
        };
        Writer writer = new Writer() {
            public void write(char[] c, int o, int n) throws IOException { throw new IOException(); }
            public void flush() throws IOException { throw new IOException(); }
            public void close() {}
        };
        Properties p = new Properties();
        p.setProperty("a", "b");
        report("load stream", "java.util.Properties", "load", () -> p.load(in));
        report("load reader", "java.util.Properties", "load", () -> p.load(reader));
        report("store stream", "java.util.Properties", "store", () -> p.store(out, "c"));
        report("store writer", "java.util.Properties", "store", () -> p.store(writer, "c"));

        String mf = "java.text.MessageFormat";
        report("ctor", mf, "applyPattern", () -> new MessageFormat(bad));
        report("ctor locale", mf, "applyPattern", () -> new MessageFormat(bad, Locale.ROOT));
        report("ctor const", mf, "applyPattern", () -> new MessageFormat("{"));
        report("static format", mf, "applyPattern", () -> MessageFormat.format(bad, 1));
        report("static format const", mf, "applyPattern", () -> MessageFormat.format("{", 1));
        report("apply const", mf, "applyPattern", () -> new MessageFormat("{0}").applyPattern("{"));
        report("apply date", mf, "applyPattern",
                () -> new MessageFormat("{0}").applyPattern("{0,date,'{'}{"));
        report("apply null", mf, "applyPattern", () -> new MessageFormat("{0}").applyPattern(null));
        Instant top = Instant.MAX;
        String in2 = "java.time.Instant";
        report("plusSeconds", in2, "plus", () -> top.plusSeconds(Long.MAX_VALUE));
        report("plusMillis", in2, "plus", () -> top.plusMillis(Long.MAX_VALUE));
        report("plusNanos", in2, "plus", () -> top.plusNanos(Long.MAX_VALUE));
        report("minusSeconds", in2, "plus", () -> Instant.MIN.minusSeconds(Long.MAX_VALUE));
        report("minus unit", in2, "plus", () -> Instant.MIN.minus(Long.MAX_VALUE, ChronoUnit.SECONDS));
        report("plus duration", in2, "plus", () -> top.plus(Duration.ofSeconds(5)));
        report("plus micros", in2, "plus", () -> top.plus(5_000_000, ChronoUnit.MICROS));
        String jd = "java.time.chrono.JapaneseDate";
        JapaneseDate day = JapaneseDate.of(2000, 1, 1);
        report("japanese plusYears", jd, "with", () -> day.plus(-200, ChronoUnit.YEARS));
        report("japanese plusMonths", jd, "with", () -> day.plus(-2400, ChronoUnit.MONTHS));
        report("japanese plusDays", jd, "with", () -> day.plus(-73000, ChronoUnit.DAYS));
        report("japanese year of era", jd, "with", () -> day.with(ChronoField.ERA, -1));
        report("japanese adjust", jd, "with", () -> day.with(LocalDate.of(1800, 1, 1)));
        report("putIfAbsent", "java.util.concurrent.ConcurrentHashMap", "put",
                () -> new ConcurrentHashMap<String, String>().putIfAbsent(null, "a"));
        report("chm putAll", "java.util.concurrent.ConcurrentHashMap", "put", () -> {
            Map<String, String> source = new HashMap<>();
            source.put("a", null);
            new ConcurrentHashMap<String, String>().putAll(source);
        });
        report("chm copy", "java.util.concurrent.ConcurrentHashMap", "put", () -> {
            Map<String, String> source = new HashMap<>();
            source.put("a", null);
            new ConcurrentHashMap<>(source);
        });
        Path full = Files.createTempDirectory("frames");
        Path child = Files.createFile(full.resolve("child"));
        report("deleteIfExists", "java.nio.file.Files", "delete", () -> Files.deleteIfExists(full));
        Files.delete(child);
        Files.delete(full);
        report("decode string", "java.util.Base64$Decoder", "decode",
                () -> Base64.getDecoder().decode("!!!!"));
        report("deep nested", "java.util.Arrays", "deepToString",
                () -> Arrays.deepToString(new Object[] {new Object[] {new Object[] {new Bad()}}}));
        CopyOnWriteArrayList<Object> gone = new CopyOnWriteArrayList<>(List.of("a", "b"));
        List<Object> sub = gone.subList(0, 2);
        gone.clear();
        for (String m : new String[] {"size", "isEmpty"}) {
            report("view gone " + m, "java.util.concurrent.CopyOnWriteArrayList", "size", () -> {
                if (m.equals("size")) sub.size(); else sub.isEmpty();
            });
        }

        String cw = "java.util.concurrent.CopyOnWriteArrayList";
        report("indexOf from throwing", cw, "indexOf", () -> list.indexOf(new Bad(), 0));
        report("lastIndexOf from throwing", cw, "lastIndexOf", () -> list.lastIndexOf(new Bad(), 1));
        report("contains", cw, "indexOf", () -> list.contains(new Bad()));
        report("view contains", cw, "indexOf", () -> list.subList(0, 2).contains(new Bad()));
        report("addIfAbsent", cw, "indexOf", () -> list.addIfAbsent(new Bad()));
        report("remove", cw, "indexOf", () -> list.remove(new Bad()));
        report("view remove", cw, "indexOf", () -> list.subList(0, 2).remove(new Bad()));
        report("japanese era", "java.time.chrono.JapaneseDate", "with",
                () -> JapaneseDate.of(1989, 2, 1).with(ChronoField.ERA, -1));
        report("japanese era year", "java.time.chrono.JapaneseDate", "with",
                () -> JapaneseDate.of(2019, 2, 1).with(ChronoField.YEAR_OF_ERA, 1));
        report("instant minutes", "java.time.Instant", "plus",
                () -> Instant.MAX.plus(1, ChronoUnit.DAYS));
        report("instant nanos unit", "java.time.Instant", "plus",
                () -> Instant.MAX.plus(1_000_000_000L, ChronoUnit.NANOS));
        report("instant millis unit", "java.time.Instant", "plus",
                () -> Instant.MAX.plus(1_000, ChronoUnit.MILLIS));
    }
}
