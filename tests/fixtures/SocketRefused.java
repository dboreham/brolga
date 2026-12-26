import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardSocketOptions;

/** Options the system refuses. The test preloads `refused_options.c`. */
public class SocketRefused {
    interface Body {
        void run() throws Exception;
    }

    static void p(String label, Body body) {
        try {
            body.run();
            System.out.println(label + " = ok");
        } catch (Exception e) {
            System.out.println(label + " = !" + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
                Socket s = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort())) {
            p("nodelay", () -> s.setTcpNoDelay(true));
            p("keepalive", () -> s.setKeepAlive(true));
            p("oob", () -> s.setOOBInline(true));
            p("linger", () -> s.setSoLinger(true, 1));
            p("linger off", () -> s.setSoLinger(false, 0));
            p("send size", () -> s.setSendBufferSize(5000));
            p("receive size", () -> s.setReceiveBufferSize(5000));
            p("traffic class", () -> s.setTrafficClass(16));
            p("server receive size", () -> server.setReceiveBufferSize(5000));
            p("option keepalive", () -> s.setOption(StandardSocketOptions.SO_KEEPALIVE, true));
            p("option tos", () -> s.setOption(StandardSocketOptions.IP_TOS, 16));
            System.out.println(s.getTcpNoDelay() + " " + s.getKeepAlive() + " " + s.getSoLinger());
        }
    }
}
