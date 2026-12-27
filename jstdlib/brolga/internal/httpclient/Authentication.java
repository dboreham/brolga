package brolga.internal.httpclient;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A client's authenticator, for the Basic scheme, and the credentials that were accepted: a
 * server's are sent ahead for the same directory and below, a proxy's for every request through
 * it (probes `HcAuth` and `HcAuth2`).
 */
final class Authentication {
    private static final long MOST_ATTEMPTS = Settings.number("jdk.httpclient.auth.retrylimit", 3);
    /** An exchange's requests at most, those of its redirects included. */
    private static final long MOST_SENDS = Settings.number("jdk.httpclient.redirects.retrylimit", 5);

    final Authenticator authenticator;
    private final ReentrantLock lock = new ReentrantLock();
    /** By origin for servers, the root of its directories, and by address for proxies. */
    private final HashMap<String, Directory> accepted = new HashMap<>();

    Authentication(Authenticator authenticator) {
        this.authenticator = authenticator;
    }

    /** The same authenticator, with nothing accepted yet. */
    Authentication anew() {
        return new Authentication(authenticator);
    }

    Attempts attempts() {
        return new Attempts();
    }

    /** A directory of an origin, with the credentials accepted there, if any. */
    private static final class Directory {
        String field;
        final HashMap<String, Directory> below = new HashMap<>();
    }

    /**
     * Where credentials belong: an origin and, for a server, the directory's path, which begins
     * and ends with a slash. A proxy's has the empty path.
     */
    private record Place(String origin, String path) {}

    /** What was accepted at the place or at the nearest directory above it, or null. */
    private String known(Place place) {
        lock.lock();
        try {
            Directory at = accepted.get(place.origin);
            String found = null;
            int from = 1;
            while (at != null) {
                found = at.field != null ? at.field : found;
                int slash = place.path.indexOf('/', from);
                if (slash < 0) {
                    break;
                }
                at = at.below.get(place.path.substring(from, slash));
                from = slash + 1;
            }
            return found;
        } finally {
            lock.unlock();
        }
    }

    private void accept(Place place, String field) {
        lock.lock();
        try {
            Directory at = accepted.computeIfAbsent(place.origin, ignored -> new Directory());
            for (int from = 1, slash; (slash = place.path.indexOf('/', from)) >= 0;
                    from = slash + 1) {
                at = at.below.computeIfAbsent(place.path.substring(from, slash),
                        ignored -> new Directory());
            }
            at.field = field;
        } finally {
            lock.unlock();
        }
    }

    /** What one of the two parties that may ask is sent. */
    private static final class Party {
        final boolean proxy;
        /** The credentials of the request now under way, or null. */
        String field;
        /** Where to keep them once accepted, if they are new. */
        Place fresh;

        Party(boolean proxy) {
            this.proxy = proxy;
        }

        String header() {
            return proxy ? "Proxy-Authorization" : "Authorization";
        }
    }

    /** The authentication of one exchange. */
    final class Attempts {
        private final Party server = new Party(false);
        private final Party proxy = new Party(true);
        /** How often credentials were taken up, sent ahead or asked for. */
        private int attempts;
        private int sends;

        /** {@code head} with the credentials this request goes out with. */
        byte[] sign(Message message, byte[] head) {
            sends++;
            StringBuilder lines = new StringBuilder();
            sign(server, message, lines);
            if (message.proxy != null) {
                sign(proxy, message, lines);
            }
            if (lines.length() == 0) {
                return head;
            }
            byte[] added = lines.toString().getBytes(StandardCharsets.US_ASCII);
            // Ahead of the Cookie field, which is the last, or of the empty line that ends.
            int cookie = new String(head, StandardCharsets.US_ASCII).lastIndexOf("\r\nCookie: ");
            int at = cookie < 0 ? head.length - 2 : cookie + 2;
            byte[] signed = new byte[head.length + added.length];
            System.arraycopy(head, 0, signed, 0, at);
            System.arraycopy(added, 0, signed, at, added.length);
            System.arraycopy(head, at, signed, at + added.length, head.length - at);
            return signed;
        }

        private void sign(Party party, Message message, StringBuilder lines) {
            if (own(party, message)) {
                return;
            }
            // Those asked for in answer to this request stand; else what is known for its URL.
            if (party.fresh == null || !party.fresh.equals(place(party, message))) {
                party.fresh = null;
                party.field = known(place(party, message));
                if (party.field != null && attempts == 0) {
                    attempts = 1;
                }
            }
            if (party.field != null) {
                lines.append(party.header()).append(": ").append(party.field).append("\r\n");
            }
        }

        /** Whether the request has its own field, which leaves the authenticator out. */
        private boolean own(Party party, Message message) {
            return message.request.headers().firstValue(party.header()).isPresent();
        }

        /**
         * Takes note of an answer. Null if it is not one to authenticate for, and else what asks
         * the program, after which the request is sent again.
         */
        Callable<Void> answered(Message message, AnswerReader.Head answer) throws IOException {
            int status = answer.status;
            if (status != 407) {
                keep(proxy);
                if (status != 401) {
                    keep(server);
                    return null;
                }
            }
            Party party = status == 401 ? server : proxy;
            if (own(party, message)) {
                return null;
            }
            String name = status == 401 ? "WWW-Authenticate" : "Proxy-Authenticate";
            List<String> challenges = answer.headers.allValues(name);
            if (challenges.isEmpty()) {
                throw new IOException(name + " header missing for response code " + status);
            }
            for (String challenge : challenges) {
                if (isBasic(challenge)) {
                    if (attempts > MOST_ATTEMPTS) {
                        throw new IOException("too many authentication attempts. Limit: "
                                + MOST_ATTEMPTS);
                    }
                    String realm = parameter(challenge, "realm");
                    Charset charset =
                            "UTF-8".equalsIgnoreCase(parameter(challenge, "charset"))
                                    ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
                    return () -> {
                        ask(party, message, realm, charset);
                        another();
                        return null;
                    };
                }
            }
            return null;
        }

        /** Refuses a request past the limit. */
        void another() throws IOException {
            if (sends >= MOST_SENDS) {
                throw new IOException("Too many retries");
            }
        }

        private void keep(Party party) {
            if (party.fresh != null) {
                accept(party.fresh, party.field);
                party.fresh = null;
            }
        }

        private void ask(Party party, Message message, String realm, Charset charset)
                throws IOException {
            InetSocketAddress through = party.proxy ? message.proxy : null;
            PasswordAuthentication answer;
            try {
                answer = authenticator.requestPasswordAuthenticationInstance(
                        through != null ? through.getHostString() : message.host, null,
                        through != null ? through.getPort() : message.port, "http", realm,
                        "basic", message.uri.toURL(),
                        party.proxy ? Authenticator.RequestorType.PROXY
                                : Authenticator.RequestorType.SERVER);
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable failed) {
                throw new IOException(failed);
            }
            if (answer == null) {
                throw new IOException("No credentials provided");
            }
            String pair = answer.getUserName() + ":" + new String(answer.getPassword());
            party.field = "Basic " + Base64.getEncoder()
                    .encodeToString(pair.getBytes(charset));
            // A 407 on a direct connection has no proxy to keep them for.
            party.fresh = party.proxy && message.proxy == null ? null : place(party, message);
            attempts++;
        }
    }

    /** Where a party's credentials for a request belong. */
    private static Place place(Party party, Message message) {
        if (party.proxy) {
            return new Place("proxy " + message.proxy, "");
        }
        String path = message.uri.getRawPath();
        return new Place(message.scheme + "://" + message.host + ":" + message.port,
                resolved(path.substring(0, path.lastIndexOf('/') + 1)));
    }

    /**
     * A directory with its empty and {@code .} segments left out and each {@code ..} taking the one
     * before it, if there is one; percent-encoded dots are names (fixture
     * {@code HttpClientAuthentication}).
     */
    private static String resolved(String directory) {
        ArrayList<String> segments = new ArrayList<>();
        for (String segment : directory.split("/")) {
            int size = segments.size();
            if (segment.equals("..") && size > 0 && !segments.get(size - 1).equals("..")) {
                segments.remove(size - 1);
            } else if (!segment.isEmpty() && !segment.equals(".")) {
                segments.add(segment);
            }
        }
        StringBuilder path = new StringBuilder("/");
        for (String segment : segments) {
            path.append(segment).append('/');
        }
        return path.toString();
    }

    private static boolean isBasic(String challenge) {
        if (!challenge.regionMatches(true, 0, "Basic", 0, 5)) {
            return false;
        }
        if (challenge.length() == 5) {
            return true;
        }
        char next = challenge.charAt(5);
        return next == ' ' || next == '\t' || next == ',';
    }

    /**
     * The first parameter of a challenge with the name, or null. A value is a token or a quoted
     * string, in which a backslash takes the next character as it is.
     */
    private static String parameter(String challenge, String wanted) {
        int length = challenge.length();
        int at = 5;
        while (at < length) {
            int name = skip(challenge, at, " \t,");
            int end = name;
            while (end < length && " \t,=".indexOf(challenge.charAt(end)) < 0) {
                end++;
            }
            at = skip(challenge, end, " \t");
            if (at >= length || challenge.charAt(at) != '=') {
                // Not a parameter, as the next scheme's name is not.
                at = Math.max(at, name + 1);
                continue;
            }
            at = skip(challenge, at + 1, " \t");
            StringBuilder value = new StringBuilder();
            if (at < length && challenge.charAt(at) == '"') {
                for (at++; at < length && challenge.charAt(at) != '"'; at++) {
                    if (challenge.charAt(at) == '\\' && at + 1 < length) {
                        at++;
                    }
                    value.append(challenge.charAt(at));
                }
                at++;
            } else {
                while (at < length && " \t,".indexOf(challenge.charAt(at)) < 0) {
                    value.append(challenge.charAt(at++));
                }
            }
            if (challenge.substring(name, end).equalsIgnoreCase(wanted)) {
                return value.toString();
            }
        }
        return null;
    }

    private static int skip(String text, int at, String over) {
        while (at < text.length() && over.indexOf(text.charAt(at)) >= 0) {
            at++;
        }
        return at;
    }
}
