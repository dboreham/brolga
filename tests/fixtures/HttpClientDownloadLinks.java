import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.nio.file.StandardOpenOption;

/** What ofFileDownload does when the folder already holds a link with the name the server chose. */
public class HttpClientDownloadLinks {
    static void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int next = in.read();
                    if (next < 0) {
                        return;
                    }
                    head.append((char) next);
                }
                socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n"
                        + "Content-Disposition: attachment; filename=\"n.txt\"\r\n\r\nnew").getBytes());
            }
        } catch (IOException ended) {
            return;
        }
    }

    public static void main(String[] a) throws Exception {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread.ofVirtual().start(() -> {
            while (true) {
                try {
                    Socket socket = server.accept();
                    Thread.ofVirtual().start(() -> serve(socket));
                } catch (IOException closed) {
                    return;
                }
            }
        });
        URI u = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");
        HttpClient c = HttpClient.newHttpClient();
        OpenOption[][] options = {
            {StandardOpenOption.CREATE, StandardOpenOption.WRITE},
            {StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING},
            {StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE},
            {StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS},
        };
        String[] kinds = {"link to a file outside", "link to nothing", "link to a file inside", "folder", "plain file"};
        for (String kind : kinds) {
            for (OpenOption[] o : options) {
                Path base = Files.createTempDirectory("dl");
                Path dir = Files.createDirectory(base.resolve("in"));
                Path target = kind.contains("inside") ? dir.resolve("t.txt") : base.resolve("t.txt");
                Path name = dir.resolve("n.txt");
                if (!kind.contains("nothing")) Files.writeString(target, "old");
                if (kind.startsWith("link")) Files.createSymbolicLink(name, target);
                else if (kind.equals("folder")) Files.createDirectory(name);
                else Files.writeString(name, "old");
                String r;
                try {
                    var got = c.send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofFileDownload(dir, o));
                    r = "body " + base.relativize(got.body());
                } catch (Exception e) {
                    r = e.getClass().getName() + " cause " + (e.getCause() == null ? null : e.getCause().getClass().getName());
                }
                System.out.println(kind + " " + java.util.Arrays.toString(o) + ": " + r + ", target "
                        + (Files.exists(target) ? Files.readString(target) : "none") + ", still a link "
                        + Files.isSymbolicLink(name));
            }
        }
        c.close();
        server.close();
    }
}
