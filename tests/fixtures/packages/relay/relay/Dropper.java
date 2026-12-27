package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Stands in for a relay that loses answers. On the connections numbered from its second argument to
 * its third it loses every answer but the one to {@code /quit}, in the way its fourth argument
 * names; elsewhere every request gets a short 200. The clients must fail against it.
 */
public final class Dropper {
    public static void main(String[] args) throws IOException {
        int from = Integer.parseInt(args[1]);
        int to = Integer.parseInt(args[2]);
        String loss = args[3];
        try (ServerSocket server = new ServerSocket(0, 1024, InetAddress.getLoopbackAddress())) {
            Files.writeString(Path.of(args[0]), server.getLocalPort() + "\n");
            for (int connection = 1; ; connection++) {
                Socket socket = server.accept();
                boolean losing = connection >= from && connection <= to;
                if (losing && loss.equals("closed")) {
                    socket.close();
                } else {
                    Thread.ofPlatform().start(() -> answer(socket, losing ? loss : ""));
                }
            }
        }
    }

    private static void answer(Socket socket, String loss) {
        try (socket) {
            HttpReader requests = new HttpReader(false, 1 << 21);
            byte[] chunk = new byte[4096];
            for (int got; (got = socket.getInputStream().read(chunk)) >= 0;) {
                requests.add(chunk, 0, got);
                for (Message request; (request = requests.next()) != null;) {
                    boolean quit = request.second.equals("/quit");
                    String sent = switch (quit ? "" : loss) {
                        case "cut-head" -> "HTTP/1.1 200 OK\r\nContent-Le";
                        case "cut-body" -> "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nx";
                        case "status" -> "HTTP/1.1 500 No\r\nContent-Length: 0\r\n\r\n";
                        case "empty" -> "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n";
                        case "bad-length" -> "HTTP/1.1 200 OK\r\nContent-Length: x\r\n\r\n";
                        default -> "HTTP/1.1 200 OK\r\nContent-Length: 11\r\n\r\n"
                                + (quit ? "OK\n{\"count\"" : "{\"count\":1,");
                    };
                    socket.getOutputStream().write(sent.getBytes(StandardCharsets.US_ASCII));
                    if (quit || loss.startsWith("cut")) {
                        return;
                    }
                }
            }
        } catch (IOException | HttpError left) {
            // The client gave the connection up.
        }
    }
}
