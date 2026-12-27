package relay;

import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Thousands of idle connections. It makes {@code idle-open} in {@code dir} once they are all open
 * and another request has been answered. Once {@code idle-go} is there, each of them asks and is
 * closed. An answer that is missing or wrong is a failure.
 */
final class Crowd {
    /**
     * Opens {@code silent} connections that send nothing and {@code kept} that have been answered.
     * With {@code queueResets} a connection to a full queue is reset, as on macOS, and is tried
     * again. Otherwise the first failure ends the run.
     */
    static void run(int port, Path dir, int silent, int kept, boolean queueResets)
            throws IOException, InterruptedException {
        List<Socket> open = new ArrayList<>();
        for (int i = 0; i < silent; i++) {
            open.add(connect(port, queueResets));
        }
        for (int i = 0; i < kept; i++) {
            Socket socket = connect(port, queueResets);
            open.add(socket);
            ask(socket);
        }
        System.out.println("open " + open.size() + ", answered " + kept);
        try (Socket last = connect(port, queueResets)) {
            ask(last);
            System.out.println("answered beside them");
        }
        Files.createFile(dir.resolve("idle-open"));
        while (!Files.exists(dir.resolve("idle-go"))) {
            Thread.sleep(5);
        }
        // Closing each after its answer keeps the upstream connections, and so open files, few.
        for (Socket socket : open) {
            try (socket) {
                ask(socket);
            }
        }
        System.out.println("all " + open.size() + " answered");
    }

    private static Socket connect(int port, boolean queueResets)
            throws IOException, InterruptedException {
        Socket socket = opened(port, queueResets);
        socket.setSoTimeout(60_000);
        socket.setTcpNoDelay(true);
        return socket;
    }

    private static Socket opened(int port, boolean queueResets)
            throws IOException, InterruptedException {
        for (int tries = 1;; tries++) {
            try {
                return new Socket(InetAddress.getLoopbackAddress(), port);
            } catch (SocketException failed) {
                if (!queueResets || failed instanceof BindException || tries == 1000) {
                    throw failed;
                }
                Thread.sleep(5);
            }
        }
    }

    /** Makes a filtered request on {@code socket} and reads its whole answer. */
    private static void ask(Socket socket) throws IOException {
        socket.getOutputStream().write(
                "GET /items?min=9 HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        InputStream in = socket.getInputStream();
        StringBuilder head = new StringBuilder();
        for (int ends = 0; ends != 0x0d0a0d0a;) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("closed before an answer's head ended");
            }
            head.append((char) b);
            ends = ends << 8 | b;
        }
        int from = head.indexOf("Content-Length: ") + 16;
        int length = Integer.parseInt(head.substring(from, head.indexOf("\r", from)));
        byte[] body = in.readNBytes(length);
        if (head.indexOf("HTTP/1.1 200 ") != 0 || body.length != length
                || !new String(body, StandardCharsets.UTF_8).startsWith("{\"count\":1,")) {
            throw new IOException("a wrong or cut answer: " + head);
        }
    }
}
