import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The line, consumer, publisher, subscriber, buffering, limiting, mapping and file bodies: what
 * each hands out and when, what its method refuses, and which name a download gets.
 */
public class HttpClientStreams {
    static int port;
    static volatile String[] pieces = {"abc"};
    static volatile String extra = "";

    static void serve(Socket s) {
        try (s) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) { int c = in.read(); if (c < 0) return; head.append((char) c); }
                out.write(("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n" + extra + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
                for (String p : pieces) {
                    byte[] b = p.getBytes(StandardCharsets.UTF_8);
                    out.write((Integer.toHexString(b.length) + "\r\n").getBytes()); out.write(b); out.write("\r\n".getBytes()); out.flush();
                    Thread.sleep(30);
                }
                out.write("0\r\n\r\n".getBytes()); out.flush();
            }
        } catch (Exception e) { }
    }

    static String show(String s) { return s.replace("\r", "\\r").replace("\n", "\\n"); }

    static String chain(Throwable e) {
        StringBuilder b = new StringBuilder();
        for (; e != null; e = e.getCause()) b.append(e.getClass().getSimpleName()).append('(').append(e.getMessage() == null ? null : e.getMessage().replaceAll("(?s) in response \\[200.*", " in response").replaceAll("/\\S*/hc3\\w+", "DIR")).append(") ");
        return b.toString();
    }

    static String first(Throwable e) {
        while (e.getCause() != null) e = e.getCause();
        return chain(e);
    }

    static <T> void send(String what, HttpResponse.BodyHandler<T> h) {
        try (var c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var r = c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), h);
            Object body = r.body();
            if (body instanceof java.util.stream.Stream<?> st) body = st.map(x -> "[" + show((String) x) + "]").toList();
            if (body instanceof InputStream in) try (in) { body = "stream " + new String(in.readAllBytes()); } catch (IOException e) { body = "stream ! " + e.getMessage(); }
            System.out.println(what + " = " + body);
        } catch (Throwable e) { System.out.println(what + " ! " + first(e)); }
    }

    static class Items implements Flow.Subscriber<List<ByteBuffer>> {
        final List<String> log = new CopyOnWriteArrayList<>();
        final long each;
        Flow.Subscription s;
        Items(long each) { this.each = each; }
        public void onSubscribe(Flow.Subscription s) { this.s = s; log.add("sub"); s.request(each); }
        public void onNext(List<ByteBuffer> l) { StringBuilder b = new StringBuilder("next"); for (var x : l) b.append(' ').append(show(StandardCharsets.UTF_8.decode(x.duplicate()).toString())); log.add(b.toString()); if (each == 1) s.request(1); }
        public void onError(Throwable e) { log.add("error " + chain(e)); }
        public void onComplete() { log.add("complete"); }
    }

    static class Lines implements Flow.Subscriber<String> {
        final List<String> log = new CopyOnWriteArrayList<>();
        public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
        public void onNext(String l) { log.add("[" + show(l) + "]"); }
        public void onError(Throwable e) { log.add("error " + chain(e)); }
        public void onComplete() { log.add("complete"); }
    }

    static void arg(String what, Callable<?> c) {
        try { c.call(); System.out.println(what + " ok"); } catch (Throwable e) { System.out.println(what + " ! " + chain(e)); }
    }

    /** Names checked natively only, against the expected file. */
    static void strict() throws Exception {
        Path down = Files.createTempDirectory("hc3strict");
        for (String v : new String[] {"attachment; xfilename=a", "attachment; filename=\"b\"junk",
                "attachment; x=\"; filename=y\"; filename=z", "attachment; filename=\"c\td\"",
                "attachment; filename=\"..\\\\..\\\\e\"", "attachment; filename=\"/\"",
                "attachment; filename"}) {
            extra = "Content-Disposition: " + v + "\r\n";
            try (var c = HttpClient.newHttpClient()) {
                var r = c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(),
                        BodyHandlers.ofFileDownload(down, StandardOpenOption.CREATE, StandardOpenOption.WRITE));
                System.out.println(v + " -> " + down.relativize(r.body()));
                Files.delete(r.body());
            } catch (IOException e) {
                System.out.println(v + " ! " + e.getMessage().replaceAll("(?s)^java.io.IOException: ", ""));
            }
        }
        try (var left = Files.list(down)) {
            System.out.println("left " + left.count());
        }
        Files.delete(down);
    }

    static Flow.Subscription nobody() {
        return new Flow.Subscription() {
            public void request(long n) {}
            public void cancel() {}
        };
    }

    static ByteBuffer padded(String text) {
        ByteBuffer buffer = ByteBuffer.wrap(("." + text + ".").getBytes(StandardCharsets.US_ASCII));
        buffer.position(1).limit(text.length() + 1);
        return buffer;
    }

    static String positions(List<ByteBuffer> item) {
        return item.stream().map(b -> b.position() + "/" + b.limit()).toList().toString();
    }

    static void buffers(String what, java.net.http.HttpResponse.BodySubscriber<?> to) {
        to.onSubscribe(nobody());
        var one = List.of(padded("abcde"), padded("fg"));
        var two = List.of(padded("hi"));
        to.onNext(one);
        System.out.println(what + " " + positions(one));
        to.onNext(two);
        System.out.println("  second " + positions(one) + positions(two));
        to.onComplete();
        System.out.println("  at the end " + positions(one) + positions(two));
    }

    public static void main(String[] args) throws Exception {
        // What the client's own threads report is not compared.
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            if (!thread.getName().endsWith("-SelectorManager")) {
                e.printStackTrace();
            }
        });
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread a = new Thread(() -> { try { while (true) { Socket s = server.accept(); Thread t = new Thread(() -> serve(s)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        a.setDaemon(true); a.start();

        if (args.length > 0) {
            strict();
            return;
        }
        System.out.println("-- lines");
        pieces = new String[] {"a\r", "\nb\n\nc\r", "d\r\n", "\u00e9", "e"};
        send("ofLines", BodyHandlers.ofLines());
        for (String sep : new String[] {null, "\n", "\r\n", "b\n", "xx"}) {
            var l = new Lines();
            send("lines sep " + (sep == null ? null : show(sep)), BodyHandlers.fromLineSubscriber(l, x -> x.log, sep));
        }
        pieces = new String[] {"a\n"}; send("trailing newline", BodyHandlers.ofLines());
        send("trailing sep", BodyHandlers.fromLineSubscriber(new Lines(), x -> x.log, "\n"));
        pieces = new String[] {}; send("empty", BodyHandlers.ofLines());
        send("empty sep", BodyHandlers.fromLineSubscriber(new Lines(), x -> x.log, "\n"));
        pieces = new String[] {"axxxb"}; send("overlap", BodyHandlers.fromLineSubscriber(new Lines(), x -> x.log, "xx"));
        extra = "Content-Type: text/plain; charset=iso-8859-1\r\n"; pieces = new String[] {"\u00e9"}; send("charset", BodyHandlers.ofLines()); extra = "";

        System.out.println("-- items");
        pieces = new String[] {"abc", "de", "fghij"};
        for (long each : new long[] {1, Long.MAX_VALUE}) {
            var i = new Items(each); send("subscriber " + each, BodyHandlers.fromSubscriber(i, x -> x.log));
            for (int n : new int[] {1, 4, 100}) { var j = new Items(each); send("buffering " + n + " " + each, BodyHandlers.buffering(BodyHandlers.fromSubscriber(j, x -> x.log), n)); }
            for (long cap : new long[] {0, 3, 4, 9, 10}) { var j = new Items(each); send("limiting " + cap, BodyHandlers.limiting(BodyHandlers.fromSubscriber(j, x -> x.log), cap)); Thread.sleep(100); System.out.println("  " + j.log); }
        }
        send("limiting string", BodyHandlers.limiting(BodyHandlers.ofString(), 4));
        send("limiting stream", BodyHandlers.limiting(BodyHandlers.ofInputStream(), 4));
        pieces = new String[] {}; var k = new Items(1); send("buffering empty", BodyHandlers.buffering(BodyHandlers.fromSubscriber(k, x -> x.log), 4));
        pieces = new String[] {"abc", "de"};

        System.out.println("-- subscribers that throw");
        ForwardWalk.run();

        System.out.println("-- consumer, mapping");
        send("consumer", BodyHandlers.ofByteArrayConsumer(o -> System.out.println("  got " + o.map(x -> new String(x)))));
        send("consumer throws", BodyHandlers.ofByteArrayConsumer(o -> { throw new IllegalStateException("c"); }));
        send("mapping", i -> BodySubscribers.mapping(BodySubscribers.ofString(StandardCharsets.UTF_8), String::length));
        send("mapping throws", i -> BodySubscribers.mapping(BodySubscribers.ofString(StandardCharsets.UTF_8), s -> { throw new IllegalStateException("m"); }));

        System.out.println("-- publisher");
        try (var c = HttpClient.newHttpClient()) {
            var r = c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), BodyHandlers.ofPublisher());
            var one = new Items(1); var two = new Items(1);
            r.body().subscribe(one); r.body().subscribe(two);
            Thread.sleep(400);
            // How the body is cut into pieces is timing.
            System.out.println(String.join(",", one.log).replace(",next ", " ") + "\n" + two.log);
            arg("null subscriber", () -> { r.body().subscribe(null); return null; });
        }
        // The body is not there before the subscription is, so a subscriber cannot come first.
        for (String first : new String[] {"onSubscribe", "onError"}) {
            var body = BodySubscribers.ofPublisher();
            var pending = body.getBody().toCompletableFuture();
            var to = new Items(1);
            var from = new Flow.Subscription() {
                public void request(long n) { to.log.add("asked " + n); }
                public void cancel() { to.log.add("cancelled"); }
            };
            System.out.println(first + " before " + pending.isDone());
            if (first.equals("onError")) body.onError(new IOException("early"));
            System.out.println("after it " + pending.isDone());
            body.onSubscribe(from);
            System.out.println("subscribed " + pending.isDone());
            pending.join().subscribe(to);
            body.onSubscribe(from);
            if (first.equals("onSubscribe")) body.onComplete();
            System.out.println(to.log);
        }

        System.out.println("-- the buffers a subscriber was given");
        buffers("ofByteArray", BodySubscribers.ofByteArray());
        buffers("ofString", BodySubscribers.ofString(StandardCharsets.US_ASCII));
        Path into = Files.createTempFile("hc", "b");
        buffers("ofFile", BodySubscribers.ofFile(into));
        Files.delete(into);
        buffers("consumer", BodySubscribers.ofByteArrayConsumer(o -> {}));
        for (int size : new int[] {1, 4, 5, 100}) {
            buffers("buffering " + size, BodySubscribers.buffering(BodySubscribers.ofByteArray(), size));
            var kept = new Items(Long.MAX_VALUE);
            buffers("buffering to a subscriber " + size, BodySubscribers.buffering(BodySubscribers.fromSubscriber(kept), size));
        }
        buffers("limiting", BodySubscribers.limiting(BodySubscribers.ofByteArray(), 100));
        buffers("limiting too little", BodySubscribers.limiting(BodySubscribers.ofByteArray(), 3));
        buffers("mapping", BodySubscribers.mapping(BodySubscribers.ofByteArray(), b -> new String(b)));
        buffers("fromSubscriber", BodySubscribers.fromSubscriber(new Items(Long.MAX_VALUE)));
        buffers("replacing", BodySubscribers.replacing("x"));
        buffers("discarding", BodySubscribers.discarding());
        {
            var streamed = BodySubscribers.ofInputStream();
            streamed.onSubscribe(nobody());
            var item = List.of(padded("ab"), padded("cd"));
            streamed.onNext(item);
            System.out.println("ofInputStream " + positions(item));
            streamed.onComplete();
            var in = streamed.getBody().toCompletableFuture().join();
            System.out.println("  read " + (char) in.read() + " " + positions(item));
            System.out.println("  rest " + new String(in.readAllBytes()) + " " + positions(item));
            var lines = BodySubscribers.ofLines(StandardCharsets.US_ASCII);
            lines.onSubscribe(nobody());
            var more = List.of(padded("a\nb"));
            lines.onNext(more);
            System.out.println("ofLines " + positions(more));
            lines.onComplete();
            System.out.println("  " + lines.getBody().toCompletableFuture().join().toList() + " " + positions(more));
        }
        {
            var early = BodySubscribers.ofByteArray();
            early.onSubscribe(nobody());
            var item = List.of(padded("abc"));
            early.onNext(item);
            item.get(0).position(item.get(0).limit());
            early.onNext(List.of(padded("de")));
            early.onComplete();
            System.out.println("read by the program first " + new String(early.getBody().toCompletableFuture().join()));
        }

        System.out.println("-- files");
        Path dir = Files.createTempDirectory("hc3");
        for (var o : new OpenOption[][] {{}, {StandardOpenOption.READ}, {StandardOpenOption.APPEND, StandardOpenOption.TRUNCATE_EXISTING}, {StandardOpenOption.DELETE_ON_CLOSE}, {StandardOpenOption.CREATE_NEW}, {StandardOpenOption.WRITE}}) {
            arg("handler " + Arrays.toString(o), () -> BodyHandlers.ofFile(dir.resolve("x"), o));
            arg("subscriber " + Arrays.toString(o), () -> BodySubscribers.ofFile(dir.resolve("x"), o));
            arg("download " + Arrays.toString(o), () -> BodyHandlers.ofFileDownload(dir, o));
        }
        for (var o : new OpenOption[][] {{}, {StandardOpenOption.WRITE}, {StandardOpenOption.CREATE, StandardOpenOption.WRITE}, {StandardOpenOption.APPEND}, {StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE}, {StandardOpenOption.CREATE}}) {
            Path f = dir.resolve("f"); Files.writeString(f, "0123456789");
            try (var c = HttpClient.newHttpClient()) {
                c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), BodyHandlers.ofFile(f, o));
                System.out.println("file over " + Arrays.toString(o) + " written");
            } catch (IOException e) {
                System.out.println("file over " + Arrays.toString(o) + " failed");
            }
            System.out.println("  " + Files.readString(f));
        }
        Path f = dir.resolve("g"); Files.writeString(f, "0123456789"); send("file default over", i -> BodySubscribers.mapping(BodyHandlers.ofFile(f).apply(i), p -> p.getFileName())); System.out.println("  " + Files.readString(f));
        send("file no folder", BodyHandlers.ofFile(dir.resolve("no/x")));
        arg("download missing", () -> BodyHandlers.ofFileDownload(dir.resolve("no")));
        arg("download a file", () -> BodyHandlers.ofFileDownload(f));

        System.out.println("-- names");
        Path down = Files.createDirectory(dir.resolve("down"));
        String[] values = {
            null, "attachment", "inline; filename=a", "attachment; filename=a", "ATTACHMENT; FILENAME=b", "attachment;filename=c", "attachment ; filename = d",
            "attachment; filename=\"e f\"", "attachment; filename=\"\"", "attachment; filename=", "attachment; filename=\"../g\"", "attachment; filename=\"a/b/h\"",
            "attachment; filename=\"/etc/i\"", "attachment; filename=\"..\"", "attachment; filename=\".\"", "attachment; filename=\"a/..\"", "attachment; filename=\"a/\"",
            "attachment; filename=\"j\\\\k\"", "attachment; filename=\"..\\\\l\"", "attachment; filename=\"m\\\"n\"", "attachment; filename=o p", "attachment; filename=\"q",
            "attachment; filename*=UTF-8''r", "attachment; filename*=UTF-8''s; filename=t", "attachment; x=y; filename=u", "attachment; filename=v; filename=w",
            "filename=a1", "attachmentx; filename=a2", "attachment; filename=\"a4\"; y",
            "attachment; filename='a6'", "attachment; filename=a7/", "attachment; filename=\"C:\\\\a8\"", "attachment;; filename=a9", "attachment; filename=\"  \""};
        for (String v : values) {
            extra = v == null ? "" : "Content-Disposition: " + v + "\r\n";
            try (var c = HttpClient.newHttpClient()) {
                var r = c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), BodyHandlers.ofFileDownload(down, StandardOpenOption.CREATE, StandardOpenOption.WRITE));
                System.out.println(v + " -> " + dir.relativize(r.body()) + " holds " + Files.readString(r.body()));
            } catch (Throwable e) { // The messages are each library's own.
                Throwable cause = e;
                while (cause.getCause() != null) cause = cause.getCause();
                System.out.println(v + " ! " + cause.getClass().getSimpleName()); }
        }
        extra = "Content-Disposition: attachment; filename=a\r\nContent-Disposition: attachment; filename=b\r\n";
        send("two dispositions", i -> BodySubscribers.mapping(BodyHandlers.ofFileDownload(down, StandardOpenOption.CREATE, StandardOpenOption.WRITE).apply(i), p -> p.getFileName()));
        System.out.println("outside untouched " + Files.readString(f));
        try (var w = Files.walk(dir)) { System.out.println(w.map(p -> dir.relativize(p).toString()).sorted().toList()); }
    }
}

/**
 * What the subscribers that wrap a program's own do when one of its methods throws, comes twice or
 * out of turn. How much the line subscriber asks for, and what it does when its finisher throws, are
 * not compared: the first is its own, and after the second its body stays pending on the JVM.
 */
class ForwardWalk {
    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable thrown) throws T {
        throw (T) thrown;
    }

    static final class Own<I> implements Flow.Subscriber<I> {
        final String throwsIn;
        final List<String> log = new ArrayList<>();
        Throwable thrown;
        Flow.Subscription got;
        Own(String throwsIn) { this.throwsIn = throwsIn; }
        void at(String name) {
            log.add(name);
            if (List.of(throwsIn.split("\\+")).contains(name)) {
                ForwardWalk.<RuntimeException>sneak(thrown != null ? thrown : new ArithmeticException("from " + name));
            }
        }
        public void onSubscribe(Flow.Subscription s) { got = s; at("onSubscribe"); s.request(Long.MAX_VALUE); }
        public void onNext(I item) { at("onNext"); }
        public void onError(Throwable t) { log.add(t.toString()); at("onError"); }
        public void onComplete() { at("onComplete"); }
    }

    /** The body, waited for only after a completion, which may come from another thread. */
    static String state(BodySubscriber<?> b, boolean wait) {
        var f = b.getBody().toCompletableFuture();
        if (wait) {
            try { f.get(20, TimeUnit.SECONDS); }
            catch (InterruptedException | ExecutionException | TimeoutException | CancellationException e) { }
        }
        if (!f.isDone()) return "pending";
        try { return "value " + f.getNow(null); }
        catch (CompletionException | CancellationException e) { return "failed with " + (e.getCause() == null ? e : e.getCause()); }
    }

    static void step(String name, BodySubscriber<?> b, Runnable r) {
        String thrown = "returns";
        try { r.run(); } catch (Throwable t) { thrown = "throws " + t; }
        System.out.println("    " + name + " " + thrown + ", body " + state(b, name.endsWith("onComplete")));
    }

    /** Requests of the line subscriber's are left out. */
    static Flow.Subscription sub(String name, List<String> log, boolean requests) {
        return new Flow.Subscription() {
            public void request(long n) { if (requests) log.add(name + " request " + n); }
            public void cancel() { log.add(name + " cancel"); }
        };
    }

    static List<ByteBuffer> item() {
        return List.of(ByteBuffer.wrap("a\nb\n".getBytes()));
    }

    static void walk(String kind, String throwsIn, String end) {
        var log = new ArrayList<String>();
        var bytes = new Own<List<ByteBuffer>>(throwsIn);
        var lines = new Own<String>(throwsIn);
        boolean line = kind.contains("Line");
        BodySubscriber<?> b = switch (kind) {
            case "fromSubscriber" -> BodySubscribers.fromSubscriber(bytes);
            case "fromSubscriber finisher" -> BodySubscribers.fromSubscriber(bytes, o -> {
                if (throwsIn.contains("finisher")) throw new ArithmeticException("from finisher");
                return "done"; });
            case "fromLineSubscriber" -> BodySubscribers.fromLineSubscriber(lines);
            default -> BodySubscribers.fromLineSubscriber(lines, o -> "done", StandardCharsets.UTF_8, "\n");
        };
        System.out.println(kind + ", throws in " + throwsIn + ", ends with " + end);
        step("onSubscribe", b, () -> b.onSubscribe(sub("first", log, !line)));
        step("second onSubscribe", b, () -> b.onSubscribe(sub("second", log, !line)));
        step("onNext", b, () -> b.onNext(item()));
        if (end.equals("error")) {
            step("onError", b, () -> b.onError(new IOException("lost")));
            step("second onError", b, () -> b.onError(new IOException("again")));
        } else {
            step("onComplete", b, b::onComplete);
            step("second onComplete", b, b::onComplete);
        }
        System.out.println("    program saw " + (line ? lines.log : bytes.log) + ", subscriptions " + log);
    }

    /** The forwarding subscriber out of turn, with null, and throwing what is no exception. */
    static void outOfTurn() {
        var log = new ArrayList<String>();
        var first = sub("first", log, true);
        var own = new Own<List<ByteBuffer>>("nothing");
        var runs = new java.util.concurrent.atomic.AtomicInteger();
        BodySubscriber<String> b = BodySubscribers.fromSubscriber(own, o -> "done " + runs.incrementAndGet());
        step("onNext before", b, () -> b.onNext(item()));
        step("onSubscribe null", b, () -> b.onSubscribe(null));
        step("onNext null", b, () -> b.onNext(null));
        step("onError null", b, () -> b.onError(null));
        step("onSubscribe", b, () -> b.onSubscribe(first));
        step("same onSubscribe", b, () -> b.onSubscribe(first));
        System.out.println("    given the upstream one " + (own.got == first) + ", same stage " + (b.getBody() == b.getBody()));
        for (long n : new long[] {0, -1, 5}) own.got.request(n);
        own.got.cancel();
        own.got.cancel();
        step("onNext empty after cancel", b, () -> b.onNext(List.of()));
        step("onComplete", b, b::onComplete);
        step("onError after onComplete", b, () -> b.onError(new IOException("late")));
        System.out.println("    finisher ran " + runs.get() + ", program saw " + own.log + ", subscriptions " + log);

        var early = new Own<List<ByteBuffer>>("nothing");
        BodySubscriber<Void> c = BodySubscribers.fromSubscriber(early);
        step("onError before", c, () -> c.onError(new IOException("early")));
        step("onSubscribe after", c, () -> c.onSubscribe(sub("third", log, true)));
        step("onNext after", c, () -> c.onNext(item()));
        step("onComplete after", c, c::onComplete);
        System.out.println("    program saw " + early.log);

        for (Throwable thrown : new Throwable[] {new Error("e"), new IOException("io"), new Throwable("t"), new StackOverflowError("s")}) {
            var failing = new Own<List<ByteBuffer>>("onNext");
            failing.thrown = thrown;
            BodySubscriber<Void> d = BodySubscribers.fromSubscriber(failing);
            step("onSubscribe", d, () -> d.onSubscribe(sub("fourth", log, false)));
            step("onNext", d, () -> d.onNext(item()));
            step("onNext", d, () -> d.onNext(item()));
            step("onComplete", d, d::onComplete);
            System.out.println("    program saw " + failing.log);
        }
        for (String throwsIn : new String[] {"onNext+onError", "onComplete+finisher"}) {
            var both = new Own<List<ByteBuffer>>(throwsIn);
            BodySubscriber<String> e = BodySubscribers.fromSubscriber(both, o -> "done");
            step("onSubscribe", e, () -> e.onSubscribe(sub("fifth", log, false)));
            step("onNext", e, () -> e.onNext(item()));
            step("onComplete", e, e::onComplete);
            System.out.println("    program saw " + both.log);
        }
        for (Object[] made : new Object[][] {{null, "x"}, {own, null}, {null, null}}) {
            @SuppressWarnings("unchecked")
            var subscriber = (Own<List<ByteBuffer>>) made[0];
            try {
                if (made[1] == null) BodySubscribers.fromSubscriber(subscriber, null);
                else BodySubscribers.fromSubscriber(subscriber, o -> "");
                System.out.println("made");
            } catch (NullPointerException e) { System.out.println("null refused"); }
        }
        try { BodySubscribers.fromSubscriber(null); System.out.println("made"); }
        catch (NullPointerException e) { System.out.println("null refused"); }
    }

    static void run() {
        for (String kind : List.of("fromSubscriber", "fromSubscriber finisher", "fromLineSubscriber", "fromLineSubscriber finisher")) {
            for (String in : List.of("nothing", "onSubscribe", "onNext", "onError", "onComplete", "finisher")) {
                for (String end : List.of("complete", "error")) {
                    walk(kind, in, end);
                }
            }
        }
        outOfTurn();
    }
}
