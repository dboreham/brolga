package com.sun.net.httpserver.spi;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ServiceConfigurationError;

import com.sun.net.httpserver.HttpServer;

import brolga.internal.ClassPathProviders;
import brolga.internal.httpserver.Provider;

/** There is no TLS, so no {@code createHttpsServer}. */
public abstract class HttpServerProvider {
    private static final String PROPERTY = "com.sun.net.httpserver.HttpServerProvider";

    private static HttpServerProvider chosen;

    protected HttpServerProvider() {}

    public abstract HttpServer createHttpServer(InetSocketAddress addr, int backlog)
            throws IOException;

    public static synchronized HttpServerProvider provider() {
        if (chosen == null) {
            chosen = find(System.getProperty(PROPERTY));
        }
        return chosen;
    }

    /**
     * A class named by the property is found only among the ones the service files list: the name
     * may be known only as the program runs, so the build can't keep the class for it.
     */
    private static HttpServerProvider find(String named) {
        HttpServerProvider listed = ClassPathProviders.httpServerProvider(named);
        if (listed != null) {
            return listed;
        }
        if (named == null) {
            return new Provider();
        }
        throw new ServiceConfigurationError(named + " is not in this program: list it in "
                + "META-INF/services/" + HttpServerProvider.class.getName()
                + " on the class path and build again");
    }
}
