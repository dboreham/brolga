import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Holds as many connections as {@code MODE} says, both ends of each. */
public class SocketOpenFiles {
    public static void main(String[] args) throws IOException {
        int wanted = Integer.parseInt(System.getenv("MODE"));
        InetAddress loop = InetAddress.getLoopbackAddress();
        List<Socket> held = new ArrayList<>();
        try (ServerSocket server = new ServerSocket(0, 50, loop)) {
            for (int i = 0; i < wanted; i++) {
                held.add(new Socket(loop, server.getLocalPort()));
                held.add(server.accept());
            }
            System.out.println("opened " + wanted);
            held.get(2 * wanted - 2).getOutputStream().write(1);
            System.out.println("last " + held.get(2 * wanted - 1).getInputStream().read());
            for (Socket socket : held) {
                socket.close();
            }
        }
    }
}
