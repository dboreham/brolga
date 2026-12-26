import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A request handler of a small shop: one JSON request per line on standard input, one JSON answer per
 * line on standard output. It keeps a catalog, and the last orders of each customer.
 *
 * <p>Arguments, for checking the benchmark itself: {@code pause-at=N pause-ms=M} makes request N
 * (counted from 1) take M milliseconds longer. At end of input it writes to standard error
 * {@code live BYTES}, the heap in use after {@code System.gc()}, {@code customers N}, the number of
 * customers with a history, and {@code loop START END}, the clock at both ends of the request loop.
 */
public class RequestHandler {
    private static final int PRODUCTS = 2000;
    private static final int ORDERS_KEPT = 20;

    record Product(String sku, String name, String category, long cents) {
    }

    record Line(Product product, long quantity) {
    }

    record Order(long id, List<Line> lines, long total) {
    }

    private final Map<String, Product> catalog = new LinkedHashMap<>();
    private final Map<String, ArrayDeque<Order>> history = new HashMap<>();

    private RequestHandler() {
        String[] adjectives = {"red", "green", "small", "large", "plain", "heavy", "light", "folding"};
        String[] nouns = {"lamp", "chair", "kettle", "table", "rope", "crate", "clock", "bucket", "stove"};
        String[] categories = {"home", "garden", "kitchen", "tools"};
        for (int i = 0; i < PRODUCTS; i++) {
            String sku = "p" + i;
            String name = adjectives[i % adjectives.length] + " " + nouns[i % nouns.length] + " " + i;
            catalog.put(sku, new Product(sku, name, categories[i % categories.length], 99 + (i * 37L) % 5000));
        }
    }

    public static void main(String[] args) throws IOException {
        long pauseAt = 0;
        long pauseMillis = 0;
        for (String arg : args) {
            if (arg.startsWith("pause-at=")) {
                pauseAt = Long.parseLong(arg.substring("pause-at=".length()));
            } else if (arg.startsWith("pause-ms=")) {
                pauseMillis = Long.parseLong(arg.substring("pause-ms=".length()));
            }
        }
        RequestHandler handler = new RequestHandler();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        long count = 0;
        String line;
        long began = System.nanoTime();
        while ((line = in.readLine()) != null) {
            count++;
            if (count == pauseAt) {
                pause(pauseMillis);
            }
            System.out.println(handler.answer(line));
            System.out.flush();
        }
        long ended = System.nanoTime();
        Runtime runtime = Runtime.getRuntime();
        System.gc();
        System.err.println("live " + (runtime.totalMemory() - runtime.freeMemory()));
        // The handler's state stays reachable over the collection above.
        System.err.println("customers " + handler.history.size());
        System.err.println("loop " + began + " " + ended);
    }

    private static void pause(long millis) {
        long end = System.nanoTime() + millis * 1_000_000;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    private String answer(String line) {
        Map<String, Object> answer = new LinkedHashMap<>();
        try {
            Map<?, ?> request = (Map<?, ?>) new Parser(line).document();
            answer.put("id", request.get("id"));
            String op = (String) request.get("op");
            switch (op) {
                case "order" -> order(request, answer);
                case "history" -> history(request, answer);
                case "search" -> search(request, answer);
                default -> answer.put("error", "unknown op " + op);
            }
        } catch (IllegalArgumentException e) {
            answer.put("error", e.getMessage());
        }
        StringBuilder out = new StringBuilder();
        write(out, answer);
        return out.toString();
    }

    private void order(Map<?, ?> request, Map<String, Object> answer) {
        List<Line> lines = new ArrayList<>();
        long total = 0;
        for (Object item : (List<?>) request.get("items")) {
            Map<?, ?> fields = (Map<?, ?>) item;
            Product product = catalog.get((String) fields.get("sku"));
            if (product == null) {
                throw new IllegalArgumentException("no such product: " + fields.get("sku"));
            }
            long quantity = (Long) fields.get("qty");
            lines.add(new Line(product, quantity));
            total += product.cents() * quantity;
        }
        long discount = total > 10_000 ? total / 20 : 0;
        Order order = new Order((Long) request.get("id"), lines, total - discount);
        ArrayDeque<Order> orders =
                history.computeIfAbsent((String) request.get("customer"), k -> new ArrayDeque<>());
        orders.addLast(order);
        if (orders.size() > ORDERS_KEPT) {
            orders.removeFirst();
        }
        List<Object> described = new ArrayList<>();
        for (Line l : lines) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", l.product().name());
            row.put("qty", l.quantity());
            row.put("cents", l.product().cents() * l.quantity());
            described.add(row);
        }
        answer.put("lines", described);
        answer.put("discount", discount);
        answer.put("total", order.total());
        answer.put("note", request.get("note"));
    }

    private void history(Map<?, ?> request, Map<String, Object> answer) {
        ArrayDeque<Order> orders = history.get((String) request.get("customer"));
        List<Object> ids = new ArrayList<>();
        long spent = 0;
        if (orders != null) {
            for (Order order : orders) {
                ids.add(order.id());
                spent += order.total();
            }
        }
        answer.put("orders", ids);
        answer.put("spent", spent);
    }

    private void search(Map<?, ?> request, Map<String, Object> answer) {
        String text = (String) request.get("text");
        String category = (String) request.get("category");
        List<Object> found = new ArrayList<>();
        for (Product product : catalog.values()) {
            if (product.category().equals(category) && product.name().contains(text)) {
                found.add(product.sku());
                if (found.size() == 10) {
                    break;
                }
            }
        }
        answer.put("found", found);
    }

    private static void write(StringBuilder out, Object value) {
        if (value instanceof Map<?, ?> map) {
            out.append('{');
            String separator = "";
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.append(separator);
                quote(out, (String) entry.getKey());
                out.append(':');
                write(out, entry.getValue());
                separator = ",";
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                write(out, list.get(i));
            }
            out.append(']');
        } else if (value instanceof String text) {
            quote(out, text);
        } else {
            out.append(value);
        }
    }

    private static void quote(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c == '\n') {
                out.append("\\n");
            } else if (c < 0x20) {
                out.append("\\u00").append(c < 0x10 ? "0" : "1").append(Integer.toHexString(c & 0xf));
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }

    /** A recursive descent JSON parser. Objects become maps, arrays lists, whole numbers longs. */
    private static final class Parser {
        private final String text;
        private int at;

        Parser(String text) {
            this.text = text;
        }

        Object document() {
            Object value = value();
            if (next() != 0) {
                throw error("text after the value");
            }
            return value;
        }

        private IllegalArgumentException error(String what) {
            return new IllegalArgumentException(what + " at " + at);
        }

        /** The next character that is not white space, or 0 at the end. */
        private char next() {
            while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) {
                at++;
            }
            return at < text.length() ? text.charAt(at) : 0;
        }

        private void expect(char c) {
            if (next() != c) {
                throw error("expected " + c);
            }
            at++;
        }

        private boolean accept(char c) {
            if (next() != c) {
                return false;
            }
            at++;
            return true;
        }

        private Object value() {
            char c = next();
            if (c == '{') {
                return object();
            }
            if (c == '[') {
                return array();
            }
            if (c == '"') {
                return string();
            }
            if (c == '-' || (c >= '0' && c <= '9')) {
                return number();
            }
            if (text.startsWith("true", at)) {
                at += 4;
                return Boolean.TRUE;
            }
            if (text.startsWith("false", at)) {
                at += 5;
                return Boolean.FALSE;
            }
            if (text.startsWith("null", at)) {
                at += 4;
                return null;
            }
            throw error("expected a value");
        }

        private Map<String, Object> object() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            if (accept('}')) {
                return map;
            }
            do {
                String key = string();
                expect(':');
                map.put(key, value());
            } while (accept(','));
            expect('}');
            return map;
        }

        private List<Object> array() {
            expect('[');
            List<Object> list = new ArrayList<>();
            if (accept(']')) {
                return list;
            }
            do {
                list.add(value());
            } while (accept(','));
            expect(']');
            return list;
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (at < text.length()) {
                char c = text.charAt(at++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (at >= text.length()) {
                    break;
                }
                char escaped = text.charAt(at++);
                switch (escaped) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        if (at + 4 > text.length()) {
                            throw error("short escape");
                        }
                        out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                        at += 4;
                    }
                    default -> out.append(escaped);
                }
            }
            throw error("unterminated string");
        }

        private Object number() {
            int start = at;
            boolean whole = true;
            while (at < text.length() && "+-.eE0123456789".indexOf(text.charAt(at)) >= 0) {
                whole &= ".eE".indexOf(text.charAt(at)) < 0;
                at++;
            }
            String digits = text.substring(start, at);
            if (whole) {
                return Long.valueOf(digits);
            }
            return Double.valueOf(digits);
        }
    }
}
