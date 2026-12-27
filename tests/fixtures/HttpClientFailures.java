import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.*;

/**
 * What the program's subscriber can do to a paced body before, amid and after it, what a file body
 * does when the file cannot be written, and where {@code mapping} runs. After each, a further
 * request shows which connection serves it.
 */
public class HttpClientFailures {
    static int port;
    static int accepted;

    static void serve(Socket s, int n) {
        try (s) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) { int c = in.read(); if (c < 0) return; head.append((char) c); }
                String path = head.toString().split(" ")[1];
                if (path.equals("/after")) {
                    String b = "on " + n;
                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + b.length() + "\r\n\r\n" + b).getBytes()); out.flush();
                    continue;
                }
                if (path.equals("/cut")) {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nabcd".getBytes()); out.flush();
                    Thread.sleep(100);
                    return;
                }
                out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Disposition: attachment; filename=d\r\n\r\n".getBytes()); out.flush();
                for (String p : new String[] {"a\nb\n", "c\nd\n", "e\nf\n"}) {
                    Thread.sleep(40);
                    out.write(("4\r\n" + p + "\r\n").getBytes()); out.flush();
                }
                out.write("0\r\n\r\n".getBytes()); out.flush();
            }
        } catch (Exception e) { }
    }

    static HttpRequest get(String p) { return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + p)).build(); }

    static String first(Throwable e) {
        // The end of a short body may be nested deeper, so what names the length is compared.
        while (e.getCause() != null && !String.valueOf(e.getMessage()).contains("content-length")) e = e.getCause();
        return e.getClass().getSimpleName() + "(" + e.getMessage() + ")";
    }

    static <T> void run(String what, HttpResponse.BodyHandler<T> h, List<String> log) throws Exception {
        run("/", what, h, log);
    }

    static <T> void run(String path, String what, HttpResponse.BodyHandler<T> h, List<String> log) throws Exception {
        try (var c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var f = c.sendAsync(get(path), h);
            String result;
            try { var r = f.get(1, TimeUnit.SECONDS); result = "= " + r.body(); }
            catch (TimeoutException e) { result = "waiting"; }
            catch (ExecutionException e) { result = "! " + first(e); }
            Thread.sleep(200);
            String after = c.send(get("/after"), BodyHandlers.ofString()).body();
            boolean same = after.equals("on " + accepted);
            System.out.println(what + " " + result.replaceAll("/[^()]*/hcu[0-9]+", "DIR") + " " + (log == null ? "" : log) + " after: " + after.replaceAll("[0-9]+", "") + (reused(after) ? " same" : " new"));
            f.cancel(true);
            c.shutdownNow();
        }
    }

    static int before;
    static boolean reused(String after) { int n = Integer.parseInt(after.substring(3)); boolean r = n == before + 1; before = accepted; return r; }

    static final class Sub<I> implements Flow.Subscriber<I> {
        final List<String> log = new CopyOnWriteArrayList<>();
        final String when, act;
        Flow.Subscription s;
        int seen;
        Sub(String when, String act) { this.when = when; this.act = act; }
        void act() {
            log.add(act);
            switch (act) {
                case "cancel" -> s.cancel();
                case "zero" -> s.request(0);
                default -> s.request(-1);
            }
        }
        public void onSubscribe(Flow.Subscription s) { this.s = s; if (when.equals("before")) act(); else s.request(1); }
        public void onNext(I i) { log.add("n"); if (when.equals("middle") && ++seen == 2) act(); else s.request(1); }
        public void onError(Throwable e) { log.add("error " + e.getClass().getSimpleName() + "(" + e.getMessage() + ")"); }
        public void onComplete() { log.add("complete"); if (when.equals("after")) act(); }
    }

    /** The device and number of a file. */
    static String key(Path file) throws IOException {
        return Files.readAttributes(file, BasicFileAttributes.class).fileKey().toString();
    }

    /** Whether a descriptor has the device of its file. On macOS it has another one. */
    static final boolean DEVICES = devices();

    static boolean devices() {
        try {
            Path file = Files.createTempFile("device", ".txt");
            try (var out = new FileOutputStream(file.toFile())) {
                String key = key(file);
                for (String fd : new File("/dev/fd").list()) {
                    try { if (key(Path.of("/dev/fd", fd)).equals(key)) return true; }
                    catch (IOException e) { }
                }
                return false;
            } finally {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** What tells a file from the others, and its descriptors have too. */
    static String number(Path file) throws IOException {
        String key = key(file);
        return DEVICES ? key : key.substring(key.indexOf("ino="));
    }

    /** How many descriptors are open on the file with this number. */
    static int openOn(String number) {
        int count = 0;
        for (String fd : new File("/dev/fd").list()) {
            try { if (number(Path.of("/dev/fd", fd)).equals(number)) count++; }
            catch (IOException e) { }
        }
        return count;
    }

    static String finish(String in) {
        if (in.equals("finisher")) throw new ArithmeticException("from finisher");
        return "done";
    }

    /** Throws in one method; what it was told is logged, without the items. */
    static final class Throwing<I> implements Flow.Subscriber<I> {
        final List<String> log = new CopyOnWriteArrayList<>();
        final String in;
        Throwing(String in) { this.in = in; }
        void at(String name) {
            log.add(name);
            if (in.equals(name)) throw new ArithmeticException("from " + name);
        }
        public void onSubscribe(Flow.Subscription s) { at("onSubscribe"); s.request(Long.MAX_VALUE); }
        // How many items a body is cut into is timing.
        public void onNext(I item) { if (!log.contains("onNext")) at("onNext"); }
        public void onError(Throwable e) { log.add(e.getClass().getSimpleName()); at("onError"); }
        public void onComplete() { at("onComplete"); }
    }

    /** A subscriber that fails or completes its own body. */
    static HttpResponse.BodySubscriber<String> own(String how, List<String> log) {
        var body = new CompletableFuture<String>();
        return new HttpResponse.BodySubscriber<String>() {
            Flow.Subscription s;
            public CompletionStage<String> getBody() { return body; }
            public void onSubscribe(Flow.Subscription given) {
                s = given;
                if (how.equals("onSubscribe fail")) body.completeExceptionally(new ArithmeticException("own"));
                else s.request(Long.MAX_VALUE);
            }
            public void onNext(List<ByteBuffer> item) {
                if (how.equals("onNext cancel fail")) { s.cancel(); body.completeExceptionally(new ArithmeticException("own")); }
                if (how.equals("onNext fail cancel")) { body.completeExceptionally(new ArithmeticException("own")); s.cancel(); }
                if (how.equals("onNext cancel")) { s.cancel(); body.complete("cancelled"); }
            }
            public void onError(Throwable e) { log.add("error " + e.getClass().getSimpleName()); }
            public void onComplete() {
                log.add("complete");
                if (how.equals("onComplete fail")) body.completeExceptionally(new ArithmeticException("own"));
                else body.complete("done");
            }
        };
    }

    /**
     * Both ways of sending, each with a client of its own: how the response ends, what the
     * subscriber was told, and that a further request is answered. Which connection serves that one
     * is timing where the body had already arrived.
     */
    static <T> void thrown(String what, HttpResponse.BodyHandler<T> h, List<String> log) throws Exception {
        for (boolean async : new boolean[] {true, false}) {
            log.clear();
            try (var c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
                String result;
                try { result = "= " + (async ? c.sendAsync(get("/"), h).get(5, TimeUnit.SECONDS) : c.send(get("/"), h)).body(); }
                catch (TimeoutException e) { result = "waiting"; }
                catch (ExecutionException | IOException e) {
                    Throwable root = e;
                    while (root.getCause() != null) root = root.getCause();
                    result = "! " + root.getClass().getSimpleName() + "(" + root.getMessage() + ")";
                }
                // An exception from onComplete races with the body, which the JVM completes on another
                // thread, so a request may end with either (5 of 48 runs of the JVM differed).
                if (what.endsWith(" onComplete")
                        && (result.equals("= done") || result.equals("! ArithmeticException(from onComplete)"))) {
                    result = "= done or the exception";
                }
                Thread.sleep(200);
                String after = c.send(get("/after"), BodyHandlers.ofString()).body();
                System.out.println(what + (async ? " async " : " send ") + result + " " + log + " after: " + after.replaceAll("[0-9]+", ""));
                c.shutdownNow();
            }
        }
    }

    /** A reading function in a wrapper, or on an executor of one thread: {@code mapping} finishes on one thread. */
    static void wrapped() throws Exception {
        java.util.function.Function<InputStream, String> read = s -> { try (s) { return new String(s.readAllBytes()).replace("\n", ""); } catch (IOException e) { return "failed"; } };
        try (var c = HttpClient.newHttpClient()) {
                System.out.println("limited mapping " + c.send(get("/"), i -> BodySubscribers.limiting(BodySubscribers.mapping(BodySubscribers.ofInputStream(), read), 100)).body());
                System.out.println("own wrapper " + c.send(get("/"), i -> {
                    var to = BodySubscribers.mapping(BodySubscribers.ofInputStream(), read);
                    return new HttpResponse.BodySubscriber<String>() {
                        public CompletionStage<String> getBody() { return to.getBody(); }
                        public void onSubscribe(Flow.Subscription s) { to.onSubscribe(s); }
                        public void onNext(List<ByteBuffer> l) { to.onNext(l); }
                        public void onError(Throwable e) { to.onError(e); }
                        public void onComplete() { to.onComplete(); }
                    };
                }).body());
        }
        var one = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var c = HttpClient.newBuilder().executor(one).build()) {
            System.out.println("one thread " + c.send(get("/"), i -> BodySubscribers.mapping(BodySubscribers.ofInputStream(), read)).body());
        }
        one.shutdown();
    }

    public static void main(String[] args) throws Exception {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread a = new Thread(() -> { try { while (true) { Socket s = server.accept(); int n = ++accepted; Thread t = new Thread(() -> serve(s, n)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        a.setDaemon(true); a.start();

        if (args.length > 0) {
            wrapped();
            return;
        }
        for (String when : new String[] {"before", "middle", "after"}) {
            for (String act : new String[] {"cancel", "zero", "negative"}) {
                var l = new Sub<String>(when, act);
                run("lines " + when + " " + act, BodyHandlers.fromLineSubscriber(l), l.log);
                var b = new Sub<List<ByteBuffer>>(when, act);
                run("buffering " + when + " " + act, BodyHandlers.buffering(BodyHandlers.fromSubscriber(b), 3), b.log);
                var p = new Sub<List<ByteBuffer>>(when, act);
                run("subscriber " + when + " " + act, BodyHandlers.fromSubscriber(p), p.log);
            }
        }

        System.out.println("-- a subscriber that throws");
        for (String in : new String[] {"onSubscribe", "onNext", "onError", "onComplete", "finisher"}) {
            var bytes = new Throwing<List<ByteBuffer>>(in);
            thrown("subscriber " + in, BodyHandlers.fromSubscriber(bytes, o -> finish(in)), bytes.log);
            var lines = new Throwing<String>(in);
            thrown("lines " + in, BodyHandlers.fromLineSubscriber(lines, o -> finish(in), null), lines.log);
        }
        for (String how : new String[] {"onSubscribe fail", "onNext cancel fail", "onNext fail cancel", "onNext cancel", "onComplete fail"}) {
            var log = new CopyOnWriteArrayList<String>();
            thrown(how, i -> own(how, log), log);
        }

        System.out.println("-- files");
        Path held = Files.createTempFile("held", ".txt");
        String heldNumber = number(held);
        try (var out = new FileOutputStream(held.toFile())) {
            System.out.println("control " + openOn(heldNumber));
        }
        System.out.println("closed " + openOn(heldNumber));
        Files.delete(held);
        Path full = Path.of("/dev/full");
        // macOS has no such device.
        if (Files.exists(full)) {
            run("full", BodyHandlers.ofFile(full, StandardOpenOption.WRITE), null);
            System.out.println("open " + openOn(number(full)));
        }
        Path dir = Files.createTempDirectory("hcu");
        Path shut = Files.createDirectory(dir.resolve("shut"));
        var made = BodyHandlers.ofFileDownload(shut, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        Files.setPosixFilePermissions(shut, PosixFilePermissions.fromString("r-xr-xr-x"));
        try { BodyHandlers.ofFileDownload(shut); System.out.println("made"); } catch (Exception e) { System.out.println("unwritable " + e.getClass().getSimpleName() + " " + e.getMessage().replace(dir.toString(), "DIR")); }
        run("unwritable after", made, null);
        run("unwritable file", BodyHandlers.ofFile(shut.resolve("x")), null);
        Files.setPosixFilePermissions(shut, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path gone = Files.createDirectory(dir.resolve("gone"));
        var early = BodyHandlers.ofFileDownload(gone, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        Files.delete(gone);
        run("gone before", early, null);
        run("gone file", BodyHandlers.ofFile(gone.resolve("x")), null);
        Path mid = Files.createDirectory(dir.resolve("mid"));
        var h = BodyHandlers.ofFile(mid.resolve("x"));
        var deleted = new CopyOnWriteArrayList<String>();
        run("gone during", i -> BodySubscribers.mapping(new HttpResponse.BodySubscriber<Path>() {
            final HttpResponse.BodySubscriber<Path> to = h.apply(i);
            public CompletionStage<Path> getBody() { return to.getBody(); }
            public void onSubscribe(Flow.Subscription s) { to.onSubscribe(s); }
            public void onNext(List<ByteBuffer> l) {
                try { if (Files.exists(mid.resolve("x"))) deleted.add(number(mid.resolve("x"))); Files.deleteIfExists(mid.resolve("x")); Files.deleteIfExists(mid); } catch (IOException e) { System.out.println(e); }
                to.onNext(l);
            }
            public void onError(Throwable e) { to.onError(e); }
            public void onComplete() { to.onComplete(); }
        }, p -> "exists " + Files.exists(p)), null);
        System.out.println("open " + deleted.stream().map(HttpClientFailures::openOn).toList());

        Path cut = Files.createDirectory(dir.resolve("cut"));
        run("/cut", "cut off", BodyHandlers.ofFile(cut.resolve("y")), null);
        System.out.println("open " + openOn(number(cut.resolve("y"))) + " holds " + Files.readString(cut.resolve("y")));
        System.out.println("-- mapping thread");
        var exec = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "mine"); t.setDaemon(true); return t; });
        for (boolean own : new boolean[] {true, false}) {
            var b = HttpClient.newBuilder();
            if (own) b.executor(exec);
            try (var c = b.build()) {
                Thread caller = Thread.currentThread();
                c.send(get("/after"), i -> BodySubscribers.mapping(BodySubscribers.ofString(StandardCharsets.UTF_8), s -> { var t = Thread.currentThread(); System.out.println("string: mine " + t.getName().equals("mine") + " caller " + (t == caller) + " daemon " + t.isDaemon()); return s; }));
                c.send(get("/after"), i -> BodySubscribers.mapping(BodySubscribers.ofInputStream(), s -> { var t = Thread.currentThread(); System.out.println("stream: mine " + t.getName().equals("mine") + " caller " + (t == caller) + " daemon " + t.isDaemon()); try (s) { s.readAllBytes(); } catch (IOException e) { } return s; }));
            }
        }
        {
            try (var c = HttpClient.newHttpClient()) {
                java.util.function.Function<InputStream, String> read = s -> { try (s) { return new String(s.readAllBytes()).replace("\n", ""); } catch (IOException e) { return "failed"; } };
                System.out.println("pieces " + c.send(get("/"), i -> BodySubscribers.mapping(BodySubscribers.ofInputStream(), read)).body());
                System.out.println("twice " + c.send(get("/"), i -> BodySubscribers.mapping(BodySubscribers.mapping(BodySubscribers.ofInputStream(), read), String::length)).body());
                System.out.println("limited " + c.send(get("/"), i -> BodySubscribers.mapping(BodySubscribers.limiting(BodySubscribers.ofInputStream(), 100), read)).body());
                System.out.println("buffered " + c.send(get("/"), i -> BodySubscribers.mapping(BodySubscribers.buffering(BodySubscribers.ofInputStream(), 3), read)).body());
            }
        }
    }
}
