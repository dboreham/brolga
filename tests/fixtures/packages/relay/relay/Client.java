package relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;

/** Runs one group of scenarios against a relay, prints what comes back, and stops the relay. */
public final class Client {
    private static int port;

    final Socket socket = new Socket();
    final InputStream in;
    PrintStream out = System.out;
    /** Whether the answers still to come are to HEAD requests, which have a head only. */
    boolean headOnly;

    Client() throws IOException {
        this(0);
    }

    Client(int receiveBuffer) throws IOException {
        if (receiveBuffer > 0) {
            socket.setReceiveBufferSize(receiveBuffer);
        }
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 30_000);
        socket.setSoTimeout(60_000);
        socket.setTcpNoDelay(true);
        in = socket.getInputStream();
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        port = Integer.parseInt(args[0]);
        try {
            switch (args[1]) {
                case "requests" -> requests();
                case "upstream" -> upstream();
                case "absent" -> absent();
                case "idle" -> idle();
                case "leaving" -> leaving();
                case "unread" -> unread();
                case "trickle" -> trickling();
                case "limit" -> limit();
                case "once" -> one("once", get("/items?min=9"), 200, "{\"count\":");
                case "table" -> Walk.table();
                case "small-table" -> Walk.smallTable();
                case "silent" -> Walk.silent();
                case "deaf" -> Walk.deaf();
                case "few" -> many(20);
                case "many" -> many(100);
                case "early" -> early();
                case "slow" -> slow(false);
                case "slow-beside" -> slow(true);
                case "stuck" -> stuck();
                case "stuck-beside" -> held();
                case "crowd" -> Crowd.run(port, Path.of(args[2]),
                        Integer.parseInt(args[3]), Integer.parseInt(args[4]),
                        Boolean.parseBoolean(args[5]));
                case "signal" -> {
                    signal(false);
                    return;
                }
                case "signal-beside" -> {
                    signal(true);
                    return;
                }
                case "drain" -> {
                    drain();
                    return;
                }
                default -> throw new IllegalArgumentException(args[1]);
            }
            quit();
        } catch (IOException | InterruptedException | RuntimeException failed) {
            // A relay left running would hide the failure behind its own time limit.
            try {
                quit();
            } catch (IOException also) {
                failed.addSuppressed(also);
            }
            throw failed;
        }
    }

    private static void quit() throws IOException {
        Client last = new Client();
        last.send("POST /quit HTTP/1.1\r\nContent-Length: 0\r\n\r\n");
        last.reply("quit", 200, "OK");
    }

    private static String post(String body) {
        return "POST /echo HTTP/1.1\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
    }

    private interface Script {
        void run(Client client, int number) throws IOException;
    }

    /**
     * Connects {@code count} clients, then runs {@code script} on a thread for each, and prints
     * what they received in the order of their numbers. Fails if any thread does.
     */
    private static void together(int count, Script script)
            throws IOException, InterruptedException {
        ByteArrayOutputStream[] printed = new ByteArrayOutputStream[count];
        Client[] clients = new Client[count];
        for (int i = 0; i < count; i++) {
            clients[i] = new Client(0);
            printed[i] = new ByteArrayOutputStream();
            clients[i].out = new PrintStream(printed[i], false, StandardCharsets.UTF_8);
        }
        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] threads = new Thread[count];
        for (int i = 0; i < count; i++) {
            int number = i;
            threads[i] = Thread.ofPlatform().start(() -> {
                try (Socket socket = clients[number].socket) {
                    go.await();
                    script.run(clients[number], number);
                } catch (Throwable failed) {
                    failure.compareAndSet(null, failed);
                }
                clients[number].out.flush();
            });
        }
        go.countDown();
        for (int i = 0; i < count; i++) {
            threads[i].join();
            System.out.print(printed[i].toString(StandardCharsets.UTF_8));
        }
        if (failure.get() != null) {
            throw new IOException("a client failed", failure.get());
        }
    }

    private static void many(int clients) throws IOException, InterruptedException {
        together(clients, (client, i) -> {
            client.send(get("/items?min=" + i % 10));
            client.reply(i + " filtered", 200, "{\"count\":");
            client.send(post("body of client " + i));
            client.reply(i + " echo", 200, "body of client " + i);
            client.send(get("/items?tag=odd&min=" + i % 7) + post("behind " + i));
            client.reply(i + " first of two", 200, "{\"count\":");
            client.reply(i + " second of two", 200, "behind " + i);
        });
    }

    /**
     * Clients that leave at different points, as planned, among others that stay and are answered
     * in full.
     */
    private static void early() throws IOException, InterruptedException {
        together(60, (client, i) -> {
            switch (i % 6) {
                case 0 -> client.send("GET /items HTTP/1.1\r\nHo");
                case 1 -> client.send(get("/pieces"));
                case 2 -> {
                    client.send(get("/big"));
                    client.take(i + " took");
                    client.socket.setSoLinger(true, 0);
                }
                case 3 -> {
                    client.send(get("/items?min=" + i % 10));
                    client.socket.shutdownOutput();
                    client.reply(i + " half closed", 200, "{\"count\":");
                    client.rest(i + " half closed");
                }
                case 4 -> client.socket.setSoLinger(true, 0);
                default -> {
                    client.send(get("/items?min=" + i % 10));
                    client.reply(i + " stayed", 200, "{\"count\":");
                }
            }
        });
        Client after = new Client();
        after.send(get("/items?min=9"));
        after.reply("after they left", 200, "{\"count\":1,");
        after.socket.close();
    }

    /**
     * One client sends a byte at a time. With {@code beside}, the others are answered while its
     * request is half sent, which takes a relay that serves them at once.
     */
    private static void slow(boolean beside) throws IOException, InterruptedException {
        Client slow = new Client();
        String request = post("sent a byte at a time");
        int half = request.length() / 2;
        slow.trickle(request.substring(0, half));
        Client[] others = new Client[10];
        for (int i = 0; i < others.length; i++) {
            others[i] = new Client();
            others[i].send(get("/items?min=" + i));
            if (beside) {
                others[i].reply("beside " + i, 200, "{\"count\":");
                others[i].socket.close();
            }
        }
        slow.trickle(request.substring(half));
        slow.reply("slow", 200, "sent a byte at a time");
        slow.socket.close();
        for (int i = 0; !beside && i < others.length; i++) {
            others[i].reply("after " + i, 200, "{\"count\":");
            others[i].socket.close();
        }
    }

    private void trickle(String text) throws IOException, InterruptedException {
        for (int i = 0; i < text.length(); i++) {
            send(text.substring(i, i + 1));
            Thread.sleep(3);
        }
    }

    /** Requests made behind one whose upstream never answers are answered after it. */
    private static void stuck() throws IOException {
        Client stuck = new Client();
        stuck.send(get("/never"));
        Client[] others = new Client[5];
        for (int i = 0; i < others.length; i++) {
            others[i] = new Client();
            others[i].send(get("/items?min=" + i));
        }
        stuck.reply("stuck", 504, "Gateway Timeout");
        stuck.socket.close();
        for (int i = 0; i < others.length; i++) {
            others[i].reply("behind " + i, 200, "{\"count\":");
            others[i].socket.close();
        }
    }

    /** Requests are answered while upstream holds another's answer back, until it is released. */
    private static void held() throws IOException {
        Client held = new Client();
        held.send(get("/held"));
        one("arrived", get("/arrived"), 200, "one is held");
        for (int i = 0; i < 5; i++) {
            one("beside " + i, get("/items?min=" + i), 200, "{\"count\":");
        }
        one("release", get("/release"), 200, "releasing");
        held.reply("held", 200, "released");
        held.socket.close();
    }

    /**
     * A client that does not read a large answer does not keep the relay from others, and its
     * connection is given up: what it reads once the write's time is past is cut short.
     */
    private static void unread() throws IOException, InterruptedException {
        Client silent = new Client(4096);
        silent.send(get("/big"));
        one("beside an unread answer", get("/items?min=9"), 200, "{\"count\":");
        // Past the relay's time for a write, which is its idle limit of 1 s.
        Thread.sleep(3000);
        byte[] some = new byte[65536];
        long read = 0;
        try {
            int got;
            while ((got = silent.in.read(some)) >= 0) {
                read += got;
            }
        } catch (SocketException reset) {
            // Also an end.
        }
        silent.socket.close();
        if (read >= 16 << 20) {
            throw new IOException("the whole answer came: the relay waited for the client");
        }
        System.out.println("the unread answer was cut short");
    }

    /**
     * Peers that send a byte at a time, each within the limit for one read, are given up when the
     * limit for the whole is past: a request's head and body, what is read off after a refusal, and
     * upstream's reply.
     */
    private static void trickling() throws IOException, InterruptedException {
        Client head = new Client();
        head.trickleUntilAnswered("GET /items HTTP/1.1\r\nX: " + "a".repeat(60));
        head.reply("a head", 408, "Request Timeout");
        head.socket.close();
        for (String[] body : new String[][] {
            {"a body", "Content-Length: 100\r\n\r\n"},
            {"chunks", "Transfer-Encoding: chunked\r\n\r\n64\r\n"},
            {"a trailer", "Transfer-Encoding: chunked\r\n\r\n0\r\nX: "}
        }) {
            Client client = new Client();
            client.send("POST /echo HTTP/1.1\r\n" + body[1]);
            client.trickleUntilAnswered("a".repeat(60));
            client.reply(body[0], 408, "Request Timeout");
            client.socket.close();
        }
        Client drained = new Client();
        drained.send("GARBAGE\r\n\r\n");
        drained.reply("refused", 400, "Bad Request");
        drained.rest("refused");
        drained = new Client();
        drained.send("GARBAGE\r\n\r\n");
        drained.reply("drained", 400, "Bad Request");
        drained.sendUntilClosed();
        for (String path : new String[] {"/trickle-head", "/trickle-body"}) {
            one(path, get(path), 504, "Gateway Timeout");
        }
        one("after them", get("/items?min=9"), 200, "{\"count\":");
    }

    /** Sends {@code text} a byte every 100 ms until an answer is there. */
    private void trickleUntilAnswered(String text) throws IOException, InterruptedException {
        for (int i = 0; i < text.length(); i++) {
            if (in.available() > 0) {
                return;
            }
            send(text.substring(i, i + 1));
            Thread.sleep(100);
        }
        throw new IOException("no answer to a request sent a byte at a time");
    }

    private void sendUntilClosed() throws IOException, InterruptedException {
        for (int i = 0; i < 60; i++) {
            try {
                send("a");
            } catch (SocketException closed) {
                System.out.println("drained: closed");
                socket.close();
                return;
            }
            Thread.sleep(100);
        }
        throw new IOException("the relay still reads what follows a refusal");
    }

    /** A relay of two connections serves a third once one of them ends. */
    private static void limit() throws IOException {
        Client first = new Client();
        Client second = new Client();
        for (Client client : new Client[] {first, second}) {
            client.send(get("/items?min=9"));
            client.reply("one of two", 200, "{\"count\":");
        }
        Client third = new Client();
        third.send(get("/items?min=9"));
        third.socket.setSoTimeout(1000);
        try {
            third.in.read();
            throw new IOException("a third connection was served beside two");
        } catch (SocketTimeoutException waits) {
            System.out.println("the third waits");
        }
        third.socket.setSoTimeout(60_000);
        first.socket.close();
        third.reply("the third", 200, "{\"count\":");
        second.socket.close();
        third.socket.close();
    }

    /** Prints what becomes of a connection the relay's end takes with it. */
    private void cut(String label) {
        try {
            System.out.println(label + " rest: " + shown(in.readAllBytes()));
        } catch (IOException ended) {
            System.out.println(label + ": " + ended.getClass().getName());
        }
    }

    private void awaitSignal() {
        System.out.println("signal now");
        System.out.flush();
    }

    /**
     * A request in progress, one half sent and an idle connection when the stop signal comes, which
     * the harness sends once upstream has the first. With {@code beside}, the relay has served the
     * other two by then; without, they wait for it.
     */
    private static void signal(boolean beside) throws IOException {
        Client busy = new Client();
        busy.send(get("/never"));
        Client half = new Client();
        half.send(get("/items?min=9") + "GET /items HT");
        Client idle = new Client();
        idle.send(get("/items?min=8"));
        if (beside) {
            half.reply("half", 200, "{\"count\":");
            idle.reply("idle", 200, "{\"count\":");
        }
        busy.awaitSignal();
        busy.cut("busy");
        half.cut("half");
        idle.cut("idle");
    }

    /** As {@link #signal}, for a relay that lets its connections end before it stops. */
    private static void drain() throws IOException, InterruptedException {
        Client half = new Client();
        half.send(get("/items?min=9") + "GET /items?min=9 HT");
        half.reply("before the signal", 200, "{\"count\":");
        Client busy = new Client();
        busy.send(get("/never"));
        busy.awaitSignal();
        busy.reply("in progress", 504, "Gateway Timeout");
        awaitRefusal();
        half.send("TP/1.1\r\nConnection: close\r\n\r\n");
        half.reply("finished after the signal", 200, "{\"count\":");
        half.rest("finished after the signal");
        busy.socket.close();
    }

    /** Waits until the relay takes no more connections. */
    private static void awaitRefusal() throws IOException, InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (System.nanoTime() < deadline) {
            try {
                new Client().socket.close();
            } catch (ConnectException refused) {
                System.out.println("refused");
                return;
            }
            Thread.sleep(5);
        }
        throw new IOException("the relay still accepts");
    }

    static String get(String target) {
        return "GET " + target + " HTTP/1.1\r\nHost: relay\r\n\r\n";
    }

    /** Sends each character as one byte. */
    void send(String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    static String shown(byte[] bytes) {
        if (bytes.length > 4000) {
            CRC32 crc = new CRC32();
            crc.update(bytes);
            return bytes.length + " bytes, crc " + crc.getValue();
        }
        return new String(bytes, StandardCharsets.UTF_8).replace("\r", "\\r").replace("\n", "\\n");
    }

    /**
     * Prints one whole answer, which has to have this status and a body that starts so. The stream
     * ending before the answer does is a failure. 204 and 304 have no body. Returns the head.
     */
    String reply(String label, int status, String start) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString("ISO-8859-1").endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) {
                throw new IOException(label + ": end after " + shown(head.toByteArray()));
            }
            head.write(b);
        }
        String text = head.toString("ISO-8859-1");
        int length = 0;
        if (status != 204 && status != 304) {
            int from = text.indexOf("Content-Length: ") + 16;
            length = Integer.parseInt(text.substring(from, text.indexOf('\r', from)));
        }
        byte[] body = headOnly ? new byte[0] : in.readNBytes(length);
        out.println(label + ": " + shown(head.toByteArray()) + shown(body));
        if (!headOnly && body.length != length) {
            throw new IOException(label + ": end after " + body.length + " bytes of " + length);
        }
        if (!text.startsWith("HTTP/1.1 " + status + " ")
                || !new String(body, StandardCharsets.UTF_8).startsWith(start)) {
            throw new IOException(label + ": not the answer to this request");
        }
        return text;
    }

    /** Prints the first 100 bytes of an answer that is then left. */
    private void take(String label) throws IOException {
        byte[] start = in.readNBytes(100);
        if (start.length != 100) {
            throw new IOException(label + ": end after " + start.length + " bytes");
        }
        out.println(label + " " + shown(start));
    }

    /** Prints everything up to the end of the stream and closes. */
    void rest(String label) throws IOException {
        out.println(label + " rest: " + shown(in.readAllBytes()));
        socket.close();
    }

    static void one(String label, String request, int status, String body) throws IOException {
        Client client = new Client();
        client.send(request);
        client.reply(label, status, body);
        client.socket.close();
    }

    private static void refused(String label, String request, int status) throws IOException {
        Client client = new Client();
        client.send(request);
        client.reply(label, status, "");
        client.rest(label);
    }

    private static void requests() throws IOException, InterruptedException {
        Client kept = new Client();
        kept.send(get("/items"));
        kept.reply("items", 200, "{\"count\":");
        kept.send(get("/items?min=4&tag=odd"));
        kept.reply("filtered on the same connection", 200, "{\"count\":");
        kept.send(get("/items?tag=none&min=1e9"));
        kept.reply("nothing left", 200, "{\"count\":");
        kept.send(get("/items?min=x"));
        kept.reply("bad parameter", 400, "Bad Request");
        kept.send(get("/elsewhere"));
        kept.reply("not found", 404, "no such thing");
        kept.send(get("/items") + get("/items?min=8"));
        kept.reply("first of two in one packet", 200, "{\"count\":");
        kept.reply("second of two in one packet", 200, "{\"count\":");
        String slow = "POST /echo HTTP/1.1\r\nContent-Type: a/b\r\nContent-Length: 5\r\n\r\nhello";
        for (int i = 0; i < slow.length(); i++) {
            kept.send(slow.substring(i, i + 1));
            Thread.sleep(2);
        }
        kept.reply("a byte at a time", 200, "hello");
        kept.send("POST /echo HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "4\r\nchun\r\n3\r\nked\r\n0\r\n\r\n" + get("/items?min=9"));
        kept.reply("chunked request", 200, "chunked");
        kept.reply("request behind a chunked one", 200, "{\"count\":");
        kept.send("GET /echo HTTP/1.1\r\nContent-Length: 3\r\n\r\nabc" + get("/items?min=9"));
        kept.reply("get with a body", 200, "abc");
        kept.reply("request behind it", 200, "{\"count\":1,");
        kept.send("DELETE /items HTTP/1.1\r\n\r\n");
        kept.reply("unsupported method", 501, "Not Implemented");
        kept.send("GET /items?min=9 HTTP/1.1\r\nConnection: close\r\n\r\n");
        kept.reply("close asked", 200, "{\"count\":");
        kept.rest("close asked");

        refused("HTTP/1.0", "GET /items?min=9 HTTP/1.0\r\n\r\n", 200);
        refused("no request line", "GARBAGE\r\n\r\n", 400);
        refused("empty head", "\r\n\r\n", 400);
        refused("bare line feed", "GET / HTTP/1.1\n\n", 400);
        refused("other version", "GET / HTTP/2.0\r\n\r\n", 400);
        refused("bad header", "GET / HTTP/1.1\r\nno colon\r\n\r\n", 400);
        refused("bad length", "POST /echo HTTP/1.1\r\nContent-Length: -1\r\n\r\n", 400);
        refused("two lengths",
                "POST /echo HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\nab", 400);
        refused("length and chunked",
                "POST /echo HTTP/1.1\r\nContent-Length: 1\r\nTransfer-Encoding: chunked\r\n\r\n", 400);
        refused("other coding", "POST /echo HTTP/1.1\r\nTransfer-Encoding: gzip\r\n\r\n", 501);
        refused("bad chunk", "POST /echo HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n", 400);
        refused("head too large", "GET / HTTP/1.1\r\nX: " + "x".repeat(20000) + "\r\n\r\n", 431);
        refused("body too large", "POST /echo HTTP/1.1\r\nContent-Length: 2000000\r\n\r\n"
                + "y".repeat(100_000), 413);
        refused("chunks too large",
                "POST /echo HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n200000\r\n", 413);

        Client leaver = new Client();
        leaver.send("GET /items HTTP/1.1\r\nHo");
        leaver.socket.close();
        one("after a client left mid request", get("/items?min=9"), 200, "{\"count\":");
    }

    private static void upstream() throws IOException {
        Client kept = new Client();
        for (String path : new String[] {
            "/chunked", "/pieces", "/never", "/items", "/short", "/items", "/drop", "/items",
            "/closing", "/items", "/until-close", "/items", "/bad", "/garbage", "/items"
        }) {
            kept.send(get(path));
            int status = switch (path) {
                case "/never" -> 504;
                case "/short", "/drop", "/bad", "/garbage" -> 502;
                default -> 200;
            };
            kept.reply(path, status, "");
        }
        // A request that is not repeatable is not sent again when the kept connection has closed.
        kept.send(get("/closing"));
        kept.reply("closing again", 200, "then closed");
        kept.send("POST /echo HTTP/1.1\r\nContent-Length: 2\r\n\r\nhi");
        kept.reply("post on a stale connection", 502, "Bad Gateway");
        kept.send("POST /echo HTTP/1.1\r\nContent-Length: 2\r\n\r\nhi");
        kept.reply("post on a new one", 200, "hi");
        kept.socket.close();
        one("a second client on the kept upstream", get("/items?min=9"), 200, "{\"count\":");
    }

    private static void absent() throws IOException {
        Client kept = new Client();
        kept.send(get("/items"));
        kept.reply("no upstream", 502, "Bad Gateway");
        kept.send("POST /echo HTTP/1.1\r\nContent-Length: 2\r\n\r\nhi");
        kept.reply("still none", 502, "Bad Gateway");
        kept.socket.close();
    }

    private static void idle() throws IOException {
        Client silent = new Client();
        silent.send(get("/items?min=9"));
        silent.reply("then silent", 200, "{\"count\":");
        silent.rest("idle");
        refused("half a request", "GET /items HT", 408);
    }

    private static void leaving() throws IOException {
        Client big = new Client(4096);
        big.send(get("/big"));
        big.take("took");
        big.socket.setSoLinger(true, 0);
        big.socket.close();
        one("after a reset mid answer", get("/items?min=9"), 200, "{\"count\":");

        Client early = new Client();
        early.send(get("/pieces"));
        early.socket.close();
        one("after a client left before its answer", get("/items?min=9"), 200, "{\"count\":");

        Client half = new Client();
        half.send(get("/pieces"));
        half.socket.shutdownOutput();
        half.reply("half closed", 200, "{\"count\":");
        half.rest("half closed");

        Client whole = new Client();
        whole.send(get("/big"));
        whole.reply("the whole big answer", 200, "0123456789abcdef");
        whole.socket.close();
    }
}
