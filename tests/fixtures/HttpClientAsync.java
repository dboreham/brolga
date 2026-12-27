import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/**
 * {@code sendAsync}: where it fails, what a cancel does at each point of an exchange, which futures
 * can cancel, and a body that is read long after it began or never.
 */
public class HttpClientAsync {
    static int port;
    /**
     * The current section's log. A connection writes to the one of its last request, so that a
     * closing that comes late is not counted in a later section.
     */
    static volatile List<String> SEEN = new CopyOnWriteArrayList<>();
    static final Object LOGGED = new Object();

    static final int LARGE = 1 << 20;

    static void serve(Socket s) {
        List<String> mine = SEEN;
        try (s) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            // Whether a client that is closing opens a connection it then leaves unused is timing.
            boolean asked = false;
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) { int c = in.read(); if (c < 0) { if (asked) note(mine, "eof"); return; } head.append((char) c); }
                String path = head.toString().split(" ")[1];
                mine = SEEN;
                asked = true;
                note(mine, path + (head.toString().contains("\nHost: h.test") ? " host=h.test" : ""));
                if (path.equals("/silent")) { while (in.read() >= 0) { } note(mine, "eof"); return; }
                if (path.equals("/head")) { out.write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nab".getBytes()); out.flush(); while (in.read() >= 0) { } note(mine, "eof"); return; }
                if (path.equals("/last")) { out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".getBytes()); out.flush(); continue; }
                if (path.startsWith("/hop")) { Thread.sleep(1000); int n = Integer.parseInt(path.substring(4)); out.write(("HTTP/1.1 302 F\r\nContent-Length: 0\r\nLocation: " + (n > 0 ? "/hop" + (n - 1) : "/a") + "\r\n\r\n").getBytes()); continue; }
                if (path.equals("/same")) { out.write("HTTP/1.1 302 F\r\nContent-Length: 0\r\nLocation: /a\r\n\r\n".getBytes()); continue; }
                if (path.equals("/tosilent")) { Thread.sleep(600); out.write("HTTP/1.1 302 F\r\nContent-Length: 0\r\nLocation: /silent\r\n\r\n".getBytes()); continue; }
                if (path.equals("/large")) { out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + LARGE + "\r\n\r\n").getBytes()); out.write(new byte[LARGE]); out.flush(); continue; }
                if (path.equals("/away")) { out.write(("HTTP/1.1 302 F\r\nContent-Length: 0\r\nLocation: http://localhost:" + port + "/a\r\n\r\n").getBytes()); continue; }
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes());
                out.flush();
            }
        } catch (IOException reset) { note(mine, "eof"); }
        // A reset is a closing too.
        catch (Exception e) { note(mine, "peer " + e.getClass().getSimpleName()); }
    }

    static URI uri(String p) { return URI.create("http://127.0.0.1:" + port + p); }
    static HttpRequest get(String p) { return HttpRequest.newBuilder(uri(p)).build(); }
    static HttpClient.Builder builder() { return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1); }

    /** The outer one: what hangs under a refused or a timed out exchange is each library's own. */
    static String outer(Throwable e) {
        return e.getClass().getSimpleName()
                + (e instanceof CompletionException ? " " + e.getCause().getClass().getSimpleName()
                        : "");
    }

    /**
     * Whether it ended by cancellation. While the program's own code runs, the JVM's future holds
     * the cancellation in either of two ways.
     */
    static boolean ofCancel(CompletableFuture<?> f) {
        try {
            f.get(1, TimeUnit.SECONDS);
        } catch (CancellationException e) {
            return true;
        } catch (ExecutionException e) {
            return e.getCause() instanceof CancellationException;
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    static String chain(Throwable e) {
        StringBuilder b = new StringBuilder();
        for (; e != null; e = e.getCause()) b.append(e.getClass().getSimpleName()).append('(').append(e.getMessage()).append(") ");
        return b.toString().replace("" + port, "PORT");
    }

    static String state(CompletableFuture<?> f) {
        try {
            Object v = f.get(3, TimeUnit.SECONDS);
            return "= " + (v instanceof HttpResponse<?> r ? r.statusCode() : v);
        } catch (TimeoutException e) { return "waiting"; }
        catch (Throwable e) { return "! " + chain(e) + "cancelled=" + f.isCancelled(); }
    }

    /** Logs into one section's list and wakes whoever waits for it. */
    static void note(List<String> in, String what) {
        in.add(what);
        synchronized (LOGGED) {
            LOGGED.notifyAll();
        }
    }

    /** Waits, for half a minute at most, until the log has what {@code done} looks for. */
    static void await(BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 30_000_000_000L;
        synchronized (LOGGED) {
            while (!done.getAsBoolean() && System.nanoTime() < end) {
                LOGGED.wait(100);
            }
        }
    }

    static void closings(int count) throws InterruptedException {
        await(() -> SEEN.stream().filter(s -> s.startsWith("eof")).count() >= count);
    }

    static boolean has(String start) {
        return SEEN.stream().anyMatch(s -> s.startsWith(start));
    }

    /**
     * The log with the closings last: each is another connection's, and falls among the requests
     * as timing has it.
     */
    static List<String> log() {
        List<String> log = new ArrayList<>(SEEN);
        List<String> ends = log.stream().filter(s -> s.startsWith("eof")).sorted().toList();
        log.removeIf(s -> s.startsWith("eof"));
        log.addAll(ends);
        return log;
    }

    static void seen(String what, int count) throws InterruptedException {
        closings(count);
        System.out.println("  peer " + what + " " + log());
        SEEN = new CopyOnWriteArrayList<>();
    }

    /** As {@code seen}, in an order of its own: which end sees the cancel first is timing. */
    static void sorted(String what, int count) throws InterruptedException {
        closings(count);
        System.out.println("  peer " + what + " " + SEEN.stream().sorted().toList());
        SEEN = new CopyOnWriteArrayList<>();
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread accept = new Thread(() -> { try { while (true) { Socket s = server.accept(); Thread t = new Thread(() -> serve(s)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        accept.setDaemon(true); accept.start();
        HttpClient c = builder().followRedirects(HttpClient.Redirect.NORMAL).build();
        ServerSocket gone = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        int closed = gone.getLocalPort();
        gone.close();

        System.out.println("-- redirect leftovers");
        System.out.println("host " + state(c.sendAsync(HttpRequest.newBuilder(uri("/away")).header("Host", "h.test").build(), BodyHandlers.ofString()))); seen("host", 0);
        // Three answers of 1 s each against a limit of 2.5 s, which is for each request alone.
        System.out.println("hops under a limit " + state(c.sendAsync(HttpRequest.newBuilder(uri("/hop2")).timeout(Duration.ofMillis(2500)).build(), BodyHandlers.ofString())));
        // The chain's last request, so that none of it shows in the next case.
        await(() -> SEEN.contains("/a"));
        seen("hops", 0);

        System.out.println("-- at once");
        for (String what : new String[] {"null request", "null handler", "bad", "port"}) {
            try {
                var f = switch (what) {
                    case "null request" -> c.sendAsync(null, BodyHandlers.ofString());
                    case "null handler" -> c.sendAsync(get("/a"), null);
                    case "bad" -> c.sendAsync(HttpRequest.newBuilder(uri("/a")).header("Content-Length", "1").build(), BodyHandlers.ofString());
                    default -> c.sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:99999/")).build(), BodyHandlers.ofString());
                };
                System.out.println(what + " future " + state(f));
            } catch (Throwable e) { System.out.println(what + " throws " + chain(e)); }
        }
        HttpClient down = builder().build(); down.shutdown();
        System.out.println("after shutdown " + state(down.sendAsync(get("/a"), BodyHandlers.ofString())));
        Thread.currentThread().interrupt();
        var fi = c.sendAsync(get("/a"), BodyHandlers.ofString());
        System.out.println("interrupted caller keeps flag " + Thread.interrupted() + " " + state(fi)); seen("x", 0);
        System.out.println("three args " + state(c.sendAsync(get("/a"), BodyHandlers.ofString(), null))); seen("x", 0);

        System.out.println("-- failures through join");
        for (String p : new String[] {"refused", "handler", "limit"}) {
            var f = switch (p) {
                case "refused" -> c.sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + closed + "/")).build(), BodyHandlers.ofString());
                case "handler" -> c.sendAsync(get("/a"), i -> { throw new IllegalStateException("h"); });
                default -> c.sendAsync(HttpRequest.newBuilder(uri("/silent")).timeout(Duration.ofMillis(3000)).build(), BodyHandlers.ofString());
            };
            try { f.join(); } catch (Throwable e) { System.out.println(p + " join " + (!p.equals("handler") ? outer(e) : chain(e))); }
            System.out.println(p + " exceptionNow " + (!p.equals("handler") ? outer(f.exceptionNow()) : chain(f.exceptionNow())));
            f.handle((r, e) -> e).thenAccept(e -> System.out.println(p + " handle " + (!p.equals("handler") ? outer(e) : chain(e)))).join();
            // Whether a connection is closed after a handler that threw is each library's own.
            if (p.equals("handler")) {
                SEEN.removeIf("eof"::equals);
            }
            seen(p, p.equals("limit") ? 1 : 0);
        }

        System.out.println("-- cancel");
        for (String p : new String[] {"/silent", "/head"}) {
            for (String how : new String[] {"cancel true", "cancel false", "complete", "completeExceptionally", "dependent true", "dependent false", "orTimeout", "obtrude"}) {
                var f = builder().build().sendAsync(get(p), BodyHandlers.ofString());
                await(() -> has(p));
                String r;
                try {
                    switch (how) {
                        case "cancel true" -> r = "" + f.cancel(true) + " " + f.isDone();
                        case "cancel false" -> r = "" + f.cancel(false) + " " + f.isCancelled() + " " + f.isDone();
                        case "complete" -> r = "" + f.complete(null);
                        case "completeExceptionally" -> r = "" + f.completeExceptionally(new ArithmeticException("mine"));
                        case "dependent true" -> { var d = f.thenApply(x -> x.statusCode()); r = d.cancel(true) + " " + d.isCompletedExceptionally(); }
                        case "dependent false" -> { var d = f.thenApply(x -> x.statusCode()); r = d.cancel(false) + " " + state(d); }
                        case "orTimeout" -> { f.orTimeout(100, TimeUnit.MILLISECONDS); r = ""; }
                        default -> { f.obtrudeValue(null); r = "obtruded"; }
                    }
                } catch (Throwable e) { r = "throws " + chain(e); }
                System.out.println(p + " " + how + " -> " + r + " then "
                        + (how.endsWith(" true") ? "cancelled " + ofCancel(f) : state(f)));
                seen(how, how.endsWith(" true") ? 1 : 0);
            }
        }
        System.out.println("cancel twice, during handler, during subscriber");
        var gate = new CountDownLatch(1);
        var f = builder().build().sendAsync(get("/a"), i -> { try { gate.await(); } catch (InterruptedException e) { note(SEEN, "handler interrupted"); } return BodySubscribers.ofString(StandardCharsets.UTF_8); });
        await(() -> has("/a")); System.out.println("in handler " + f.cancel(true) + " " + f.isDone() + " " + ofCancel(f)); gate.countDown(); sorted("handler", 1);
        var sub = new BodySubscriber<String>() {
            public CompletionStage<String> getBody() { return new CompletableFuture<>(); }
            public void onSubscribe(Flow.Subscription s) { s.request(9); }
            public void onNext(List<ByteBuffer> l) { note(SEEN, "onNext"); }
            public void onError(Throwable e) { note(SEEN, "onError " + chain(e)); }
            public void onComplete() { note(SEEN, "onComplete"); }
        };
        var g = builder().build().sendAsync(get("/head"), i -> sub);
        await(() -> has("onNext")); System.out.println("in subscriber " + g.cancel(true) + " " + g.isDone() + " " + ofCancel(g)); await(() -> has("onError")); sorted("subscriber", 1);

        System.out.println("-- streaming bodies: future, then cancel");
        var h = c.sendAsync(get("/head"), BodyHandlers.ofInputStream());
        var response = h.get(3, TimeUnit.SECONDS);
        System.out.println("done " + h.isDone() + " cancel " + h.cancel(true)); seen("stream", 0);
        System.out.println("read " + response.body().read() + " " + response.body().read()); seen("stream", 0);

        var exec = Executors.newSingleThreadExecutor(r -> { Thread x = new Thread(r, "mine"); x.setDaemon(true); return x; });
        System.out.println("-- blocking in a dependent");
        var one = builder().executor(exec).build();
        // The second request always needs a connection of its own.
        System.out.println(state(one.sendAsync(get("/last"), BodyHandlers.ofString()).thenApply(r -> {
            try { return one.send(get("/a"), BodyHandlers.ofString()).body(); } catch (Exception e) { return chain(e); } })));
        // Else its connection ends whenever a collection finds the client.
        one.close();
        System.out.println("-- close waits");
        var w = builder().build();
        var slow = w.sendAsync(get("/hop0"), BodyHandlers.ofString());
        w.close();
        System.out.println("closed " + w.isTerminated() + " " + state(slow));
        var u = builder().build();
        var never = u.sendAsync(get("/silent"), BodyHandlers.ofString());
        await(() -> has("/silent")); u.shutdownNow();
        System.out.println("shutdownNow " + state(never) + " " + u.awaitTermination(Duration.ofSeconds(1)));
        System.out.println("same " + state(c.sendAsync(HttpRequest.newBuilder(uri("/same")).header("Host", "h.test").build(), BodyHandlers.ofString()))); seen("same", 4);
        long began = System.nanoTime();
        System.out.println("to silent " + state(c.sendAsync(HttpRequest.newBuilder(uri("/tosilent")).timeout(Duration.ofMillis(3000)).build(), BodyHandlers.ofString())));
        // The redirect takes 0.6 s of the first request's time, and the second has all of its own.
        System.out.println("after both " + (System.nanoTime() - began >= 3_500_000_000L)); seen("silent", 1);
        var s = c.sendAsync(get("/silent"), BodyHandlers.ofString()); await(() -> has("/silent"));
        System.out.println("redirect client cancel " + s.cancel(true) + " " + ofCancel(s)); seen("cancel", 1);
        var g2 = c.sendAsync(get("/silent"), BodyHandlers.ofString()).thenApply(x -> 1).thenApply(x -> 2); await(() -> has("/silent"));
        System.out.println("grandchild " + g2.cancel(true) + " " + ofCancel(g2)); seen("cancel", 1);
        var m = c.sendAsync(get("/silent"), BodyHandlers.ofString()).minimalCompletionStage().toCompletableFuture(); await(() -> has("/silent"));
        System.out.println("minimal " + m.cancel(true) + " " + state(m)); seen("minimal", 0);

        System.out.println("-- cancel while the request goes out");
        for (boolean expect : new boolean[] {false, true}) {
            var subscribed = new CountDownLatch(1);
            var publisher = new HttpRequest.BodyPublisher() {
                public long contentLength() { return 5; }
                public void subscribe(Flow.Subscriber<? super ByteBuffer> s) {
                    s.onSubscribe(new Flow.Subscription() {
                        public void request(long n) { }
                        public void cancel() { note(SEEN, "subscription cancelled"); }
                    });
                    subscribed.countDown();
                }
            };
            var f2 = builder().build().sendAsync(HttpRequest.newBuilder(uri("/silent")).expectContinue(expect).POST(publisher).build(), BodyHandlers.ofString());
            await(() -> has("/silent"));
            if (!expect) {
                subscribed.await(30, TimeUnit.SECONDS);
            }
            System.out.println("expect " + expect + " " + f2.cancel(true) + " " + ofCancel(f2));
            // Without an expectation the publisher has been subscribed to.
            if (!expect) {
                await(() -> has("subscription"));
            }
            sorted("upload", 1);
        }

        System.out.println("-- cancel at once");
        for (int i = 0; i < 20; i++) {
            var f3 = c.sendAsync(get("/silent"), BodyHandlers.ofString());
            if (!f3.cancel(true) || !f3.isDone() || !f3.isCompletedExceptionally()) {
                System.out.println("not cancelled " + i);
            }
        }
        Thread.sleep(500);
        SEEN.clear();
        System.out.println("after them " + state(c.sendAsync(get("/a"), BodyHandlers.ofString())));
        SEEN.clear();

        System.out.println("-- a body read late, or never");
        var late = new ArrayList<InputStream>();
        for (int i = 0; i < 20; i++) {
            late.add(c.sendAsync(get("/large"), BodyHandlers.ofInputStream()).get(3, TimeUnit.SECONDS).body());
        }
        Thread.sleep(600);
        System.out.println("read late " + late.get(0).readAllBytes().length + " " + late.get(7).readAllBytes().length);
        late.get(1).close();
        Thread.sleep(300);
        System.out.println("read after others " + late.get(19).readAllBytes().length);
        var again = late.get(2);
        System.out.println("piecewise " + again.readNBytes(100).length);
        Thread.sleep(400);
        System.out.println("piecewise " + again.readAllBytes().length);
        SEEN.clear();
        c.shutdownNow();
        System.out.println("terminated with unread bodies " + c.awaitTermination(Duration.ofSeconds(3)));

        System.out.println("-- push promises, which HTTP/1.1 never brings");
        var promises = new ConcurrentHashMap<HttpRequest, CompletableFuture<HttpResponse<String>>>();
        var handler = HttpResponse.PushPromiseHandler.of(r -> BodyHandlers.ofString(), promises);
        System.out.println("never called " + state(builder().build().sendAsync(get("/a"), BodyHandlers.ofString(), handler)) + " " + promises.size());
        SEEN.clear();
        for (String push : new String[] {"/p", "http://localhost:" + port + "/p", "http://127.0.0.1:1/p"}) {
            HttpRequest promised = HttpRequest.newBuilder(uri("/a").resolve(push)).build();
            int[] accepted = {0};
            handler.applyPushPromise(get("/a"), promised, chosen -> { accepted[0]++; return new CompletableFuture<>(); });
            System.out.println("accepted " + accepted[0] + " held " + promises.size());
        }
    }
}
