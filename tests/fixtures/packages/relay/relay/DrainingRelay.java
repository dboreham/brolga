package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * {@link RelayThreads} with a shutdown hook: a stop signal closes the listening socket and lets
 * the connections that are open end, for up to twenty seconds.
 */
public final class DrainingRelay {
    public static void main(String[] args) throws IOException {
        Settings settings = Settings.of(args);
        ServerSocket server = new ServerSocket(
                0, settings.backlog(), InetAddress.getLoopbackAddress());
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> drain(server, threads)));
        Files.writeString(settings.portFile(), server.getLocalPort() + "\n");
        RelayThreads.serve(settings, server, threads);
    }

    private static void drain(ServerSocket server, ExecutorService threads) {
        System.out.println("draining");
        try {
            server.close();
            threads.shutdown();
            System.out.println("drained " + threads.awaitTermination(20, TimeUnit.SECONDS));
        } catch (IOException | InterruptedException failed) {
            System.out.println("drain failed " + failed);
        }
    }
}
