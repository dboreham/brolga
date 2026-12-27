package relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The table of what a relay accepts and refuses. Accepted requests are every method with every body
 * form and every way the connection then ends. Each reason to refuse a request, and each way an
 * upstream reply ends, has one case. Every control character and blank is put into every part of a
 * request and of a reply.
 *
 * <p>Each case has a connection of its own and sends everything it has to say at once, so that the
 * cases of a batch can all be under way together. The cases that wait for the relay's idle limit
 * are {@link #silent}'s, for a relay with a short one; {@link #table}'s relay has a long one, so
 * that nothing there depends on how fast the client is.
 */
final class Walk {
    private static final String ITEM = "{\"count\":1,";
    private static final String CHUNKED = "Transfer-Encoding: chunked\r\n\r\n";
    private static final String ECHO = "POST /echo HTTP/1.1\r\n";

    /** A request's headers and body, and the body they stand for. */
    private record Form(String name, String rest, String body) {}

    private static final Form[] FORMS = {
        new Form("no body", "\r\n", ""),
        new Form("length 0", "Content-Length: 0\r\n\r\n", ""),
        new Form("length 3", "Content-Length: 3\r\n\r\nabc", "abc"),
        new Form("no chunks", CHUNKED + "0\r\n\r\n", ""),
        new Form("chunks", CHUNKED + "2\r\nab\r\n1\r\nc\r\n0\r\n\r\n", "abc"),
        new Form("extension and trailer", CHUNKED + "3;n=1\r\nabc\r\n0\r\nX-T: t\r\n\r\n", "abc"),
    };

    /** A request the relay refuses, and whether the connection is kept after the answer. */
    private record Refusal(String reason, String request, int status, boolean kept) {}

    private static final Refusal[] REFUSALS = {
        new Refusal("method", "PUT /echo HTTP/1.1\r\nContent-Length: 1\r\n\r\na", 501, true),
        new Refusal("HEAD, answered without a body", "HEAD /echo HTTP/1.1\r\n\r\n", 501, true),
        new Refusal("parameter", "GET /items?min=x HTTP/1.1\r\n\r\n", 400, true),
        new Refusal("target", "OPTIONS * HTTP/1.1\r\n\r\n", 400, false),
        new Refusal("request line", "GARBAGE\r\n\r\n", 400, false),
        new Refusal("line end", "GET / HTTP/1.1\n\n", 400, false),
        new Refusal("version", "GET / HTTP/2.0\r\n\r\n", 400, false),
        new Refusal("chunked in HTTP/1.0",
                "POST /echo HTTP/1.0\r\n" + CHUNKED + "0\r\n\r\n", 400, false),
        new Refusal("fragment", "GET /items#a HTTP/1.1\r\n\r\n", 400, false),
        new Refusal("header", "GET / HTTP/1.1\r\nno colon\r\n\r\n", 400, false),
        new Refusal("length", ECHO + "Content-Length: -1\r\n\r\n", 400, false),
        new Refusal("two lengths", ECHO + "Content-Length: 1\r\nContent-Length: 2\r\n\r\n",
                400, false),
        new Refusal("length and chunked", ECHO + "Content-Length: 1\r\n" + CHUNKED, 400, false),
        new Refusal("coding", ECHO + "Transfer-Encoding: gzip\r\n\r\n", 501, false),
        new Refusal("repeated coding", ECHO + "Transfer-Encoding: gzip\r\n" + CHUNKED, 501, false),
        new Refusal("chunk", ECHO + CHUNKED + "zz\r\n", 400, false),
        new Refusal("head size", "GET / HTTP/1.1\r\nX: " + "x".repeat(20000) + "\r\n\r\n",
                431, false),
        new Refusal("body size", ECHO + "Content-Length: 2000000\r\n\r\n", 413, false),
        new Refusal("chunk size", ECHO + CHUNKED + "200000\r\n", 413, false),
    };

    // The relay sends no 100: a client that waits for one before its body runs out of time.
    private static final Refusal WAITING = new Refusal("waiting for 100",
            ECHO + "Expect: 100-continue\r\nContent-Length: 3\r\n\r\n", 408, false);

    /** Which characters a place takes. Every other one makes the message one to refuse. */
    private enum Takes {
        NOTHING, SPACE, BLANKS,
        /** Blanks, and bytes from 0x80 up (RFC 9110's obs-text). */
        TEXT
    }

    /** A place in a message, marked by {@code §}, and what may stand there. */
    private record Place(String name, String message, Takes takes) {
        boolean takes(char c) {
            return switch (takes) {
                case NOTHING -> false;
                case SPACE -> c == ' ';
                case BLANKS -> c == ' ' || c == '\t';
                case TEXT -> c == ' ' || c == '\t' || c >= 128;
            };
        }

        String with(char c) {
            return message.replace('§', c);
        }
    }

    /** Every control character and blank of ASCII, and some bytes above it. */
    private static char[] odd = odd();

    private static char[] odd() {
        StringBuilder all = new StringBuilder();
        for (char c = 0; c <= ' '; c++) {
            all.append(c);
        }
        return all.append("\u007f\u0080\u0085\u009f\u00a0").toString().toCharArray();
    }

    /** The places of a chunked body, which decodes to {@code abc}. */
    private static final Place[] CHUNK_PLACES = {
        chunk("before a size", "§3\r\nabc\r\n0\r\n\r\n", Takes.NOTHING),
        chunk("in a size", "0§3\r\nabc\r\n0\r\n\r\n", Takes.NOTHING),
        chunk("after a size", "3§\r\nabc\r\n0\r\n\r\n", Takes.NOTHING),
        chunk("after the last size", "3\r\nabc\r\n0§\r\n\r\n", Takes.NOTHING),
        extension("before ;", "3§;n=1", Takes.BLANKS),
        extension("after ;", "3;§n=1", Takes.BLANKS),
        extension("in a name", "3;n§m=1", Takes.NOTHING),
        extension("before =", "3;n§=1", Takes.BLANKS),
        extension("after =", "3;n=§1", Takes.BLANKS),
        extension("after a value", "3;n=1§", Takes.NOTHING),
        extension("in a quoted value", "3;n=\"a§b\"", Takes.TEXT),
        extension("escaped in a quoted value", "3;n=\"\\§\"", Takes.TEXT),
        chunk("after data", "3\r\nabc§\r\n0\r\n\r\n", Takes.NOTHING),
        chunk("in the data's line end", "3\r\nabc\r§\n0\r\n\r\n", Takes.NOTHING),
        trailer("before a trailer's name", "§X-T: t", Takes.NOTHING),
        trailer("in a trailer's name", "X§T: t", Takes.NOTHING),
        trailer("before a trailer's colon", "X-T§: t", Takes.NOTHING),
        trailer("before a trailer's value", "X-T:§t", Takes.TEXT),
        trailer("in a trailer's value", "X-T: t§u", Takes.TEXT),
        trailer("after a trailer's value", "X-T: t§", Takes.TEXT),
    };

    private static Place chunk(String name, String body, Takes takes) {
        return new Place(name, body, takes);
    }

    private static Place extension(String name, String size, Takes takes) {
        return new Place(name, size + "\r\nabc\r\n0\r\n\r\n", takes);
    }

    private static Place trailer(String name, String line, Takes takes) {
        return new Place(name, "3\r\nabc\r\n0\r\n" + line + "\r\n\r\n", takes);
    }

    private static final String LENGTH = "Content-Length: 3\r\n\r\nabc";

    private static Place line(String name, String line, Takes takes) {
        return new Place(name, line + "\r\n" + LENGTH, takes);
    }

    private static Place header(String name, String line, Takes takes) {
        return new Place(name, ECHO + line + "\r\n" + LENGTH, takes);
    }

    private static final Place[] REQUEST_PLACES = {
        line("before the method", "§POST /echo HTTP/1.1", Takes.NOTHING),
        line("in the method", "PO§ST /echo HTTP/1.1", Takes.NOTHING),
        line("after the method", "POST§ /echo HTTP/1.1", Takes.NOTHING),
        line("before the target", "POST §/echo HTTP/1.1", Takes.NOTHING),
        line("in the target", "POST /ec§ho HTTP/1.1", Takes.NOTHING),
        line("after the target", "POST /echo§ HTTP/1.1", Takes.NOTHING),
        line("before the version", "POST /echo §HTTP/1.1", Takes.NOTHING),
        line("in the version", "POST /echo HT§TP/1.1", Takes.NOTHING),
        line("after the version", "POST /echo HTTP/1.1§", Takes.NOTHING),
        header("before the first name", "§X-A: v", Takes.NOTHING),
        header("before a later name", "A: b\r\n§X-A: v", Takes.NOTHING),
        header("in a name", "X§A: v", Takes.NOTHING),
        header("before a colon", "X-A§: v", Takes.NOTHING),
        header("before a value", "X-A:§v", Takes.TEXT),
        header("in a value", "X-A: v§w", Takes.TEXT),
        header("after a value", "X-A: v§", Takes.TEXT),
        header("in the type, which goes upstream", "Content-Type: a/§b", Takes.TEXT),
    };

    private static final String OK = "HTTP/1.1 200 OK\r\n";

    private static Place status(String name, String line) {
        return status(name, line, Takes.NOTHING);
    }

    private static Place status(String name, String line, Takes takes) {
        return new Place(name, line + "\r\n" + LENGTH, takes);
    }

    private static Place field(String name, String line, Takes takes) {
        return new Place(name, OK + line + "\r\n" + LENGTH, takes);
    }

    private static final Place[] REPLY_PLACES = {
        status("before the version", "§HTTP/1.1 200 OK"),
        status("in the version", "HT§TP/1.1 200 OK"),
        status("after the version", "HTTP/1.1§ 200 OK"),
        status("before the status", "HTTP/1.1 §200 OK"),
        status("in the status", "HTTP/1.1 2§00 OK"),
        // A second space is the first character of the reason.
        status("after the status", "HTTP/1.1 200§ OK", Takes.SPACE),
        status("before the reason", "HTTP/1.1 200 §OK", Takes.TEXT),
        status("in the reason", "HTTP/1.1 200 O§K", Takes.TEXT),
        status("after the reason", "HTTP/1.1 200 OK§", Takes.TEXT),
        field("before a name", "§X-A: v", Takes.NOTHING),
        field("in a name", "X§A: v", Takes.NOTHING),
        field("before a colon", "X-A§: v", Takes.NOTHING),
        field("before a value", "X-A:§v", Takes.TEXT),
        field("in a value", "X-A: v§w", Takes.TEXT),
        field("after a value", "X-A: v§", Takes.TEXT),
        field("in the type, which goes to the client", "Content-Type: a/§b", Takes.TEXT),
        new Place("in an interim reply's value",
                "HTTP/1.1 100 Continue\r\nX-A: v§w\r\n\r\n" + OK + LENGTH, Takes.TEXT),
    };

    /** The values that decide how a message is read, in a request or a reply that starts so. */
    private static Place[] framingPlaces(String start) {
        String chunks = "\r\n\r\n3\r\nabc\r\n0\r\n\r\n";
        return new Place[] {
            new Place("before a length", start + "Content-Length:§3\r\n\r\nabc", Takes.BLANKS),
            new Place("in a length", start + "Content-Length: 0§3\r\n\r\nabc", Takes.NOTHING),
            new Place("after a length", start + "Content-Length: 3§\r\n\r\nabc", Takes.BLANKS),
            new Place("before a coding", start + "Transfer-Encoding:§chunked" + chunks,
                    Takes.BLANKS),
            new Place("in a coding", start + "Transfer-Encoding: chu§nked" + chunks,
                    Takes.NOTHING),
            new Place("after a coding", start + "Transfer-Encoding: chunked§" + chunks,
                    Takes.BLANKS),
        };
    }

    /** The reply upstream gives to {@code /odd?PLACE.CHARACTER}. */
    static String oddReply(String query) {
        int dot = query.indexOf('.');
        int place = Integer.parseInt(query.substring(0, dot));
        char c = (char) Integer.parseInt(query.substring(dot + 1));
        return replies().get(place).with(c);
    }

    private static List<Place> replies() {
        List<Place> all = new ArrayList<>(List.of(REPLY_PLACES));
        all.addAll(List.of(framingPlaces(OK)));
        for (Place place : CHUNK_PLACES) {
            all.add(new Place(place.name(), OK + CHUNKED + place.message(), place.takes()));
        }
        return all;
    }

    /** What a case reads once it has sent its request. */
    private interface Reading {
        void read(Client client) throws IOException;
    }

    /** With {@code halfClose}, the client's end of the stream follows the request at once. */
    private record Case(String request, boolean halfClose, Reading reading) {
        Case(String request, Reading reading) {
            this(request, false, reading);
        }
    }

    private static int batch = 200;

    /** Runs the cases a batch at a time and prints what each received, in their order. */
    private static void run(List<Case> cases) throws IOException, InterruptedException {
        for (int from = 0; from < cases.size(); from += batch) {
            List<Case> some = cases.subList(from, Math.min(from + batch, cases.size()));
            ByteArrayOutputStream[] printed = new ByteArrayOutputStream[some.size()];
            Thread[] threads = new Thread[some.size()];
            Throwable[] failed = new Throwable[some.size()];
            for (int i = 0; i < some.size(); i++) {
                int number = i;
                Case one = some.get(i);
                Client client = new Client();
                printed[i] = new ByteArrayOutputStream();
                client.out = new PrintStream(printed[i], true, StandardCharsets.UTF_8);
                client.send(one.request());
                if (one.halfClose()) {
                    client.socket.shutdownOutput();
                }
                threads[i] = Thread.ofVirtual().start(() -> {
                    try (client.socket) {
                        one.reading().read(client);
                    } catch (Throwable thrown) {
                        failed[number] = thrown;
                    }
                });
            }
            for (int i = 0; i < some.size(); i++) {
                threads[i].join();
                System.out.print(printed[i].toString(StandardCharsets.UTF_8));
                if (failed[i] != null) {
                    throw new IOException("a case failed", failed[i]);
                }
            }
        }
    }

    static void table() throws IOException, InterruptedException {
        List<Case> cases = new ArrayList<>();
        for (String end : new String[] {"close", "half close", "reset", "Connection: close"}) {
            accepted(cases, end);
        }
        for (Refusal refusal : REFUSALS) {
            refused(cases, refusal);
        }
        upstream(cases);
        requestCharacters(cases);
        replyCharacters(cases);
        System.out.println(cases.size() + " cases");
        run(cases);
    }

    /**
     * The table with one character of each kind, for macOS: it has 16,384 ports for connections, and
     * a queue of at most 128 that wait to be accepted.
     */
    static void smallTable() throws IOException, InterruptedException {
        batch = 100;
        odd = new char[] {0, '\t', '\n', ' ', 128};
        table();
    }

    static void silent() throws IOException, InterruptedException {
        List<Case> cases = new ArrayList<>();
        accepted(cases, "silence");
        refused(cases, WAITING);
        System.out.println(cases.size() + " cases");
        run(cases);
    }

    /**
     * Each request whole, and again with its last byte missing. A request before the cut one, in
     * the same packet, is answered first, so the relay has read what follows.
     */
    private static void accepted(List<Case> cases, String end) {
        String items = Client.get("/items?min=9");
        boolean asked = end.startsWith("Connection");
        boolean halfClose = end.equals("half close");
        for (String method : new String[] {"GET", "POST"}) {
            for (Form form : FORMS) {
                String request = method + " /echo HTTP/1.1\r\n"
                        + (asked ? end + "\r\n" : "") + form.rest();
                String label = method + ", " + form.name() + ", " + end;
                cases.add(new Case(request, halfClose, client -> {
                    client.reply(label, 200, form.body());
                    end(client, label, end);
                }));
                if (asked) {
                    continue;
                }
                String cut = label + ", cut short";
                cases.add(new Case(items + request.substring(0, request.length() - 1), halfClose,
                        client -> {
                            client.reply(cut, 200, ITEM);
                            if (end.equals("silence")) {
                                client.reply(cut + ", told", 408, "Request Timeout");
                            }
                            end(client, cut, end);
                        }));
            }
        }
    }

    private static void end(Client client, String label, String way) throws IOException {
        if (way.equals("reset")) {
            client.socket.setSoLinger(true, 0);
        } else if (!way.equals("close")) {
            nothingMore(client, label);
        }
    }

    private static void nothingMore(Client client, String label) throws IOException {
        if (client.in.read() >= 0) {
            throw new IOException(label + ": more than was asked for");
        }
        client.out.println(label + ": then the end");
    }

    private static void refused(List<Case> cases, Refusal refusal) {
        String next = refusal.kept() ? Client.get("/items?min=9") : "";
        cases.add(new Case(refusal.request() + next, client -> {
            client.headOnly = refusal.request().startsWith("HEAD");
            client.reply(refusal.reason(), refusal.status(), "");
            client.headOnly = false;
            if (refusal.kept()) {
                client.reply(refusal.reason() + ", next", 200, ITEM);
            } else {
                nothingMore(client, refusal.reason());
            }
        }));
    }

    /** Each kind of reply, and items asked for behind it. */
    private static void upstream(List<Case> cases) {
        for (String path : new String[] {
            "/items", "/chunked", "/pieces", "/until-close", "/old", "/empty", "/chunked-empty",
            "/none", "/unchanged", "/interim", "/extra", "/elsewhere", "/closing", "/both",
            "/bad-length", "/bad-chunk", "/too-large", "/garbage", "/drop", "/reset", "/cut-head",
            "/short", "/cut-chunk", "/cut-trailer", "/cut-reset", "/never", "/stall",
            "/no-reason", "/no-space", "/old-chunked"
        }) {
            // Whether the relay had read any of this reply before the reset is not fixed, and for
            // a GET on a kept connection that decides whether it asks again.
            String method = path.equals("/cut-reset") ? "POST" : "GET";
            String label = method + " " + path;
            int status = switch (path) {
                case "/none" -> 204;
                case "/unchanged" -> 304;
                case "/elsewhere" -> 404;
                case "/never", "/stall" -> 504;
                case "/both", "/bad-length", "/bad-chunk", "/too-large", "/garbage", "/drop",
                        "/reset", "/cut-head", "/short", "/cut-chunk", "/cut-trailer",
                        "/cut-reset", "/no-space", "/old-chunked" -> 502;
                default -> 200;
            };
            String request = method + " " + path + " HTTP/1.1\r\nContent-Length: 0\r\n\r\n";
            cases.add(new Case(request + Client.get("/items?min=9"), client -> {
                client.reply(label, status, "");
                client.reply(label + ", next", 200, ITEM);
            }));
        }
    }

    private static void requestCharacters(List<Case> cases) {
        for (Place place : REQUEST_PLACES) {
            for (char c : odd) {
                request(cases, place, c, place.takes(c) ? 200 : 400, false);
            }
        }
        for (Place place : framingPlaces(ECHO)) {
            boolean coding = place.name().endsWith("coding");
            for (char c : odd) {
                // A coding that is text, but not one the relay knows, is not implemented.
                boolean text = c == ' ' || c == '\t' || c >= 128;
                request(cases, place, c, place.takes(c) ? 200 : coding && text ? 501 : 400, false);
            }
        }
        for (Place place : new Place[] {
            header("before close", "Connection:§close", Takes.TEXT),
            header("after close", "Connection: close§", Takes.TEXT)
        }) {
            for (char c : odd) {
                // With a byte that is no blank it is another option, and the connection stays.
                request(cases, place, c, place.takes(c) ? 200 : 400, c == ' ' || c == '\t');
            }
        }
        for (Place place : CHUNK_PLACES) {
            Place whole = new Place(place.name(), ECHO + CHUNKED + place.message(), place.takes());
            for (char c : odd) {
                request(cases, whole, c, place.takes(c) ? 200 : 400, false);
            }
        }
    }

    private static void request(List<Case> cases, Place place, char c, int status,
            boolean closes) {
        String label = "request, " + place.name() + ", " + (int) c;
        cases.add(new Case(place.with(c), client -> {
            String head = client.reply(label, status, status == 200 ? "abc" : "");
            if (status != 200) {
                nothingMore(client, label);
            } else if (head.contains("Connection: close") != closes) {
                throw new IOException(label + ": close " + !closes);
            }
        }));
    }

    private static void replyCharacters(List<Case> cases) {
        List<Place> places = replies();
        for (int i = 0; i < places.size(); i++) {
            Place place = places.get(i);
            for (char c : odd) {
                String label = "reply, " + place.name() + ", " + (int) c;
                int status = place.takes(c) ? 200 : 502;
                cases.add(new Case(Client.get("/odd?" + i + "." + (int) c), client ->
                        client.reply(label, status, status == 200 ? "abc" : "")));
            }
        }
    }

    /** An upstream that takes the connection and reads nothing. */
    static void deaf() throws IOException {
        String body = "x".repeat(1 << 20);
        for (int i = 0; i < 2; i++) {
            Client.one("not read " + i,
                    ECHO + "Content-Length: " + body.length() + "\r\n\r\n" + body,
                    504, "Gateway Timeout");
        }
    }
}
