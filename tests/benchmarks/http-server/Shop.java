import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/** A small shop: GET /orders/N looks 60 products up, filters and sorts them, and answers with JSON. */
public final class Shop {
    record Product(int id, String name, String shelf, int cents, int stock) {}

    record Line(Product product, int count, long total) {}

    private static final int PRODUCTS = 20_000;
    private static final Map<Integer, Product> CATALOGUE = new HashMap<>();

    public static void main(String[] args) throws IOException {
        for (int id = 0; id < PRODUCTS; id++) {
            CATALOGUE.put(id, new Product(id, "Product \"" + id + "\"", "shelf-" + id % 97,
                    100 + id * 7919 % 9_900, id * 31 % 11));
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])), 1024);
        server.createContext("/orders/", Shop::order);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        System.out.println("ready");
        System.out.flush();
    }

    private static void order(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            int number = Integer.parseInt(path.substring("/orders/".length()));
            byte[] body = json(number, lines(number)).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static List<Line> lines(int number) {
        List<Line> found = new ArrayList<>();
        long seed = number;
        for (int i = 0; i < 60; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            Product product = CATALOGUE.get((int) (seed >>> 33) % PRODUCTS);
            int count = (int) (seed >>> 60) + 1;
            found.add(new Line(product, count, (long) count * product.cents()));
        }
        return found.stream()
                .filter(line -> line.product().stock() > 0)
                .sorted(Comparator.comparingLong(Line::total).reversed().thenComparingInt(line -> line.product().id()))
                .limit(20)
                .toList();
    }

    private static String json(int number, List<Line> lines) {
        StringBuilder out = new StringBuilder();
        out.append("{\"order\":").append(number).append(",\"lines\":[");
        long sum = 0;
        for (Line line : lines) {
            if (sum > 0) {
                out.append(',');
            }
            sum += line.total();
            out.append("{\"id\":").append(line.product().id()).append(",\"name\":");
            quoted(out, line.product().name());
            out.append(",\"shelf\":");
            quoted(out, line.product().shelf());
            out.append(",\"count\":").append(line.count()).append(",\"cents\":").append(line.total()).append('}');
        }
        return out.append("],\"cents\":").append(sum).append('}').toString();
    }

    private static void quoted(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\');
            }
            out.append(c);
        }
        out.append('"');
    }
}
