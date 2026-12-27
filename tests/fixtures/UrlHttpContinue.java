import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/**
 * How long a body waits for {@code 100 Continue} and what ends the wait, and the framing fields
 * that are accepted on answers without a body.
 */
public class UrlHttpContinue {
    static final String OK = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
    static final String REFUSAL = "HTTP/1.1 417 No\r\nContent-Length: 0\r\n\r\n";

    /**
     * What the server does: after the request's head it sends {@code first}, after {@code delay}
     * milliseconds. It closes then, or else reads on, and answers a whole body with {@code last}.
     */
    record Script(String name, int delay, String first, boolean close, String last) { }

    static final class Server {
        final ServerSocket listener;
        final CountDownLatch over = new CountDownLatch(1);
        volatile String saw = "no body";

        Server(Script script) throws IOException {
            listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            var thread = new Thread(() -> serve(script));
            thread.setDaemon(true);
            thread.start();
        }

        void serve(Script script) {
            try (var socket = listener.accept()) {
                var in = socket.getInputStream();
                var head = head(in);
                Thread.sleep(script.delay);
                var out = socket.getOutputStream();
                out.write(script.first.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                if (script.close) {
                    return;
                }
                var body = new StringBuilder();
                for (int c; (c = in.read()) >= 0;) {
                    body.append((char) c);
                    var text = body.toString();
                    if (head.contains("Content-Length") ? text.equals("hello") : text.endsWith("0\r\n\r\n")) {
                        saw = "the body";
                        out.write(script.last.getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                }
                saw += ", then the end";
            } catch (IOException | InterruptedException ended) {
                saw += ", then an error";
            } finally {
                over.countDown();
            }
        }

        URL url() throws IOException {
            return URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/").toURL();
        }
    }

    static String head(InputStream in) throws IOException {
        var head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            int c = in.read();
            if (c < 0) {
                throw new EOFException();
            }
            head.append((char) c);
        }
        return head.toString();
    }

    interface Call {
        Object get() throws Exception;
    }

    static String say(Call call) {
        try {
            return String.valueOf(call.get());
        } catch (Exception e) {
            return e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }

    static void post(Script script, String mode, int timeout) throws Exception {
        var server = new Server(script);
        var c = (HttpURLConnection) server.url().openConnection();
        c.setDoOutput(true);
        c.setRequestProperty("Expect", "100-continue");
        c.setReadTimeout(timeout);
        switch (mode) {
            case "fixed" -> c.setFixedLengthStreamingMode(5);
            case "chunked" -> c.setChunkedStreamingMode(64);
            default -> { }
        }
        var out = new OutputStream[1];
        long from = System.nanoTime();
        var stream = say(() -> {
            out[0] = c.getOutputStream();
            return "open";
        });
        long millis = (System.nanoTime() - from) / 1_000_000;
        var waited = millis < 4000 ? "soon" : millis < 7500 ? "after about five seconds" : "late";
        var line = script.name + ", " + mode + ", " + timeout + ": " + stream + " " + waited;
        if (out[0] != null) {
            line += " | write " + say(() -> {
                out[0].write("hello".getBytes());
                out[0].close();
                return "done";
            });
        }
        var code = say(c::getResponseCode);
        line += " | code " + code + " | again " + say(c::getResponseCode);
        if (code.equals("417")) {
            line += " | error " + c.getErrorStream();
        }
        c.disconnect();
        server.over.await(10, TimeUnit.SECONDS);
        System.out.println(line.replaceAll("127\\.0\\.0\\.1:\\d+", "H") + " | server got " + server.saw);
    }

    /** Sends one answer to every request, and says on which connection each came. */
    static String serveAll(String answer, StringBuffer log) throws IOException {
        var listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        var accepting = new Thread(() -> {
            try {
                for (int n = 1;; n++) {
                    var socket = listener.accept();
                    int number = n;
                    var one = new Thread(() -> {
                        try (socket) {
                            while (true) {
                                head(socket.getInputStream());
                                log.append(" c").append(number);
                                socket.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                            }
                        } catch (IOException ended) {
                        }
                    });
                    one.setDaemon(true);
                    one.start();
                }
            } catch (IOException ignored) {
            }
        });
        accepting.setDaemon(true);
        accepting.start();
        return "http://127.0.0.1:" + listener.getLocalPort() + "/";
    }

    static void framed(String status, String method, String fields) throws Exception {
        var log = new StringBuffer();
        var after = status.startsWith("1") ? OK : "";
        var url = serveAll("HTTP/1.1 " + status + "\r\n" + fields + "\r\n" + after, log);
        var line = new StringBuilder(method + " " + status + " " + fields.replace("\r\n", "; ") + "url");
        for (int i = 0; i < 2; i++) {
            line.append(' ').append(say(() -> {
                var c = (HttpURLConnection) URI.create(url).toURL().openConnection();
                c.setRequestMethod(method);
                return c.getResponseCode() + " [" + new String(c.getInputStream().readAllBytes()) + "]";
            }));
        }
        line.append(log).append(" | client");
        log.setLength(0);
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        for (int i = 0; i < 2; i++) {
            line.append(' ').append(say(() -> {
                var request = HttpRequest.newBuilder(URI.create(url))
                        .method(method, HttpRequest.BodyPublishers.noBody()).build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                return response.statusCode() + " [" + response.body() + "]";
            }));
        }
        System.out.println(line.append(log));
    }

    public static void main(String[] args) throws Exception {
        var silent = new Script("silence", 0, "", false, OK);
        var scripts = new Script[] {
            silent,
            new Script("part of an interim line", 0, "HTTP/1.1 100 Con", false, "tinue\r\n\r\n" + OK),
            new Script("an interim head without its end", 0, "HTTP/1.1 100 Continue\r\n", false, "\r\n" + OK),
            new Script("part of a final line", 0, "HTTP/1.1 41", false, ""),
            new Script("no answer", 0, "", false, ""),
            new Script("a late 100", 1500, "HTTP/1.1 100 Continue\r\n\r\n", false, OK),
            new Script("a late refusal", 1500, REFUSAL, false, ""),
            new Script("a 100 in time", 50, "HTTP/1.1 100 Continue\r\n\r\n", false, OK),
            new Script("a refusal", 0, REFUSAL, false, ""),
            new Script("a refusal with a body", 0, "HTTP/1.1 417 No\r\nContent-Length: 3\r\n\r\nwhy", false, ""),
            new Script("a success", 0, OK, false, ""),
            new Script("junk", 0, "junk\r\n\r\n", false, ""),
        };
        for (var script : scripts) {
            for (String mode : new String[] {"fixed", "chunked", "kept"}) {
                // A kept body does not wait, so what the server has had of it by an early answer
                // depends on timing.
                if (mode.equals("kept") && (script.name.startsWith("a refusal") || script.name.equals("a success")
                        || script.name.equals("junk"))) {
                    continue;
                }
                post(script, mode, 600);
            }
        }
        for (String mode : new String[] {"fixed", "chunked", "kept"}) {
            post(silent, mode, 0);
            post(silent, mode, 8000);
        }
        var closing = new Script[] {
            new Script("the end", 0, "", true, ""),
            new Script("part of a line and the end", 0, "HTTP/1.1 100 Con", true, ""),
            new Script("a 100 and the end", 0, "HTTP/1.1 100 Continue\r\n\r\n", true, ""),
            new Script("a 102 and the end", 0, "HTTP/1.1 102 Processing\r\n\r\n", true, ""),
        };
        for (var script : closing) {
            post(script, "fixed", 2000);
            // In chunks the end of the body is a second write, which may or may not fail once
            // the server has closed after letting the body start.
            if (!script.name.startsWith("part") && !script.name.startsWith("a 100")) {
                post(script, "chunked", 2000);
            }
        }
        for (String fields : new String[] {"Content-Length: 0\r\n", "Content-Length: 00\r\n",
                "Content-Length: 0\r\nContent-Length: 0\r\n"}) {
            framed("204 No Content", "GET", fields);
        }
        for (String fields : new String[] {"Content-Length: 5\r\n", "Transfer-Encoding: chunked\r\n"}) {
            framed("304 Not Modified", "GET", fields);
            framed("200 OK", "HEAD", fields);
            framed("100 Continue", "GET", fields);
        }
        System.exit(0);
    }
}
