import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * A thread waits on a socket. `wait_window.c` acts between the runtime's try of the call and its
 * wait: it raises a signal there, or does what the peer would do. Where the shim does that,
 * `PEER` is unset; on the JVM it is set, and the program is its own peer.
 */
public class SocketWindow {
    private static final int LARGE = 1 << 23;

    public static void main(String[] args) throws Exception {
        String mode = System.getenv("MODE");
        boolean peer = System.getenv("PEER") != null;
        InetAddress loopback = InetAddress.getLoopbackAddress();
        ServerSocket server = new ServerSocket(0, 50, loopback);
        int port = server.getLocalPort();
        if (mode.equals("signal")) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
            System.out.println("ready");
            Thread acceptor = new Thread(() -> accept(server));
            acceptor.start();
            acceptor.join();
            return;
        }
        System.out.println("ready");
        if (mode.equals("accept")) {
            Thread acceptor = new Thread(() -> {
                accept(server);
                accept(server);
            });
            acceptor.start();
            if (peer) {
                new Socket(loopback, port);
                new Socket(loopback, port);
            }
            acceptor.join();
            return;
        }
        Socket client = new Socket(loopback, port);
        Socket accepted = server.accept();
        if (mode.equals("read")) {
            InputStream in = accepted.getInputStream();
            Thread reader = new Thread(() -> {
                try {
                    for (int i = 0; i < 3; i++) {
                        System.out.println("read " + in.read());
                    }
                } catch (IOException e) {
                    System.out.println(e);
                }
            });
            reader.start();
            if (peer) {
                OutputStream out = client.getOutputStream();
                for (int i = 0; i < 3; i++) {
                    out.write('g');
                }
            }
            reader.join();
        } else {
            OutputStream out = client.getOutputStream();
            Thread writer = new Thread(() -> {
                try {
                    out.write(new byte[LARGE]);
                    System.out.println("written");
                } catch (IOException e) {
                    System.out.println(e);
                }
            });
            writer.start();
            if (peer) {
                InputStream in = accepted.getInputStream();
                byte[] into = new byte[1 << 16];
                for (int got = 0; got < LARGE; got += in.read(into)) {
                }
            }
            writer.join();
        }
    }

    private static void accept(ServerSocket server) {
        try {
            server.accept();
            System.out.println("accepted");
        } catch (IOException e) {
            System.out.println(e);
        }
    }
}
