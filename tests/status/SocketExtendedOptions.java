import java.net.Socket;

public class SocketExtendedOptions {
    public static void main(String[] args) throws Exception {
        try (Socket socket = new Socket()) {
            System.out.println(socket.supportedOptions().stream().map(Object::toString).sorted().toList());
        }
    }
}
