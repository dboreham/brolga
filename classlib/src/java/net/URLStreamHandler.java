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
 *  Changed by the brolgac project: renamed from TeaVM's TURLStreamHandler to java.net.URLStreamHandler,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.net;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

/** What a {@link URL} asks of its protocol. No host is resolved to compare or hash a URL. */
public abstract class URLStreamHandler {
    public URLStreamHandler() {
    }

    protected abstract URLConnection openConnection(URL u) throws IOException;

    protected URLConnection openConnection(URL u, Proxy p) throws IOException {
        if (u == null) {
            throw new IllegalArgumentException("null url");
        }
        if (p == null) {
            throw new IllegalArgumentException("null proxy");
        }
        throw new UnsupportedOperationException("Method not implemented.");
    }

    /** The address of the URL's host, or null. {@link #equals} and {@link #hashCode} do not ask. */
    protected InetAddress getHostAddress(URL u) {
        String host = u.getHost();
        if (host == null || host.isEmpty()) {
            return null;
        }
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * Parses {@code spec[start, limit)} as a reference after its scheme. {@code u} holds what it
     * inherits from its context, and no path when it has none.
     */
    protected void parseURL(URL u, String spec, int start, int limit) {
        String authority = u.getAuthority();
        String userInfo = u.getUserInfo();
        String host = u.getHost();
        int port = u.getPort();
        String path = u.getPath();
        String query = u.getQuery();
        // An empty or reversed range changes nothing, and spec may be null then (the
        // documentation of this method, and probe UrlWriting).
        if (start < limit) {
            String rest = spec.substring(start, limit);
            // The first '?' starts the query, before any '/' is looked at ("http://h?q/x").
            int mark = rest.indexOf('?');
            if (mark >= 0) {
                query = rest.substring(mark + 1);
                rest = rest.substring(0, mark);
            }
            // Four slashes start a path, two or three an authority (fixture UrlParsing).
            if (rest.startsWith("//") && !rest.startsWith("////")) {
                int end = rest.indexOf('/', 2);
                if (end < 0) {
                    end = rest.length();
                }
                authority = rest.substring(2, end);
                UrlSyntax.Server server = UrlSyntax.server(authority);
                userInfo = server.userInfo;
                host = server.host;
                port = server.port;
                // An empty authority keeps the inherited path ("//?y" in fixture UrlParsing).
                if (!authority.isEmpty()) {
                    path = null;
                }
                rest = rest.substring(end);
            }
            if (rest.startsWith("/")) {
                path = rest;
            } else if (!rest.isEmpty()) {
                path = UrlSyntax.resolve(path, rest, authority != null);
            } else if (mark == 0 && path != null) {
                // A query alone drops the last name of the path (RFC 2396, 5.2, step 6a; the
                // root for a path with no slash is from "?y" against "http:").
                int slash = path.lastIndexOf('/');
                path = slash < 0 ? "/" : path.substring(0, slash + 1);
            }
        }
        setURL(u, u.getProtocol(), host == null ? "" : host, port, authority, userInfo,
                path == null ? "" : path, query, u.getRef());
    }

    protected int getDefaultPort() {
        return -1;
    }

    protected boolean equals(URL u1, URL u2) {
        return Objects.equals(u1.getRef(), u2.getRef()) && sameFile(u1, u2);
    }

    /** The sum the JVM makes for a host it cannot resolve (fixture {@code UrlOperations}). */
    protected int hashCode(URL u) {
        String protocol = u.getProtocol();
        String host = u.getHost();
        String file = u.getFile();
        String ref = u.getRef();
        int hash = u.getPort() == -1 ? getDefaultPort() : u.getPort();
        if (protocol != null) {
            hash += protocol.hashCode();
        }
        if (host != null) {
            hash += host.toLowerCase(Locale.ROOT).hashCode();
        }
        if (file != null) {
            hash += file.hashCode();
        }
        if (ref != null) {
            hash += ref.hashCode();
        }
        return hash;
    }

    protected boolean sameFile(URL u1, URL u2) {
        // Each URL's own handler names its default (fixture UrlOperations).
        int port1 = u1.getPort() == -1 ? u1.getDefaultPort() : u1.getPort();
        int port2 = u2.getPort() == -1 ? u2.getDefaultPort() : u2.getPort();
        return u1.getProtocol().equalsIgnoreCase(u2.getProtocol())
                && Objects.equals(u1.getFile(), u2.getFile())
                && port1 == port2
                && hostsEqual(u1, u2);
    }

    /** No host is resolved here: two are equal when their names are, without regard to case. */
    protected boolean hostsEqual(URL u1, URL u2) {
        String host = u1.getHost();
        return host == null ? u2.getHost() == null : host.equalsIgnoreCase(u2.getHost());
    }

    protected String toExternalForm(URL u) {
        StringBuilder out = new StringBuilder();
        out.append(u.getProtocol()).append(':');
        String authority = u.getAuthority();
        if (authority != null && !authority.isEmpty()) {
            out.append("//").append(authority);
        }
        // Not the file: the JVM leaves out a context's query here (fixture UrlOperations).
        if (u.getPath() != null) {
            out.append(u.getPath());
        }
        if (u.getQuery() != null) {
            out.append('?').append(u.getQuery());
        }
        if (u.getRef() != null) {
            out.append('#').append(u.getRef());
        }
        return out.toString();
    }

    /** The {@code protocol} is not set: the JVM keeps the one the URL has. */
    protected void setURL(URL u, String protocol, String host, int port, String authority,
            String userInfo, String path, String query, String ref) {
        if (u.handler != this) {
            throw new SecurityException("handler for url different from this handler");
        }
        u.set(host, port, authority, userInfo, path, query, ref);
    }

    @Deprecated
    protected void setURL(URL u, String protocol, String host, int port, String file, String ref) {
        // Nothing is checked, an empty host gives no authority even with a port, and the user
        // information ends at the last '@' (probe UrlWriting).
        String authority = null;
        String userInfo = null;
        if (host != null) {
            if (!host.isEmpty()) {
                authority = port == -1 ? host : host + ":" + port;
            }
            int at = host.lastIndexOf('@');
            if (at >= 0) {
                userInfo = host.substring(0, at);
                host = host.substring(at + 1);
            }
        }
        int mark = file == null ? -1 : file.lastIndexOf('?');
        String path = mark < 0 ? file : file.substring(0, mark);
        String query = mark < 0 ? null : file.substring(mark + 1);
        // The protocol goes on as given: an override of the other setURL sees it (probe
        // UrlWriting).
        setURL(u, protocol, host, port, authority, userInfo, path, query, ref);
    }

    /** A file without an authority, as the {@code jar:} and {@code mailto:} handlers set it. */
    void setFile(URL u, String file, String ref) {
        setSplit(u, "", -1, null, null, file, ref);
    }

    /** Takes {@code file} apart at its last {@code ?}. */
    private void setSplit(URL u, String host, int port, String authority, String userInfo,
            String file, String ref) {
        int mark = file == null ? -1 : file.lastIndexOf('?');
        String path = mark < 0 ? file : file.substring(0, mark);
        String query = mark < 0 ? null : file.substring(mark + 1);
        setURL(u, u.getProtocol(), host, port, authority, userInfo, path, query, ref);
    }
}
