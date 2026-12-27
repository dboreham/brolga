import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpHandlers;
import com.sun.net.httpserver.HttpPrincipal;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.Request;
import com.sun.net.httpserver.spi.HttpServerProvider;

/** The classes of the package on their own, and a server's states, threads and {@code stop}. */
public class HttpServerApi {
    interface Call {
        Object run() throws Exception;
    }

    static void p(String label, Call call) {
        try {
            System.out.println(label + " = " + call.run());
        } catch (IllegalArgumentException | IllegalStateException | IOException e) {
            System.out.println(label + " ! " + e.getClass().getName() + ": " + e.getMessage());
        } catch (Exception e) {
            System.out.println(label + " ! " + e.getClass().getName());
        }
    }

    static String shown(String text) {
        return text.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t").replace("\0", "\\0");
    }

    static void headers() {
        Headers h = new Headers();
        h.add("content-TYPE", "a");
        h.add("Content-Type", "b");
        h.set("x-foo_bar", "1");
        h.add("123abc", "2");
        h.add("", "e");
        p("headers", () -> h);
        p("keys", h::keySet);
        p("values", h::values);
        p("get", () -> h.get("CONTENT-type") + " " + h.getFirst("content-type") + " " + h.get("none"));
        p("contains", () -> h.containsKey("X-FOO_BAR") + " " + h.containsKey(1) + " "
                + h.keySet().contains("x-foo_bar"));
        p("get null", () -> h.get(null));
        p("get int", () -> h.get(1));
        p("contains null", () -> h.containsKey(null));
        p("value null", () -> h.containsValue(null));
        p("first null", () -> h.getFirst(null));
        p("add null name", () -> {
            h.add(null, "x");
            return 1;
        });
        p("add null value", () -> {
            h.add("k", null);
            return 1;
        });
        p("set null value", () -> {
            h.set("k", null);
            return 1;
        });
        p("put null list", () -> h.put("k", null));
        p("put null element", () -> h.put("k", Arrays.asList("a", null)));
        p("put empty", () -> h.put("empty", new ArrayList<>()));
        p("first of empty", () -> h.getFirst("empty"));
        p("remove", () -> h.remove("EMPTY") + " " + h.size() + " " + h.isEmpty());
        String[] values = {"a\r\nb", "a\nb", "a\rb", "a\r\n b", "a\r\n\tb", "a\n b", "a\r\n", "a\r",
                "a\n", "\r\nx", "a\0b", "a\u00ffb", "a\u0100b"};
        for (String value : values) {
            p("value " + shown(value), () -> {
                Headers x = new Headers();
                x.add("k", value);
                x.set("k", value);
                x.put("k", new ArrayList<>(List.of(value)));
                return "ok";
            });
        }
        for (String name : new String[] {"a\r\nb", "a\nb", "a b", "a:b", "", " a"}) {
            p("name " + shown(name), () -> {
                Headers x = new Headers();
                x.add(name, "v");
                return x.keySet();
            });
        }
        p("of", () -> Headers.of("a", "1", "A", "2", "b", "3"));
        p("of nothing", () -> Headers.of());
        p("of odd", () -> Headers.of("a"));
        p("of null", () -> Headers.of("a", null));
        p("of add", () -> {
            Headers.of("a", "1").add("a", "2");
            return 1;
        });
        p("of set", () -> {
            Headers.of("a", "1").set("a", "2");
            return 1;
        });
        p("of put", () -> Headers.of().put("a", List.of()));
        p("of remove", () -> Headers.of("a", "1").remove("a"));
        p("of clear", () -> {
            Headers.of().clear();
            return 1;
        });
        p("of putAll", () -> {
            Headers.of().putAll(Map.of());
            return 1;
        });
        p("of list add", () -> Headers.of("a", "1").get("a").add("2"));
        p("of key remove", () -> Headers.of("a", "1").keySet().remove("A"));
        p("of map", () -> Headers.of(Map.of("q", List.of("1"))));
        Map<String, List<String>> twice = new LinkedHashMap<>();
        twice.put("q", List.of("1"));
        twice.put("Q", List.of("2"));
        // Which of the two values stays differs from run to run on the JVM.
        p("of map twice", () -> Headers.of(twice).size());
        p("copy", () -> {
            Headers x = new Headers(Map.of("q", List.of("1")));
            x.add("q", "2");
            return x;
        });
        p("copy null", () -> new Headers(java.util.Collections.singletonMap("q", null)));
        p("equals", () -> {
            Headers a = Headers.of("a", "1");
            return a.equals(Headers.of("A", "1")) + " " + a.equals(Map.of("A", List.of("1"))) + " "
                    + a.equals(Map.of("a", List.of("1"))) + " " + Map.of("A", List.of("1")).equals(a)
                    + " " + a.hashCode() + " " + new HashMap<>(a).hashCode();
        });
        p("defaults", () -> {
            Headers x = new Headers();
            x.merge("a", List.of("1"), (old, add) -> add);
            x.putIfAbsent("A", List.of("2"));
            x.computeIfAbsent("b", k -> new ArrayList<>(List.of(k)));
            return x;
        });
    }

    static void small() {
        p("principal", () -> {
            HttpPrincipal a = new HttpPrincipal("u", "r");
            return a + " " + a.getName() + " " + a.getUsername() + " " + a.getRealm() + " "
                    + a.hashCode() + " " + a.equals(new HttpPrincipal("u", "r")) + " " + a.equals("r:u");
        });
        p("principal null", () -> new HttpPrincipal(null, "r"));
        for (String realm : new String[] {"ok", "", "a\"b", "a\\\"b", "a\\", "a\\\\", "a b", "a\nb",
                "a\tb", "a\u007fb", "\u00e9", "\u0101", "a\\bc"}) {
            p("realm " + shown(realm), () -> new BasicAuthenticator(realm) {
                public boolean checkCredentials(String u, String w) {
                    return true;
                }
            }.getRealm().length());
        }
        for (Charset charset : new Charset[] {StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1}) {
            p("challenge " + charset, () -> {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/", e -> {}).setAuthenticator(new BasicAuthenticator("r", charset) {
                    public boolean checkCredentials(String u, String w) {
                        return true;
                    }
                });
                server.start();
                String answer = fetch(server, "/");
                server.stop(0);
                return answer.substring(0, answer.indexOf("Date"));
            });
        }
        p("results", () -> new Authenticator.Retry(7).getResponseCode() + " "
                + new Authenticator.Failure(8).getResponseCode() + " "
                + new Authenticator.Success(null).getPrincipal());
        HttpHandler nothing = e -> {};
        p("of 99", () -> HttpHandlers.of(99, Headers.of(), ""));
        p("of 1000", () -> HttpHandlers.of(1000, Headers.of(), ""));
        p("of 100", () -> HttpHandlers.of(100, Headers.of(), "") != null);
        p("of no headers", () -> HttpHandlers.of(200, null, ""));
        p("of no body", () -> HttpHandlers.of(200, Headers.of(), null));
        p("or else null", () -> HttpHandlers.handleOrElse(null, nothing, nothing));
        p("before null", () -> Filter.beforeHandler(null, e -> {}));
        p("after null", () -> Filter.afterHandler("d", null));
        p("adapt null", () -> Filter.adaptRequest("d", null));
        p("descriptions", () -> Filter.beforeHandler("b", e -> {}).description()
                + Filter.afterHandler("a", e -> {}).description()
                + Filter.adaptRequest("r", r -> r).description());
        Request request = new Request() {
            public URI getRequestURI() {
                return URI.create("/u");
            }

            public String getRequestMethod() {
                return "GET";
            }

            public Headers getRequestHeaders() {
                return Headers.of("a", "1");
            }
        };
        p("with", () -> request.with("b", List.of("2")).getRequestHeaders());
        p("with present", () -> request.with("A", List.of("2")).getRequestHeaders());
        p("with keeps", () -> {
            Request made = request.with("b", List.of("2"));
            return made.getRequestMethod() + " " + made.getRequestURI();
        });
        p("with null", () -> request.with(null, List.of()));
        p("with fixed", () -> {
            request.with("b", List.of("2")).getRequestHeaders().add("c", "d");
            return 1;
        });
    }

    static String fetch(HttpServer server, String path) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.getAddress().getPort())) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream()
                    .write(("GET " + path + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n").getBytes());
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    static String body(String answer) {
        return answer.substring(answer.indexOf("\r\n\r\n") + 4);
    }

    static void states() throws IOException {
        HttpServer s = HttpServer.create();
        p("unbound", () -> s.getAddress() + " " + s.getExecutor());
        p("start unbound", () -> {
            s.start();
            return 1;
        });
        p("bind null", () -> {
            s.bind(null, 0);
            return 1;
        });
        p("context null path", () -> s.createContext((String) null));
        p("context null handler", () -> s.createContext("/a", null));
        for (String path : new String[] {"", "a", "/", "/", "/a b", "http://x/", "//", "/a?x", "/\u00e9"}) {
            p("context '" + path + "'", () -> s.createContext(path).getPath());
        }
        p("remove missing", () -> {
            s.removeContext("/zzz");
            return 1;
        });
        p("remove null path", () -> {
            s.removeContext((String) null);
            return 1;
        });
        HttpContext c = s.createContext("/c");
        p("handler", c::getHandler);
        p("set null handler", () -> {
            c.setHandler(null);
            return 1;
        });
        HttpHandler nothing = e -> {};
        p("set handler", () -> {
            c.setHandler(nothing);
            return c.getHandler() == nothing;
        });
        p("set handler again", () -> {
            c.setHandler(nothing);
            return 1;
        });
        p("server", () -> c.getServer() == s);
        p("attributes", () -> {
            c.getAttributes().put("a", "b");
            return c.getAttributes();
        });
        p("authenticator", () -> c.setAuthenticator(null) + " " + c.getAuthenticator());
        p("remove", () -> {
            s.removeContext(c);
            return 1;
        });
        p("remove again", () -> {
            s.removeContext(c);
            return 1;
        });
        p("remove by path", () -> {
            s.removeContext("//");
            return 1;
        });
        p("bind", () -> {
            s.bind(new InetSocketAddress("127.0.0.1", 0), 0);
            return s.getAddress().getAddress();
        });
        p("bind again", () -> {
            s.bind(new InetSocketAddress("127.0.0.1", 0), 0);
            return 1;
        });
        p("address in use", () -> HttpServer.create(s.getAddress(), 0));
        p("unresolved", () -> HttpServer.create(InetSocketAddress.createUnresolved("x", 1), 0));
        p("stop negative", () -> {
            s.stop(-1);
            return 1;
        });
        p("start", () -> {
            s.start();
            return 1;
        });
        p("start again", () -> {
            s.start();
            return 1;
        });
        p("executor after start", () -> {
            s.setExecutor(null);
            return 1;
        });
        p("stop", () -> {
            s.stop(3);
            s.stop(0);
            return 1;
        });
        p("start stopped", () -> {
            s.start();
            return 1;
        });
        p("executor stopped", () -> {
            s.setExecutor(null);
            return 1;
        });
        p("context stopped", () -> s.createContext("/q").getPath());
        p("address stopped", () -> s.getAddress() != null);
        p("create null", () -> HttpServer.create(null, 0).getAddress());
        p("create with null path", () -> HttpServer.create(null, 0, null, nothing));
        p("create with null handler", () -> HttpServer.create(null, 0, "/", null));
        p("create with null filter", () -> HttpServer.create(null, 0, "/", nothing, new Filter[] {null}));
        p("create with bad path", () -> HttpServer.create(null, 0, "x", nothing));
        p("create with context", () -> {
            HttpServer t = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 5, "/hi",
                    HttpHandlers.of(200, Headers.of(), "hi"), Filter.beforeHandler("f",
                            e -> System.out.println("  filtered")));
            t.start();
            String answer = body(fetch(t, "/hi"));
            t.stop(0);
            return answer;
        });
        for (String host : new String[] {null, "127.0.0.1", "::1", "0.0.0.0"}) {
            p("address of " + host, () -> {
                InetSocketAddress at = host == null ? new InetSocketAddress(0)
                        : new InetSocketAddress(host, 0);
                HttpServer t = HttpServer.create(at, -1);
                String shown = t.getAddress().getAddress().toString();
                t.stop(0);
                return shown;
            });
        }
        p("provider", () -> HttpServerProvider.provider() == HttpServerProvider.provider());
    }

    static void threads() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpHandler who = e -> {
            Thread t = Thread.currentThread();
            String text = t.getName() + " virtual=" + t.isVirtual() + " daemon=" + t.isDaemon()
                    + " remote=" + e.getRemoteAddress().getAddress() + " local="
                    + e.getLocalAddress().getAddress() + " "
                    + (e.getLocalAddress().getPort() == s.getAddress().getPort())
                    + " code=" + e.getResponseCode() + " principal=" + e.getPrincipal();
            try {
                e.getRequestHeaders().add("a", "b");
            } catch (UnsupportedOperationException fixed) {
                text += " fixed";
            }
            e.getHttpContext().getAttributes().put("context", "c");
            text += " " + e.getAttribute("context") + e.getAttribute("none");
            e.setAttribute("context", "mine");
            text += " " + e.getAttribute("context") + e.getHttpContext().getAttributes();
            e.setAttribute("context", null);
            text += e.getAttribute("context");
            e.sendResponseHeaders(200, 0);
            text += " code=" + e.getResponseCode();
            e.getResponseBody().write(text.getBytes());
            e.close();
        };
        s.createContext("/who", who);
        s.start();
        System.out.println(body(fetch(s, "/who")));
        s.stop(0);

        AtomicInteger executed = new AtomicInteger();
        var pool = Executors.newSingleThreadExecutor(r -> new Thread(r, "worker"));
        HttpServer t = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        t.setExecutor(task -> {
            executed.incrementAndGet();
            pool.execute(task);
        });
        t.createContext("/who", e -> {
            byte[] name = Thread.currentThread().getName().getBytes();
            e.sendResponseHeaders(200, name.length);
            e.getResponseBody().write(name);
            e.close();
        });
        t.createContext("/later", e -> new Thread(() -> {
            try {
                e.sendResponseHeaders(200, 5);
                e.getResponseBody().write("later".getBytes());
                e.close();
            } catch (IOException failed) {
                System.out.println(failed);
            }
        }).start());
        t.start();
        System.out.println(body(fetch(t, "/who")));
        System.out.println(body(fetch(t, "/later")));
        System.out.println("tasks " + executed.get());
        t.stop(0);
        pool.shutdown();

        HttpServer refusing = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        refusing.setExecutor(task -> {
            throw new java.util.concurrent.RejectedExecutionException();
        });
        refusing.createContext("/", who);
        refusing.start();
        p("rejected answers nothing", () -> {
            try {
                return fetch(refusing, "/").isEmpty();
            } catch (IOException reset) {
                return true;
            }
        });
        refusing.stop(0);
    }

    /**
     * Any program may take a port once it is closed, so a connection that gets through says
     * little. One of five is refused unless stopped servers keep listening.
     */
    static String connectAfterStop() throws IOException {
        IOException refused = null;
        for (int i = 0; i < 5 && refused == null; i++) {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.start();
            int port = s.getAddress().getPort();
            s.stop(0);
            try {
                new Socket("127.0.0.1", port).close();
            } catch (IOException failed) {
                refused = failed;
            }
        }
        if (refused != null) {
            throw refused;
        }
        return "connected";
    }

    /** {@code stop} waits for the exchange under way, or gives it up after the delay. */
    static void stopping() throws Exception {
        for (int delay : new int[] {0, 20}) {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch finished = new CountDownLatch(1);
            s.createContext("/slow", e -> {
                entered.countDown();
                try {
                    if (delay == 0) {
                        release.await();
                    } else {
                        Thread.sleep(300);
                    }
                } catch (InterruptedException ignored) {
                    System.out.println("interrupted");
                }
                try {
                    e.sendResponseHeaders(200, 2);
                    e.getResponseBody().write("ok".getBytes());
                    e.close();
                } catch (IOException gone) {
                    // The JDK drops the bytes instead; the client gets nothing either way.
                }
                finished.countDown();
            });
            s.start();
            int port = s.getAddress().getPort();
            Socket socket = new Socket("127.0.0.1", port);
            socket.getOutputStream().write("GET /slow HTTP/1.1\r\nHost: x\r\n\r\n".getBytes());
            entered.await();
            long before = System.nanoTime();
            s.stop(delay);
            long seconds = (System.nanoTime() - before) / 1_000_000_000L;
            System.out.println("stop(" + delay + ") was quick " + (seconds < 10));
            release.countDown();
            finished.await();
            String answer = new String(socket.getInputStream().readAllBytes());
            System.out.println("the client got " + (answer.isEmpty() ? "nothing" : body(answer)));
            socket.close();
        }
        p("connect after stop", HttpServerApi::connectAfterStop);
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch said = new CountDownLatch(1);
        s.createContext("/stop", e -> {
            e.sendResponseHeaders(200, 2);
            e.getResponseBody().write("ok".getBytes());
            e.close();
            s.stop(0);
            System.out.println("stopped from a handler");
            said.countDown();
        });
        s.start();
        String answer = body(fetch(s, "/stop"));
        said.await();
        System.out.println(answer);
    }

    public static void main(String[] args) throws Exception {
        headers();
        small();
        states();
        threads();
        stopping();
        System.out.println("end of main");
    }
}
