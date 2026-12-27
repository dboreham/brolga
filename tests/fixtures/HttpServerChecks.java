import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandlers;
import com.sun.net.httpserver.HttpPrincipal;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.Request;

/**
 * What the package's documentation says to refuse: every mutator of read-only headers and of
 * their views, and every documented null check. Without an argument it prints what the JVM also
 * does; with {@code strict}, what the documentation asks for and the JVM does not do.
 */
public class HttpServerChecks {
    interface Call {
        void run() throws Exception;
    }

    static boolean strict;

    /** Prints what {@code call} did, in the mode that compares it. */
    static void check(boolean jvmAgrees, String label, Call call) {
        if (jvmAgrees == strict) {
            return;
        }
        String result = "returned";
        try {
            call.run();
        } catch (Exception e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(label + ": " + result);
    }

    static final List<String> NINE = List.of("9");

    /**
     * Every mutator, on headers that hold {@code a: 1} or nothing. The JVM returns from some calls
     * that would change nothing.
     */
    static void readOnly(String kind, Headers h) {
        boolean has = !h.isEmpty();
        String k = kind + " ";
        check(true, k + "put present", () -> h.put("a", NINE));
        check(true, k + "put absent", () -> h.put("z", NINE));
        check(true, k + "add", () -> h.add("a", "9"));
        check(true, k + "set", () -> h.set("a", "9"));
        check(true, k + "remove present", () -> h.remove("a"));
        check(true, k + "remove absent", () -> h.remove("z"));
        check(has, k + "remove pair match", () -> h.remove("A", List.of("1")));
        check(false, k + "remove pair other", () -> h.remove("a", NINE));
        check(false, k + "remove pair absent", () -> h.remove("z", NINE));
        check(true, k + "putAll empty", () -> h.putAll(Map.of()));
        check(true, k + "putAll", () -> h.putAll(Map.of("a", NINE)));
        check(true, k + "clear", h::clear);
        check(!has, k + "putIfAbsent present", () -> h.putIfAbsent("A", NINE));
        check(true, k + "putIfAbsent absent", () -> h.putIfAbsent("z", NINE));
        check(true, k + "replace present", () -> h.replace("A", NINE));
        check(true, k + "replace absent", () -> h.replace("z", NINE));
        check(true, k + "replace three match", () -> h.replace("A", List.of("1"), NINE));
        check(true, k + "replace three other", () -> h.replace("A", NINE, NINE));
        check(true, k + "replace three absent", () -> h.replace("z", NINE, NINE));
        check(true, k + "replaceAll", () -> h.replaceAll((n, v) -> v));
        check(has, k + "compute present", () -> h.compute("A", (n, v) -> v));
        check(false, k + "compute absent to null", () -> h.compute("z", (n, v) -> null));
        check(!has, k + "computeIfAbsent present", () -> h.computeIfAbsent("A", n -> NINE));
        check(false, k + "computeIfAbsent to null", () -> h.computeIfAbsent("z", n -> null));
        check(has, k + "computeIfPresent present", () -> h.computeIfPresent("A", (n, v) -> v));
        check(false, k + "computeIfPresent absent", () -> h.computeIfPresent("z", (n, v) -> v));
        check(true, k + "merge present", () -> h.merge("A", NINE, (x, y) -> x));
        check(true, k + "merge absent", () -> h.merge("z", NINE, (x, y) -> x));
        check(true, k + "keys remove absent", () -> h.keySet().remove("z"));
        check(true, k + "keys removeIf none", () -> h.keySet().removeIf(x -> false));
        check(true, k + "keys removeAll none", () -> h.keySet().removeAll(List.of()));
        check(true, k + "keys retainAll all",
                () -> h.keySet().retainAll(new ArrayList<>(h.keySet())));
        check(true, k + "keys clear", () -> h.keySet().clear());
        check(true, k + "keys add", () -> h.keySet().add("z"));
        check(true, k + "keys addAll empty", () -> h.keySet().addAll(List.of()));
        check(true, k + "values remove absent", () -> h.values().remove(NINE));
        check(true, k + "values removeIf none", () -> h.values().removeIf(x -> false));
        check(true, k + "values removeAll none", () -> h.values().removeAll(List.of()));
        check(true, k + "values clear", () -> h.values().clear());
        check(true, k + "entries removeIf none", () -> h.entrySet().removeIf(x -> false));
        check(true, k + "entries clear", () -> h.entrySet().clear());
        check(true, k + "entries remove absent",
                () -> h.entrySet().remove(Map.entry("z", NINE)));
        if (!has) {
            return;
        }
        check(true, k + "entry setValue", () -> h.entrySet().iterator().next().setValue(NINE));
        check(true, k + "iterator remove", () -> {
            var keys = h.keySet().iterator();
            keys.next();
            keys.remove();
        });
        lists(k + "list", h.get("a"));
        lists(k + "values list", h.values().iterator().next());
        lists(k + "entry list", h.entrySet().iterator().next().getValue());
        lists(k + "getOrDefault list", h.getOrDefault("a", null));
        check(true, k + "forEach list", () -> h.forEach((n, v) -> v.add("9")));
        check(true, k + "unchanged", () -> {
            if (!List.of("1").equals(h.get("a"))) {
                throw new IllegalStateException();
            }
        });
    }

    static void lists(String k, List<String> list) {
        check(true, k + " add", () -> list.add("9"));
        check(true, k + " removeIf none", () -> list.removeIf(x -> false));
        check(true, k + " clear", list::clear);
        check(true, k + " set", () -> list.set(0, "9"));
        check(true, k + " addAll empty", () -> list.addAll(List.of()));
        check(true, k + " sort", () -> list.sort(null));
        check(true, k + " replaceAll", () -> list.replaceAll(x -> x));
    }

    static Request request() {
        return new Request() {
            public URI getRequestURI() {
                return URI.create("/");
            }

            public String getRequestMethod() {
                return "GET";
            }

            public Headers getRequestHeaders() {
                return Headers.of("a", "1");
            }
        };
    }

    /** Headers reject null keys and values in every method. */
    static void nullHeaders() {
        Headers h = new Headers();
        h.add("a", "1");
        List<String> bad = Arrays.asList((String) null);
        check(true, "containsKey", () -> h.containsKey(null));
        check(true, "containsValue", () -> h.containsValue(null));
        check(true, "get", () -> h.get(null));
        check(true, "getFirst", () -> h.getFirst(null));
        check(true, "getOrDefault", () -> h.getOrDefault(null, NINE));
        check(true, "put key", () -> h.put(null, NINE));
        check(true, "put value", () -> h.put("a", null));
        check(true, "put element", () -> h.put("a", bad));
        check(true, "add key", () -> h.add(null, "1"));
        check(true, "add value", () -> h.add("a", null));
        check(true, "set key", () -> h.set(null, "1"));
        check(true, "set value", () -> h.set("a", null));
        check(true, "remove", () -> h.remove(null));
        check(true, "remove pair key", () -> h.remove(null, NINE));
        check(false, "remove pair value", () -> h.remove("a", null));
        check(true, "putAll map", () -> h.putAll(null));
        check(true, "putAll key", () -> h.putAll(Collections.singletonMap(null, NINE)));
        check(true, "putAll value", () -> h.putAll(Collections.singletonMap("a", null)));
        check(true, "putAll element", () -> h.putAll(Map.of("a", bad)));
        check(true, "putIfAbsent key", () -> h.putIfAbsent(null, NINE));
        check(true, "putIfAbsent value", () -> h.putIfAbsent("q", null));
        check(true, "replace key", () -> h.replace(null, NINE));
        check(true, "replace value", () -> h.replace("a", null));
        check(true, "replace three key", () -> h.replace(null, NINE, NINE));
        check(true, "replaceAll", () -> h.replaceAll(null));
        check(true, "compute key", () -> h.compute(null, (n, v) -> v));
        check(true, "compute function", () -> h.compute("a", null));
        check(true, "computeIfAbsent key", () -> h.computeIfAbsent(null, n -> NINE));
        check(true, "computeIfAbsent function", () -> h.computeIfAbsent("a", null));
        check(true, "computeIfPresent key", () -> h.computeIfPresent(null, (n, v) -> v));
        check(true, "computeIfPresent function", () -> h.computeIfPresent("a", null));
        check(true, "merge key", () -> h.merge(null, NINE, (x, y) -> x));
        check(true, "merge value", () -> h.merge("a", null, (x, y) -> x));
        check(true, "merge function", () -> h.merge("a", NINE, null));
        check(true, "forEach", () -> h.forEach(null));
        check(true, "constructor", () -> new Headers(null));
        check(true, "constructor key",
                () -> new Headers(Collections.singletonMap(null, List.of())));
        check(true, "constructor value",
                () -> new Headers(Collections.singletonMap("a", null)));
        check(true, "constructor element", () -> new Headers(Map.of("a", bad)));
        check(true, "of array", () -> Headers.of((String[]) null));
        check(true, "of element", () -> Headers.of("a", null));
        check(true, "of map", () -> Headers.of((Map<String, List<String>>) null));
        check(true, "of map key", () -> Headers.of(Collections.singletonMap(null, List.of())));
        check(true, "of map value", () -> Headers.of(Collections.singletonMap("a", null)));
        check(true, "of map element", () -> Headers.of(Map.of("a", bad)));
    }

    static void nulls() throws IOException {
        check(true, "basic realm", () -> authenticator(null));
        check(true, "basic realm with charset", () -> new BasicAuthenticator(null,
                StandardCharsets.UTF_8) {
            public boolean checkCredentials(String u, String p) {
                return true;
            }
        });
        check(true, "basic charset", () -> new BasicAuthenticator("r", null) {
            public boolean checkCredentials(String u, String p) {
                return true;
            }
        });

        Filter.Chain empty = new Filter.Chain(List.of(), e -> System.out.print("handled "));
        HttpExchange some = new Nothing();
        check(false, "chain", () -> empty.doFilter(null));
        check(false, "chain with a filter", () -> new Filter.Chain(
                List.of(Filter.beforeHandler("d", e -> System.out.print("ran "))), e -> {})
                .doFilter(null));
        check(false, "before exchange", () -> Filter
                .beforeHandler("d", e -> System.out.print("ran ")).doFilter(null, empty));
        check(false, "after exchange", () -> Filter
                .afterHandler("d", e -> System.out.print("ran ")).doFilter(null, empty));
        check(false, "adapt exchange", () -> Filter.adaptRequest("d", r -> {
            System.out.print("ran ");
            return r;
        }).doFilter(null, empty));
        check(true, "before chain",
                () -> Filter.beforeHandler("d", e -> {}).doFilter(some, null));
        check(true, "after chain", () -> Filter.afterHandler("d", e -> {}).doFilter(some, null));
        check(true, "adapt chain", () -> Filter.adaptRequest("d", r -> r).doFilter(some, null));
        check(true, "before description", () -> Filter.beforeHandler(null, e -> {}));
        check(true, "before operation", () -> Filter.beforeHandler("d", null));
        check(true, "after description", () -> Filter.afterHandler(null, e -> {}));
        check(true, "after operation", () -> Filter.afterHandler("d", null));
        check(true, "adapt description", () -> Filter.adaptRequest(null, r -> r));
        check(true, "adapt operator", () -> Filter.adaptRequest("d", null));

        check(true, "handleOrElse test", () -> HttpHandlers.handleOrElse(null, e -> {}, e -> {}));
        check(true, "handleOrElse handler",
                () -> HttpHandlers.handleOrElse(r -> true, null, e -> {}));
        check(true, "handleOrElse fallback",
                () -> HttpHandlers.handleOrElse(r -> true, e -> {}, null));
        check(false, "handleOrElse exchange", () -> HttpHandlers.handleOrElse(r -> true,
                e -> System.out.print("handled "), e -> {}).handle(null));
        check(true, "handler of exchange",
                () -> HttpHandlers.of(200, Headers.of(), "").handle(null));
        check(true, "handler of headers", () -> HttpHandlers.of(200, null, ""));
        check(true, "handler of body", () -> HttpHandlers.of(200, Headers.of(), null));

        check(true, "principal name", () -> new HttpPrincipal(null, "r"));
        check(true, "principal realm", () -> new HttpPrincipal("u", null));

        check(true, "Request.with name", () -> request().with(null, NINE));
        check(true, "Request.with values", () -> request().with("b", null));
        check(true, "Request.with element", () -> request().with("b", Arrays.asList((String) null)));
        check(false, "Request.with element, name present",
                () -> request().with("a", Arrays.asList((String) null)));

        HttpServer server = HttpServer.create();
        HttpContext context = server.createContext("/c");
        check(true, "create path", () -> HttpServer.create(null, 0, null, e -> {}));
        check(true, "create handler", () -> HttpServer.create(null, 0, "/", null));
        check(true, "create filters",
                () -> HttpServer.create(null, 0, "/", e -> {}, (Filter[]) null));
        check(true, "create filter",
                () -> HttpServer.create(null, 0, "/", e -> {}, new Filter[] {null}));
        check(true, "bind", () -> server.bind(null, 0));
        check(true, "context path", () -> server.createContext(null, e -> {}));
        check(true, "context handler", () -> server.createContext("/h", null));
        check(true, "context without handler", () -> server.createContext(null));
        check(true, "remove path", () -> server.removeContext((String) null));
        check(false, "remove context", () -> server.removeContext((HttpContext) null));
        check(true, "set handler", () -> context.setHandler(null));
        server.stop(0);
    }

    static void authenticator(String realm) {
        new BasicAuthenticator(realm) {
            public boolean checkCredentials(String u, String p) {
                return true;
            }
        };
    }

    /** The null checks of an exchange's own methods, inside a request. */
    static void exchange() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", e -> {
            check(true, "get attribute", () -> e.getAttribute(null));
            check(true, "set attribute", () -> e.setAttribute(null, "v"));
            check(true, "set null attribute value", () -> e.setAttribute("n", null));
            check(true, "set null streams", () -> e.setStreams(null, null));
            readOnly("request", e.getRequestHeaders());
            e.sendResponseHeaders(204, -1);
            e.close();
        });
        server.start();
        try (var socket = new java.net.Socket("127.0.0.1", server.getAddress().getPort())) {
            socket.getOutputStream().write(
                    "GET / HTTP/1.1\r\nHost: x\r\na: 1\r\nConnection: close\r\n\r\n".getBytes());
            socket.getInputStream().readAllBytes();
        }
        server.stop(0);
    }

    /** An exchange that does nothing, for calls that only have to be given one. */
    static final class Nothing extends HttpExchange {
        public Headers getRequestHeaders() {
            return new Headers();
        }

        public Headers getResponseHeaders() {
            return new Headers();
        }

        public URI getRequestURI() {
            return URI.create("/");
        }

        public String getRequestMethod() {
            return "GET";
        }

        public HttpContext getHttpContext() {
            return null;
        }

        public void close() {}

        public InputStream getRequestBody() {
            return null;
        }

        public OutputStream getResponseBody() {
            return null;
        }

        public void sendResponseHeaders(int code, long length) {}

        public InetSocketAddress getRemoteAddress() {
            return null;
        }

        public int getResponseCode() {
            return 0;
        }

        public InetSocketAddress getLocalAddress() {
            return null;
        }

        public String getProtocol() {
            return "HTTP/1.1";
        }

        public Object getAttribute(String name) {
            return null;
        }

        public void setAttribute(String name, Object value) {}

        public void setStreams(InputStream in, OutputStream out) {}

        public HttpPrincipal getPrincipal() {
            return null;
        }
    }

    public static void main(String[] args) throws IOException {
        strict = args.length > 0;
        readOnly("of nothing", Headers.of());
        readOnly("of pairs", Headers.of("a", "1"));
        readOnly("of map", Headers.of(Map.of("a", List.of("1"))));
        readOnly("with", request().with("b", List.of("2")).getRequestHeaders());
        nullHeaders();
        nulls();
        exchange();
    }
}
