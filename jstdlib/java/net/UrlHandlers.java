package java.net;

import java.io.IOException;

import brolga.internal.httpclient.UrlHttpConnection;

/** The handlers of the protocols the JVM knows without a factory. */
final class UrlHandlers {
    private UrlHandlers() {
    }

    /** The one handler of {@code file}, which no factory or provider replaces. */
    static final URLStreamHandler FILE = new FileHandler();

    static URLStreamHandler builtIn(String protocol) {
        return switch (protocol) {
            case "http" -> new Web(80);
            case "https" -> new Web(443);
            case "ftp" -> new General(21);
            case "jrt", "jmod" -> new General(-1);
            case "file" -> FILE;
            case "jar" -> new Jar();
            case "mailto" -> new Mailto();
            default -> null;
        };
    }

    /** {@code ftp}, {@code jrt} and {@code jmod}, which are not planned (decision 0249). */
    private static class General extends URLStreamHandler {
        private final int defaultPort;

        General(int defaultPort) {
            this.defaultPort = defaultPort;
        }

        @Override
        protected int getDefaultPort() {
            return defaultPort;
        }

        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return openConnection(u, null);
        }

        @Override
        protected URLConnection openConnection(URL u, Proxy p) throws IOException {
            throw new IOException(u.getProtocol() + " is not supported");
        }
    }

    /** {@code http}, and {@code https}, whose connection fails when it connects. */
    private static final class Web extends General {
        Web(int defaultPort) {
            super(defaultPort);
        }

        @Override
        protected URLConnection openConnection(URL u) {
            return new UrlHttpConnection(u, null);
        }

        @Override
        protected URLConnection openConnection(URL u, Proxy p) {
            return new UrlHttpConnection(u, p);
        }
    }

    private static final class FileHandler extends URLStreamHandler {
        /** A file of this machine: no host, {@code localhost} or {@code ~} (probe UcFile2). */
        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            String host = u.getHost();
            if (host != null && !host.isEmpty() && !host.equals("~")
                    && !host.equalsIgnoreCase("localhost")) {
                throw new MalformedURLException("Unsupported non-local file URL");
            }
            return new FileUrlConnection(u);
        }

        @Override
        protected URLConnection openConnection(URL u, Proxy p) throws IOException {
            return openConnection(u);
        }

        /** No host and {@code localhost} are one host here (fixture {@code UrlOperations}). */
        @Override
        protected boolean hostsEqual(URL u1, URL u2) {
            String one = local(u1.getHost());
            String two = local(u2.getHost());
            return one == null ? two == null : one.equalsIgnoreCase(two);
        }

        private static String local(String host) {
            return "".equals(host) ? "localhost" : host;
        }
    }

    /** {@code jar:<url>!/<entry>}: a relative reference names another entry. */
    private static final class Jar extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return openConnection(u, null);
        }

        @Override
        protected URLConnection openConnection(URL u, Proxy p) throws IOException {
            throw new IOException("jar is not supported yet");
        }

        /**
         * An entry's path is the whole reference, {@code ?} and all: it is merged and its dot
         * segments resolved first, and only {@link #setFile} splits off a query (fixture
         * {@code UrlParsing}, "y/z?a/../b"). A null pointer is what the JVM gives as the cause of
         * each refusal here.
         */
        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            String part = start < limit ? spec.substring(start, limit) : "";
            if (part.regionMatches(true, 0, "jar:", 0, 4)) {
                throw new NullPointerException("Nested JAR URLs are not supported");
            }
            // All of the text after '#', with the white space the URL's constructor left out.
            String ref = limit < spec.length() && spec.charAt(limit) == '#'
                    ? spec.substring(limit + 1)
                    : null;
            String file;
            // Only a text that itself begins "jar:" names an archive: after white space or "url:"
            // it is read as an entry (probe UrlWriting).
            if (spec.regionMatches(true, 0, "jar:", 0, 4)) {
                checkArchive(part);
                file = part;
            } else if (part.isEmpty() && ref != null) {
                file = u.getFile();
            } else {
                file = otherEntry(u.getFile(), part);
            }
            setFile(u, file, ref);
        }

        /** The archive is what comes before the last "!/", and has to be a URL. */
        private static void checkArchive(String file) {
            int bang = file.lastIndexOf("!/");
            if (bang < 0) {
                throw new NullPointerException("no !/ in spec");
            }
            try {
                new URL(file.substring(0, bang));
            } catch (MalformedURLException e) {
                throw new NullPointerException("invalid url:");
            }
        }

        /**
         * The file that {@code part} names from {@code context}: from the archive's root after a
         * slash, else in place of the context's last name.
         */
        private static String otherEntry(String context, String part) {
            if (context == null) {
                throw new NullPointerException("no context url");
            }
            String file;
            if (part.startsWith("/")) {
                int bang = context.lastIndexOf("!/");
                if (bang < 0) {
                    throw new NullPointerException("malformed context url : no !/");
                }
                file = context.substring(0, bang + 1) + part;
            } else {
                int slash = context.lastIndexOf('/');
                if (slash < 0) {
                    throw new NullPointerException("malformed context url");
                }
                file = context.substring(0, slash + 1) + part;
            }
            // A dot that ends a segment calls for the entry to be told from the archive, and
            // without "!/" the JVM fails on the range (probe UrlWriting: "g." fails, ".g" not).
            if (file.contains("./") || file.endsWith(".")) {
                int bang = file.lastIndexOf("!/");
                String archive = file.substring(0, bang);
                file = archive + "!" + UrlSyntax.withoutDots(file.substring(bang + 1), true);
            }
            return file;
        }

        /**
         * Two files are the same when their archives are, compared as URLs by the rule every
         * handler inherits (host names, not this or the archive's handler), and their entries
         * are the same text. The entry begins after the first "!/". Without a "!/" in both, or
         * with an archive that is no URL, the two {@code jar:} URLs are compared by that same
         * rule as they are (fixture {@code UrlOperations}).
         */
        @Override
        protected boolean sameFile(URL u1, URL u2) {
            // Both files are read first: a URL with none, as "url:jar:#r" makes, fails even
            // against itself (fixture UrlOperations).
            String one = u1.getFile();
            String two = u2.getFile();
            int bang1 = one.indexOf("!/");
            int bang2 = two.indexOf("!/");
            if (bang1 >= 0 && bang2 >= 0 && u2.getProtocol().equals("jar")) {
                try {
                    URL archive1 = new URL(one.substring(0, bang1));
                    URL archive2 = new URL(two.substring(0, bang2));
                    return one.substring(bang1 + 2).equals(two.substring(bang2 + 2))
                            && super.sameFile(archive1, archive2);
                } catch (MalformedURLException e) {
                    // Compared as they are, below.
                }
            }
            return super.sameFile(u1, u2);
        }

        /**
         * The sum of the protocol's hash, the archive's as a URL or else as text, and the
         * entry's; a file without "!/" counts as text. The host and port do not count (the
         * values fixture {@code UrlOperations} prints).
         */
        @Override
        protected int hashCode(URL u) {
            String file = u.getFile();
            int bang = file.indexOf("!/");
            return u.getProtocol().hashCode() + (bang < 0 ? file.hashCode()
                    : archiveHash(file.substring(0, bang)) + file.substring(bang + 2).hashCode());
        }

        /**
         * The URL's own hash, by its own handler, or the text's where it is none. An Error from
         * a factory passes (probe UrlConstruction, "bad9").
         */
        private static int archiveHash(String archive) {
            try {
                return new URL(archive).hashCode();
            } catch (MalformedURLException e) {
                return archive.hashCode();
            }
        }
    }

    /** {@code mailto:} takes its whole part as the file, and it must not be empty. */
    private static final class Mailto extends URLStreamHandler {
        /** No mail is sent: input and output are refused, as by any connection without them. */
        @Override
        protected URLConnection openConnection(URL u) {
            return new URLConnection(u) {
                @Override
                public void connect() {
                    connected = true;
                }
            };
        }

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            // Nothing but white space is no address (fixture UrlParsing).
            if (spec.substring(start, limit).isBlank()) {
                throw new RuntimeException("No email address");
            }
            setFile(u, spec.substring(start, limit), null);
        }
    }
}
