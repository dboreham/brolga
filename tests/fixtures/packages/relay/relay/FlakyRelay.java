package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@link RelayThreads}, and as {@link Blocking} {@link Relay}, on a socket whose first accepts
 * fail as they do when the process is out of files. It says so if one follows a failure at once.
 */
public final class FlakyRelay {
    private static final class Flaky extends ServerSocket {
        private int failures;
        private long failed;

        Flaky(int backlog) throws IOException {
            super(0, backlog, InetAddress.getLoopbackAddress());
        }

        @Override
        public Socket accept() throws IOException {
            if (failures > 0 && failures <= 3 && System.nanoTime() - failed < 50_000_000) {
                System.out.println("accepted again without a pause");
            }
            if (failures++ < 3) {
                failed = System.nanoTime();
                throw new SocketException("Too many open files");
            }
            return super.accept();
        }
    }

    public static void main(String[] args) throws IOException {
        Settings settings = Settings.of(args);
        try (ServerSocket server = new Flaky(settings.backlog());
                ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Files.writeString(settings.portFile(), server.getLocalPort() + "\n");
            RelayThreads.serve(settings, server, threads);
        }
    }

    public static final class Blocking {
        public static void main(String[] args) throws IOException {
            Settings settings = Settings.of(args);
            try (ServerSocket server = new Flaky(settings.backlog());
                    Connection connection = new Connection(settings)) {
                Files.writeString(settings.portFile(), server.getLocalPort() + "\n");
                Relay.serve(settings, server, connection);
            }
        }
    }
}
