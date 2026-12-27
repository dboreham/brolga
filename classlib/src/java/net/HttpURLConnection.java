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
 *  Changed by the brolgac project: renamed from TeaVM's THttpURLConnection to java.net.HttpURLConnection,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.net;

import java.io.IOException;
import java.io.InputStream;
import java.util.Date;

public abstract class HttpURLConnection extends URLConnection {
    protected String method = "GET";
    protected int responseCode = -1;
    protected String responseMessage;
    protected boolean instanceFollowRedirects = followRedirects;
    private static boolean followRedirects = true;
    protected int chunkLength = -1;
    protected int fixedContentLength = -1;
    protected long fixedContentLengthLong = -1;
    private final static int DEFAULT_CHUNK_LENGTH = 4096;

    public final static int HTTP_ACCEPTED = 202;
    public final static int HTTP_BAD_GATEWAY = 502;
    public final static int HTTP_BAD_METHOD = 405;
    public final static int HTTP_BAD_REQUEST = 400;
    public final static int HTTP_CLIENT_TIMEOUT = 408;
    public final static int HTTP_CONFLICT = 409;
    public final static int HTTP_CREATED = 201;
    public final static int HTTP_ENTITY_TOO_LARGE = 413;
    public final static int HTTP_FORBIDDEN = 403;
    public final static int HTTP_GATEWAY_TIMEOUT = 504;
    public final static int HTTP_GONE = 410;
    public final static int HTTP_INTERNAL_ERROR = 500;
    public final static int HTTP_LENGTH_REQUIRED = 411;
    public final static int HTTP_MOVED_PERM = 301;
    public final static int HTTP_MOVED_TEMP = 302;
    public final static int HTTP_MULT_CHOICE = 300;
    public final static int HTTP_NO_CONTENT = 204;
    public final static int HTTP_NOT_ACCEPTABLE = 406;
    public final static int HTTP_NOT_AUTHORITATIVE = 203;
    public final static int HTTP_NOT_FOUND = 404;
    public final static int HTTP_NOT_IMPLEMENTED = 501;
    public final static int HTTP_NOT_MODIFIED = 304;
    public final static int HTTP_OK = 200;
    public final static int HTTP_PARTIAL = 206;
    public final static int HTTP_PAYMENT_REQUIRED = 402;
    public final static int HTTP_PRECON_FAILED = 412;
    public final static int HTTP_PROXY_AUTH = 407;
    public final static int HTTP_REQ_TOO_LONG = 414;
    public final static int HTTP_RESET = 205;
    public final static int HTTP_SEE_OTHER = 303;
    @Deprecated
    public final static int HTTP_SERVER_ERROR = 500;
    public final static int HTTP_USE_PROXY = 305;
    public final static int HTTP_UNAUTHORIZED = 401;
    public final static int HTTP_UNSUPPORTED_TYPE = 415;
    public final static int HTTP_UNAVAILABLE = 503;
    public final static int HTTP_VERSION = 505;

    protected HttpURLConnection(URL url) {
        super(url);
    }

    public abstract void disconnect();

    public abstract boolean usingProxy();

    public InputStream getErrorStream() {
        return null;
    }

    public static boolean getFollowRedirects() {
        return followRedirects;
    }

    public static void setFollowRedirects(boolean auto) {
        followRedirects = auto;
    }

    public boolean getInstanceFollowRedirects() {
        return instanceFollowRedirects;
    }

    public void setInstanceFollowRedirects(boolean followRedirects) {
        instanceFollowRedirects = followRedirects;
    }

    public void setAuthenticator(Authenticator auth) {
        throw new UnsupportedOperationException(
                "Supplying an authenticator is not supported by " + getClass());
    }

    public String getRequestMethod() {
        return method;
    }

    public void setRequestMethod(String method) throws ProtocolException {
        if (connected) {
            throw new ProtocolException("Can't reset method: already connected");
        }
        switch (method) {
            case "GET", "POST", "HEAD", "OPTIONS", "PUT", "DELETE", "TRACE" -> this.method = method;
            case null, default -> throw new ProtocolException("Invalid HTTP method: " + method);
        }
    }

    public int getResponseCode() throws IOException {
        if (responseCode != -1) {
            return responseCode;
        }
        // Asking for the stream makes the connection fetch its answer. A failure there does not
        // count when there is a status line all the same, as with an error status.
        String line = null;
        try {
            getInputStream();
        } catch (IOException | RuntimeException failure) {
            line = getHeaderField(0);
            if (line == null) {
                throw failure;
            }
        }
        if (line == null) {
            line = getHeaderField(0);
        }
        if (line == null || !line.startsWith("HTTP/1.")) {
            return -1;
        }
        int code = line.indexOf(' ');
        if (code < 0) {
            return -1;
        }
        int end = line.indexOf(' ', code + 1);
        if (end >= 0) {
            responseMessage = line.substring(end + 1);
        }
        try {
            responseCode = Integer.parseInt(line.substring(code + 1, end < 0 ? line.length() : end));
        } catch (NumberFormatException e) {
            // No code can be discerned, so it stays -1.
        }
        return responseCode;
    }

    public String getResponseMessage() throws IOException {
        getResponseCode();
        return responseMessage;
    }

    @Override
    @SuppressWarnings("deprecation")
    public long getHeaderFieldDate(String name, long ordinary) {
        String date = getHeaderField(name);
        if (date == null) {
            return ordinary;
        }
        // An HTTP date is in GMT, also in the asctime form, which names no zone (RFC 9110, 5.6.7).
        // So a value without "GMT" gets it at the end, where it outweighs another zone.
        try {
            return Date.parse(date.contains("GMT") ? date : date + " GMT");
        } catch (IllegalArgumentException e) {
            return ordinary;
        }
    }

    public void setFixedLengthStreamingMode(int contentLength) {
        checkFixedLength(contentLength);
        fixedContentLength = contentLength;
    }

    public void setFixedLengthStreamingMode(long contentLength) {
        checkFixedLength(contentLength);
        fixedContentLengthLong = contentLength;
    }

    private void checkFixedLength(long contentLength) {
        if (connected) {
            throw new IllegalStateException("Already connected");
        }
        if (chunkLength != -1) {
            throw new IllegalStateException("Chunked encoding streaming mode set");
        }
        if (contentLength < 0) {
            throw new IllegalArgumentException("invalid content length");
        }
    }

    public void setChunkedStreamingMode(int chunkLength) {
        if (connected) {
            throw new IllegalStateException("Can't set streaming mode: already connected");
        }
        if (fixedContentLength != -1 || fixedContentLengthLong != -1) {
            throw new IllegalStateException("Fixed length streaming mode set");
        }
        this.chunkLength = chunkLength <= 0 ? DEFAULT_CHUNK_LENGTH : chunkLength;
    }
}
