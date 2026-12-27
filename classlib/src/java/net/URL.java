/*
 *  Copyright 2017 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TURL to java.net.URL,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import brolga.internal.ClassPathProviders;

/**
 * A Uniform Resource Locator, as the JDK API documentation describes it. Where the documentation leaves a form to the implementation, fixtures
 * {@code UrlParsing} and {@code UrlOperations} hold what the JVM does.
 */
public final class URL implements Serializable {
    private static final Map<String, URLStreamHandler> HANDLERS = new HashMap<>();
    private static URLStreamHandlerFactory factory;

    private final String protocol;
    private String host;
    private int port = -1;
    /** Set again by a handler, and by {@link #of}. */
    private String authority;
    private String userInfo;
    private String file;
    private String path;
    private String query;
    private String ref;
    /** Valid only while {@link #hashed}; a handler that sets the parts clears it. */
    private int hashCode;
    private boolean hashed;
    final transient URLStreamHandler handler;

    public URL(String spec) throws MalformedURLException {
        this((URL) null, spec, (URLStreamHandler) null);
    }

    public URL(URL context, String spec) throws MalformedURLException {
        this(context, spec, (URLStreamHandler) null);
    }

    /**
     * Takes the protocol and what a context gives, and leaves the text after them to the handler.
     * The handler sees {@code spec} as the caller wrote it, with offsets into it.
     *
     * <p>A scheme that is the context's, in any case of letters, keeps the context's handler. Its
     * parts are taken only if its path begins with a slash. Without a scheme all of it is taken
     * (probe UrlConstruction).
     *
     * <p>The factory and the parser are the program's code. An Error or a bare Throwable from
     * them passes as it is (probe UrlConstruction, "thrown" and "factory threw").
     */
    public URL(URL context, String spec, URLStreamHandler handler) throws MalformedURLException {
        Reference reference;
        try {
            reference = new Reference(spec);
        } catch (NullPointerException e) {
            throw rejected(e);
        }
        // A handler that was passed is no protocol: the text or the context has to name one
        // (probe UrlConstruction, "no protocol given"). The message quotes all of spec.
        if (context == null && reference.scheme == null) {
            throw new MalformedURLException("no protocol: " + spec);
        }
        boolean sameProtocol = context != null && (reference.scheme == null
                || reference.scheme.equalsIgnoreCase(context.protocol));
        boolean inherits = sameProtocol && (reference.scheme == null
                || context.path != null && context.path.startsWith("/"));
        // The protocol goes with the parts: "f\u0131le:c" equals "file" without regard to case,
        // and is the protocol only where no parts are taken (probe UrlConstruction, "dotless i").
        this.protocol = inherits ? context.protocol : reference.scheme;
        if (inherits) {
            // Only nothing but a fragment after the scheme keeps the context's query and
            // fragment. The file is the context's either way, so it can name a query that
            // getQuery no longer does (probe UrlContext).
            boolean sameDocument = reference.start == reference.limit;
            set(context.host, context.port, context.authority, context.userInfo, context.path,
                    sameDocument ? context.query : null, sameDocument ? context.ref : null);
            file = context.file;
        }
        if (reference.fragment != null) {
            ref = reference.fragment;
        }
        // The factory is asked only when neither the caller nor the context gives a handler
        // (probe UrlConstruction, "factory, given" and "factory, context").
        if (handler == null) {
            if (sameProtocol) {
                handler = context.handler;
            } else {
                try {
                    handler = handlerFor(reference.scheme);
                } catch (Exception e) {
                    throw rejected(e);
                }
                if (handler == null) {
                    throw new MalformedURLException("unknown protocol: " + reference.scheme);
                }
            }
        }
        this.handler = handler;
        try {
            handler.parseURL(this, spec, reference.start, reference.limit);
        } catch (Exception e) {
            throw rejected(e);
        }
    }

    /** What the text of a reference says by itself, whatever its context. */
    private static final class Reference {
        /** In lower case, or null. */
        final String scheme;
        /** Where the text after the scheme begins. */
        final int start;
        /** Where it ends: at the fragment's '#', else before the trailing white space. */
        final int limit;
        /** What follows the '#', or null. */
        final String fragment;

        Reference(String spec) {
            // White space is what String.trim takes. A text of nothing else starts and ends at 0
            // (probe UrlConstruction). The refusal of null needs a message: fixture UrlParsing
            // reads the cause's.
            String text = Objects.requireNonNull(spec, "spec is null").trim();
            int first = text.isEmpty() ? 0 : spec.indexOf(text.charAt(0));
            int end = first + text.length();
            int body = UrlSyntax.afterPrefix(spec, first);
            // A scheme holds no '#', so the fragment can be found before the scheme.
            int hash = spec.indexOf('#', body);
            limit = hash < 0 ? end : hash;
            fragment = hash < 0 ? null : spec.substring(hash + 1, end);
            String written = UrlSyntax.scheme(spec, body, limit);
            scheme = written == null ? null : written.toLowerCase(Locale.ROOT);
            start = written == null ? body : body + written.length() + 1;
        }
    }

    public URL(String protocol, String host, String file) throws MalformedURLException {
        this(protocol, host, -1, file, null);
    }

    public URL(String protocol, String host, int port, String file) throws MalformedURLException {
        this(protocol, host, port, file, null);
    }

    /** The checks are made in the order the JVM makes them (fixture {@code UrlOperations}). */
    public URL(String protocol, String host, int port, String file, URLStreamHandler handler)
            throws MalformedURLException {
        protocol = protocol.toLowerCase(Locale.ROOT);
        // Without a host the JVM takes any port (fixture UrlOperations).
        if (host != null && port < -1) {
            throw new MalformedURLException("Invalid port number :" + port);
        }
        int hash = file.indexOf('#');
        if (hash >= 0) {
            ref = file.substring(hash + 1);
            file = file.substring(0, hash);
        }
        this.protocol = protocol;
        this.file = file;
        int mark = file.lastIndexOf('?');
        path = mark < 0 ? file : file.substring(0, mark);
        query = mark < 0 ? null : file.substring(mark + 1);
        if (handler == null) {
            handler = handlerFor(protocol);
            if (handler == null) {
                throw new MalformedURLException("unknown protocol: " + protocol);
            }
        }
        this.handler = handler;
        if (host != null) {
            host = UrlSyntax.host(host);
            this.host = host;
            this.port = port;
            authority = port == -1 ? host : host + ":" + port;
        }
        // Refused here too, after the host, though no parser sees this file.
        if (protocol.equals("jar") && file.regionMatches(true, 0, "jar:", 0, 4)) {
            throw new MalformedURLException("Nested JAR URLs are not supported");
        }
    }

    /**
     * A {@code file} URL of a path, for {@link java.io.File#toURL}. It names no other protocol's
     * handler, so a program that only reads files through it links none.
     */
    public static URL __jrtFile(String path) {
        return new URL(path, UrlHandlers.FILE);
    }

    /** As the constructor does with the protocol {@code file} and an empty host. */
    private URL(String file, URLStreamHandler handler) {
        int hash = file.indexOf('#');
        if (hash >= 0) {
            ref = file.substring(hash + 1);
            file = file.substring(0, hash);
        }
        int mark = file.lastIndexOf('?');
        this.protocol = "file";
        this.handler = handler;
        this.file = file;
        path = mark < 0 ? file : file.substring(0, mark);
        query = mark < 0 ? null : file.substring(mark + 1);
        host = "";
        authority = "";
    }

    public static URL of(URI uri, URLStreamHandler handler) throws MalformedURLException {
        if (!uri.isAbsolute()) {
            throw new IllegalArgumentException("URI is not absolute");
        }
        String text = uri.toString();
        if (handler != null) {
            // The protocol is the one the URL would have, so "url:jrt:" is refused too, and the
            // message keeps its case (probe UrlWriting).
            String scheme = UrlSyntax.scheme(text, UrlSyntax.afterPrefix(text, 0), text.length());
            if (scheme != null && fixedHandler(scheme.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                        "Can't override URLStreamHandler for protocol " + scheme);
            }
        }
        URL url = new URL((URL) null, text, handler);
        // A "jrt" URI, so spelled, with no authority and no fragment gives an empty authority
        // and the URI's own path, which new URL(String) does not (probe UrlWriting: "jrt:/a?q"
        // against "jrt:/a#f", "JRT:/a" and "jrt:////a").
        if ("jrt".equals(uri.getScheme()) && !uri.isOpaque() && uri.getRawAuthority() == null
                && uri.getRawFragment() == null) {
            url.authority = "";
            url.path = uri.getRawPath();
            url.file = url.query == null ? url.path : url.path + "?" + url.query;
        }
        return url;
    }

    /**
     * What the constructor throws for an exception: a MalformedURLException itself, even one a
     * parser threw without declaring it, and any other as the cause of one (probe
     * UrlConstruction).
     */
    private static MalformedURLException rejected(Exception cause) {
        if (cause instanceof MalformedURLException own) {
            return own;
        }
        MalformedURLException refused = new MalformedURLException(cause.getMessage());
        refused.initCause(cause);
        return refused;
    }

    /** The protocols whose handler neither a factory nor {@link #of} replaces. */
    private static boolean fixedHandler(String protocol) {
        return protocol.equals("file") || protocol.equals("jrt");
    }

    /** The handler of a protocol in lower case, or null when there is none. */
    private static URLStreamHandler handlerFor(String protocol) {
        URLStreamHandler found = HANDLERS.get(protocol);
        if (found != null) {
            return found;
        }
        if (factory != null && !fixedHandler(protocol)) {
            found = factory.createURLStreamHandler(protocol);
        }
        // Providers are not asked about the protocols of the program's own files.
        if (found == null && !fixedHandler(protocol) && !protocol.equals("jar")) {
            found = ClassPathProviders.urlStreamHandler(protocol);
        }
        if (found == null) {
            found = UrlHandlers.builtIn(protocol);
        }
        if (found != null) {
            HANDLERS.put(protocol, found);
        }
        return found;
    }

    public static void setURLStreamHandlerFactory(URLStreamHandlerFactory fac) {
        if (factory != null) {
            throw new Error("factory already defined");
        }
        HANDLERS.clear();
        factory = fac;
    }

    /** Sets every part but the protocol, for {@link URLStreamHandler#setURL}. */
    void set(String host, int port, String authority, String userInfo, String path, String query,
            String ref) {
        this.host = host;
        this.port = port;
        this.authority = authority;
        this.userInfo = userInfo;
        this.path = path;
        this.query = query;
        this.ref = ref;
        file = query == null ? path : path + "?" + query;
        hashed = false;
    }

    public String getProtocol() {
        return protocol;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public int getDefaultPort() {
        return handler.getDefaultPort();
    }

    public String getAuthority() {
        return authority;
    }

    public String getUserInfo() {
        return userInfo;
    }

    public String getFile() {
        return file;
    }

    public String getPath() {
        return path;
    }

    public String getQuery() {
        return query;
    }

    public String getRef() {
        return ref;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof URL other && handler.equals(this, other);
    }

    @Override
    public synchronized int hashCode() {
        if (!hashed) {
            hashCode = handler.hashCode(this);
            hashed = true;
        }
        return hashCode;
    }

    public boolean sameFile(URL other) {
        return handler.sameFile(this, other);
    }

    public URLConnection openConnection() throws IOException {
        return handler.openConnection(this);
    }

    public URLConnection openConnection(Proxy proxy) throws IOException {
        if (proxy == null) {
            throw new IllegalArgumentException("proxy can not be null");
        }
        return handler.openConnection(this, proxy);
    }

    public final InputStream openStream() throws IOException {
        return openConnection().getInputStream();
    }

    public final Object getContent() throws IOException {
        return openConnection().getContent();
    }

    public final Object getContent(Class<?>[] classes) throws IOException {
        return openConnection().getContent(classes);
    }

    public URI toURI() throws URISyntaxException {
        return new URI(toString());
    }

    @Override
    public String toString() {
        return toExternalForm();
    }

    public String toExternalForm() {
        return handler.toExternalForm(this);
    }
}
