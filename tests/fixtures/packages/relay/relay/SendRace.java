package relay;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * {@link Connection#send} with no time to spare, so that the end of the write and of the limit come
 * together. A write that returns must leave its socket open, and one that fails must not.
 */
public final class SendRace {
    public static void main(String[] args) throws IOException, InterruptedException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 16, loopback)) {
            for (int i = 0; i < 500; i++) {
                try (Socket to = new Socket(loopback, server.getLocalPort());
                        Socket from = server.accept()) {
                    boolean sent = true;
                    try {
                        Connection.send(to, new byte[] {1}, 0);
                    } catch (IOException late) {
                        sent = false;
                    }
                    // Lets a watcher that is still to act do so.
                    Thread.sleep(1);
                    if (sent == to.isClosed()) {
                        throw new AssertionError("write " + i + ": sent " + sent
                                + ", closed " + to.isClosed());
                    }
                }
            }
        }
        System.out.println("every write and its socket agree");
    }
}
