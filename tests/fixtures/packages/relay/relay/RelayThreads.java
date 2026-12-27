package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/**
 * The relay with one virtual thread per client connection, each with an upstream connection of its
 * own. See {@link Settings}.
 */
public final class RelayThreads {
    public static void main(String[] args) throws IOException {
        Settings settings = Settings.of(args);
        try (ServerSocket server = new ServerSocket(
                        0, settings.backlog(), InetAddress.getLoopbackAddress());
                ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Files.writeString(settings.portFile(), server.getLocalPort() + "\n");
            serve(settings, server, threads);
        }
    }

    /**
     * Accepts until {@code server} is closed. At the connection limit, the next client waits in
     * the backlog until a connection ends.
     */
    static void serve(Settings settings, ServerSocket server, ExecutorService threads)
            throws IOException {
        Semaphore free = new Semaphore(settings.connections());
        while (true) {
            free.acquireUninterruptibly();
            Socket client;
            try {
                client = server.accept();
            } catch (IOException failed) {
                free.release();
                if (server.isClosed()) {
                    return;
                }
                settings.acceptFailed();
                continue;
            }
            try {
                threads.execute(() -> {
                    try {
                        handle(settings, server, client);
                    } finally {
                        free.release();
                    }
                });
            } catch (RejectedExecutionException stopping) {
                // A shutdown began between the accept and here.
                client.close();
                return;
            }
        }
    }

    private static void handle(Settings settings, ServerSocket server, Socket client) {
        try (client;
                Connection connection = new Connection(settings)) {
            connection.serve(client);
            if (connection.quit()) {
                server.close();
            }
        } catch (IOException gone) {
            settings.log("client gone");
        }
    }
}
