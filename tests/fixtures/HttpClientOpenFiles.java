import com.sun.net.httpserver.HttpServer;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.List;

/**
 * A request that finds no file descriptor for its socket. No connect was tried, so it is no
 * {@code ConnectException}, which would tell a program to try again. {@code MODE} is the most files
 * it opens to get there.
 */
public class HttpClientOpenFiles {
    static HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        return server;
    }

    static String send(HttpClient client, HttpServer server) throws InterruptedException {
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        try {
            return "status " + client.send(HttpRequest.newBuilder(uri).build(),
                    BodyHandlers.discarding()).statusCode();
        } catch (ConnectException wrong) {
            return "a ConnectException: " + wrong;
        } catch (IOException failed) {
            return "another IOException";
        }
    }

    public static void main(String[] args) throws Exception {
        int most = Integer.parseInt(System.getenv("MODE"));
        HttpServer first = server();
        HttpServer second = server();
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        // Loads what a request needs while there are descriptors for it.
        System.out.println("before: " + send(client, first));
        List<FileInputStream> open = new ArrayList<>();
        boolean full = false;
        try {
            while (open.size() < most) {
                open.add(new FileInputStream("/dev/null"));
            }
        } catch (IOException none) {
            full = true;
        }
        String without = send(client, second);
        for (FileInputStream stream : open) {
            stream.close();
        }
        System.out.println("no descriptor left " + full + ": " + without);
        System.out.println("after: " + send(client, second));
        client.close();
        first.stop(0);
        second.stop(0);
    }
}
