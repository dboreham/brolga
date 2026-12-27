package brolga.internal.httpserver;

import java.io.IOException;
import java.net.InetSocketAddress;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.spi.HttpServerProvider;

/** The server behind {@link HttpServer#create} when the class path lists none. */
public final class Provider extends HttpServerProvider {
    @Override
    public HttpServer createHttpServer(InetSocketAddress addr, int backlog) throws IOException {
        Server server = new Server();
        if (addr != null) {
            server.bind(addr, backlog);
        }
        return server;
    }
}
