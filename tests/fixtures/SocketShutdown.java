import java.io.*;
import java.net.*;

/** shutdownInput, shutdownOutput, urgent data and port sharing, over loopback. */
public class SocketShutdown {
    interface Call { Object run() throws Exception; }

    static String p(Call c) {
        try {
            return String.valueOf(c.run());
        } catch (Exception e) {
            return "!" + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    static void q(String label, Call c) { System.out.println(label + " = " + p(c)); }

    static Socket[] pair(ServerSocket server) throws IOException {
        Socket c = new Socket(InetAddress.getByName("127.0.0.1"), server.getLocalPort());
        return new Socket[] {c, server.accept()};
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            Socket[] s = pair(server);
            Socket c = s[0], a = s[1];
            InputStream in = c.getInputStream();
            OutputStream out = c.getOutputStream();
            a.getOutputStream().write(new byte[] {1, 2, 3});
            Thread.sleep(100);
            q("available before", () -> in.available());
            q("shutin", () -> { c.shutdownInput(); return c.isInputShutdown() + " " + c.isOutputShutdown() + " " + c.isClosed(); });
            q("available after", () -> in.available());
            q("read", () -> in.read());
            q("read bytes", () -> in.read(new byte[5]));
            q("read empty", () -> in.read(new byte[0]));
            q("shutin again", () -> { c.shutdownInput(); return "ok"; });
            q("getInputStream", () -> { c.getInputStream(); return "ok"; });
            q("peer write", () -> { a.getOutputStream().write(9); return "ok"; });
            Thread.sleep(100);
            q("available after peer write", () -> in.available());
            q("read after peer write", () -> in.read());
            q("write still", () -> { out.write(7); return a.getInputStream().read(); });
            q("shutout", () -> { c.shutdownOutput(); return c.isInputShutdown() + " " + c.isOutputShutdown(); });
            q("peer reads", () -> a.getInputStream().read());
            q("write after", () -> { out.write(7); return "ok"; });
            q("write empty after", () -> { out.write(new byte[0]); return "ok"; });
            q("urgent after", () -> { c.sendUrgentData(7); return "ok"; });
            q("getOutputStream", () -> { c.getOutputStream(); return "ok"; });
            q("shutout again", () -> { c.shutdownOutput(); return "ok"; });
            q("toString", () -> c.toString().replaceAll("\\d{3,}", "P"));
            q("peer still writes", () -> { a.getOutputStream().write(5); return "ok"; });
            c.close();
            q("closed flags", () -> c.isInputShutdown() + " " + c.isOutputShutdown());
            q("closed getIn", () -> c.getInputStream());
            a.close();

            s = pair(server);
            Socket c2 = s[0], a2 = s[1];
            c2.shutdownOutput();
            q("own read after own shutout", () -> { a2.getOutputStream().write(4); return c2.getInputStream().read(); });
            q("peer read", () -> a2.getInputStream().read());
            c2.close();
            a2.close();

            // shut down by another thread while one waits
            for (boolean virtual : new boolean[] {false, true}) {
                s = pair(server);
                Socket c3 = s[0], a3 = s[1];
                Runnable r = () -> q("blocked read " + virtual, () -> c3.getInputStream().read());
                Thread t = virtual ? Thread.ofVirtual().start(r) : Thread.ofPlatform().start(r);
                Thread.sleep(200);
                c3.shutdownInput();
                t.join();
                q("shut in " + virtual, () -> c3.isInputShutdown());
                Runnable w = () -> q("blocked write " + virtual, () -> { c3.getOutputStream().write(new byte[1 << 26]); return "ok"; });
                t = virtual ? Thread.ofVirtual().start(w) : Thread.ofPlatform().start(w);
                Thread.sleep(200);
                c3.shutdownOutput();
                t.join();
                c3.close();
                a3.close();
            }
            {
                s = pair(server);
                Socket c4 = s[0];
                c4.setSoTimeout(100);
                c4.shutdownInput();
                q("timed read after shutin", () -> c4.getInputStream().read());
                c4.close();
                s[1].close();
            }

            // urgent data
            for (boolean inline : new boolean[] {false, true}) {
                s = pair(server);
                Socket c5 = s[0], a5 = s[1];
                a5.setOOBInline(inline);
                c5.getOutputStream().write('a');
                q("urgent " + inline, () -> { c5.sendUrgentData(0x100 + 'U'); return "ok"; });
                c5.getOutputStream().write('b');
                Thread.sleep(100);
                q("available", () -> a5.getInputStream().available());
                c5.shutdownOutput();
                q("got", () -> {
                    StringBuilder all = new StringBuilder();
                    int b;
                    while ((b = a5.getInputStream().read()) >= 0) all.append((char) b).append(',');
                    return all;
                });
                c5.close();
                a5.close();
            }
            {
                Socket u = new Socket();
                u.bind(null);
                q("urgent bound", () -> { u.sendUrgentData(1); return "ok"; });
                q("urgent bound closed", () -> u.isClosed());
                s = pair(server);
                Socket c6 = s[0];
                s[1].setSoLinger(true, 0);
                s[1].close();
                Thread.sleep(100);
                q("urgent after reset", () -> { c6.sendUrgentData(1); return "ok"; });
                q("shutin after reset", () -> { c6.shutdownInput(); return "ok"; });
                q("shutout after reset", () -> { c6.shutdownOutput(); return "ok"; });
                q("read after", () -> c6.getInputStream().read());
                c6.close();
                s = pair(server);
                s[1].close();
                Thread.sleep(100);
                Socket c7 = s[0];
                q("shutin after peer close", () -> { c7.shutdownInput(); return "ok"; });
                q("shutout after peer close", () -> { c7.shutdownOutput(); return "ok"; });
                c7.close();
            }
        }
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            for (int round = 0; round < 3; round++) {
                Socket c = new Socket("127.0.0.1", server.getLocalPort());
                Socket a = server.accept();
                InputStream in = c.getInputStream();
                if (round == 0) {
                    c.shutdownInput();
                    c.close();
                } else {
                    if (round == 2) {
                        a.setSoLinger(true, 0);
                        a.close();
                        Thread.sleep(100);
                        q("read reset", () -> in.read());
                    }
                    c.shutdownInput();
                }
                q(round + " read", () -> in.read());
                q(round + " available", () -> in.available());
                c.close();
                a.close();
            }
        }
        {
            ServerSocket a = new ServerSocket();
            a.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            a.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            ServerSocket b = new ServerSocket();
            b.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            q("reuseport", () -> { b.bind(a.getLocalSocketAddress()); return b.isBound(); });
            ServerSocket c = new ServerSocket();
            q("no reuseport", () -> { c.bind(a.getLocalSocketAddress()); return c.isBound(); });
            ServerSocket d = new ServerSocket();
            d.setReuseAddress(false);
            d.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            q("reuse off bound", () -> d.getReuseAddress());
        }
    }
}
