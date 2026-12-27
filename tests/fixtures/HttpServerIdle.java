import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Which connections stay open between requests when only two may wait. */
public class HttpServerIdle {
    static int port;

    /** One request on a connection: its status line, or "closed". */
    static String ask(Socket socket) throws InterruptedException {
        try {
            socket.getOutputStream()
                    .write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            var head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int next = socket.getInputStream().read();
                if (next < 0) {
                    return "closed";
                }
                head.append((char) next);
            }
            // The server settles what becomes of the connection after the response has left.
            Thread.sleep(200);
            return head.substring(0, head.indexOf("\r\n"));
        } catch (IOException e) {
            return "closed";
        }
    }

    static Socket open(String name) throws IOException, InterruptedException {
        var socket = new Socket(InetAddress.getLoopbackAddress(), port);
        socket.setSoTimeout(10_000);
        System.out.println(name + " first " + ask(socket));
        return socket;
    }

    static void again(String name, Socket socket) throws InterruptedException {
        System.out.println(name + " again " + ask(socket));
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("sun.net.httpserver.maxIdleConnections", "2");
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        port = server.getAddress().getPort();

        var a = open("a");
        var b = open("b");
        var c = open("c");
        again("c", c);
        // A connection that waits again is counted once.
        for (int i = 0; i < 3; i++) {
            again("a", a);
            again("b", b);
        }
        // A client that leaves frees its place.
        a.close();
        Thread.sleep(300);
        var d = open("d");
        again("d", d);
        var e = open("e");
        again("e", e);
        again("b", b);
        // So does a connection that closes on request.
        b.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n"
                .getBytes(StandardCharsets.US_ASCII));
        b.getInputStream().readAllBytes();
        Thread.sleep(300);
        var f = open("f");
        again("f", f);
        again("d", d);
        server.stop(0);
        System.exit(0);
    }
}
