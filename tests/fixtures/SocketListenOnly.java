import java.net.ServerSocket;

/** Listens and closes, connecting to nothing. */
public class SocketListenOnly {
    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            System.out.println(server.getLocalPort() > 0);
        }
    }
}
