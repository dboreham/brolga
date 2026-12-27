package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;

/** The relay with one thread, which serves one client connection at a time. See {@link Settings}. */
public final class Relay {
    public static void main(String[] args) throws IOException {
        Settings settings = Settings.of(args);
        try (ServerSocket server = new ServerSocket(
                        0, settings.backlog(), InetAddress.getLoopbackAddress());
                Connection connection = new Connection(settings)) {
            Files.writeString(settings.portFile(), server.getLocalPort() + "\n");
            serve(settings, server, connection);
        }
    }

    /** Serves until a client asks the relay to stop. */
    static void serve(Settings settings, ServerSocket server, Connection connection) {
        while (!connection.quit()) {
            Socket client;
            try {
                client = server.accept();
            } catch (IOException failed) {
                settings.acceptFailed();
                continue;
            }
            try (client) {
                connection.serve(client);
            } catch (IOException gone) {
                settings.log("client gone");
            }
        }
    }
}
