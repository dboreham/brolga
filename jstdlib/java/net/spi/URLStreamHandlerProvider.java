package java.net.spi;

import java.net.URLStreamHandlerFactory;

/** A provider of URL protocol handlers, listed in a {@code META-INF/services} file. */
public abstract class URLStreamHandlerProvider implements URLStreamHandlerFactory {
    protected URLStreamHandlerProvider() {
    }
}
