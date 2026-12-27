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
 *  Changed by the brolgac project: renamed from TeaVM's TURLConnection to java.net.URLConnection,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import brolga.internal.net.ContentTypes;

/**
 * A link to what a {@link URL} names, as the JDK API documentation describes it, without
 * {@code getPermission}. Fixture {@code UrlConnectionState} holds what the JVM does where the
 * documentation is silent.
 */
public abstract class URLConnection {
    protected URL url;
    private static boolean defaultAllowUserInteraction;
    private static boolean defaultUseCaches = true;
    /** By protocol in lower case. */
    private static final Map<String, Boolean> PROTOCOL_USE_CACHES = new HashMap<>();
    private static FileNameMap fileNameMap = ContentTypes.BY_NAME;
    protected long ifModifiedSince;
    protected boolean useCaches;
    protected boolean connected;
    protected boolean doOutput;
    protected boolean doInput = true;
    protected boolean allowUserInteraction = defaultAllowUserInteraction;
    private int readTimeout;
    private int connectTimeout;
    /** The request properties in the order they were added, a name and its value side by side. */
    private final List<String> requestNames = new ArrayList<>();
    private final List<String> requestValues = new ArrayList<>();

    protected URLConnection(URL url) {
        this.url = url;
        useCaches = url == null ? defaultUseCaches : getDefaultUseCaches(url.getProtocol());
    }

    public abstract void connect() throws IOException;

    public boolean getAllowUserInteraction() {
        return allowUserInteraction;
    }

    public String getContentEncoding() {
        return getHeaderField("content-encoding");
    }

    public int getContentLength() {
        long length = getContentLengthLong();
        return length > Integer.MAX_VALUE ? -1 : (int) length;
    }

    public long getContentLengthLong() {
        return getHeaderFieldLong("content-length", -1);
    }

    public String getContentType() {
        return getHeaderField("content-type");
    }

    public long getDate() {
        return getHeaderFieldDate("date", 0);
    }

    public static boolean getDefaultAllowUserInteraction() {
        return defaultAllowUserInteraction;
    }

    @Deprecated
    public static String getDefaultRequestProperty(String field) {
        return null;
    }

    public boolean getDefaultUseCaches() {
        return defaultUseCaches;
    }

    public static boolean getDefaultUseCaches(String protocol) {
        Boolean own = PROTOCOL_USE_CACHES.get(protocol.toLowerCase(Locale.ROOT));
        return own == null ? defaultUseCaches : own;
    }

    public boolean getDoInput() {
        return doInput;
    }

    public boolean getDoOutput() {
        return doOutput;
    }

    public long getExpiration() {
        return getHeaderFieldDate("expires", 0);
    }

    public String getHeaderField(int pos) {
        return null;
    }

    public Map<String, List<String>> getHeaderFields() {
        return Collections.emptyMap();
    }

    public Map<String, List<String>> getRequestProperties() {
        checkUnconnected();
        Map<String, List<String>> map = new HashMap<>();
        for (int i = 0; i < requestNames.size(); i++) {
            // Not computeIfAbsent, which links the names of one bucket the other way round.
            List<String> values = map.get(requestNames.get(i));
            if (values == null) {
                values = new ArrayList<>();
                map.put(requestNames.get(i), values);
            }
            values.add(requestValues.get(i));
        }
        map.replaceAll((name, values) -> Collections.unmodifiableList(values));
        return Collections.unmodifiableMap(map);
    }

    /** For the HTTP connection: the request properties in order, each name before its value. */
    public final List<String> __jrtRequestFields() {
        List<String> fields = new ArrayList<>();
        for (int i = 0; i < requestNames.size(); i++) {
            fields.add(requestNames.get(i));
            fields.add(requestValues.get(i));
        }
        return fields;
    }

    public void addRequestProperty(String key, String value) {
        checkUnconnected();
        Objects.requireNonNull(key, "key is null");
        requestNames.add(key);
        requestValues.add(value);
    }

    public String getHeaderField(String key) {
        return null;
    }

    @SuppressWarnings("deprecation")
    public long getHeaderFieldDate(String name, long defaultValue) {
        String date = getHeaderField(name);
        if (date == null) {
            return defaultValue;
        }
        try {
            return Date.parse(date);
        } catch (IllegalArgumentException e) {
            return defaultValue;
        }
    }

    public int getHeaderFieldInt(String name, int defaultValue) {
        try {
            return Integer.parseInt(getHeaderField(name));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public long getHeaderFieldLong(String name, long defaultValue) {
        try {
            return Long.parseLong(getHeaderField(name));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public String getHeaderFieldKey(int n) {
        return null;
    }

    public long getIfModifiedSince() {
        return ifModifiedSince;
    }

    public InputStream getInputStream() throws IOException {
        throw new UnknownServiceException("protocol doesn't support input");
    }

    public long getLastModified() {
        return getHeaderFieldDate("last-modified", 0);
    }

    public OutputStream getOutputStream() throws IOException {
        throw new UnknownServiceException("protocol doesn't support output");
    }

    /** The last of the values under {@code key}, in any case of letters. */
    public String getRequestProperty(String key) {
        checkUnconnected();
        int at = lastRequestProperty(key);
        return at < 0 ? null : requestValues.get(at);
    }

    private int lastRequestProperty(String key) {
        for (int i = requestNames.size() - 1; i >= 0; i--) {
            if (requestNames.get(i).equalsIgnoreCase(key)) {
                return i;
            }
        }
        return -1;
    }

    private void checkUnconnected() {
        if (connected) {
            throw new IllegalStateException("Already connected");
        }
    }

    public URL getURL() {
        return url;
    }

    public boolean getUseCaches() {
        return useCaches;
    }

    public void setAllowUserInteraction(boolean allowuserinteraction) {
        checkUnconnected();
        this.allowUserInteraction = allowuserinteraction;
    }

    public static void setDefaultAllowUserInteraction(boolean defaultallowuserinteraction) {
        defaultAllowUserInteraction = defaultallowuserinteraction;
    }

    @Deprecated
    public static void setDefaultRequestProperty(String key, String value) {
    }

    public void setDefaultUseCaches(boolean defaultusecaches) {
        defaultUseCaches = defaultusecaches;
    }

    public static void setDefaultUseCaches(String protocol, boolean defaultVal) {
        PROTOCOL_USE_CACHES.put(protocol.toLowerCase(Locale.ROOT), defaultVal);
    }

    public void setDoInput(boolean doinput) {
        checkUnconnected();
        this.doInput = doinput;
    }

    public void setDoOutput(boolean dooutput) {
        checkUnconnected();
        this.doOutput = dooutput;
    }

    public void setIfModifiedSince(long ifmodifiedsince) {
        checkUnconnected();
        this.ifModifiedSince = ifmodifiedsince;
    }

    /** Replaces the last value under {@code key}, which keeps its spelling, or adds one. */
    public void setRequestProperty(String key, String value) {
        checkUnconnected();
        Objects.requireNonNull(key, "key cannot be null");
        int at = lastRequestProperty(key);
        if (at < 0) {
            requestNames.add(key);
            requestValues.add(value);
        } else {
            requestValues.set(at, value);
        }
    }

    public void setUseCaches(boolean usecaches) {
        checkUnconnected();
        this.useCaches = usecaches;
    }

    public void setConnectTimeout(int timeout) {
        connectTimeout = checkTimeout(timeout);
    }

    public int getConnectTimeout() {
        return connectTimeout;
    }

    public void setReadTimeout(int timeout) {
        readTimeout = checkTimeout(timeout);
    }

    public int getReadTimeout() {
        return readTimeout;
    }

    private static int checkTimeout(int timeout) {
        if (timeout < 0) {
            throw new IllegalArgumentException("timeout can not be negative");
        }
        return timeout;
    }

    public Object getContent() throws IOException {
        // The stream is asked for first, so that a URL that cannot be read fails as such.
        getInputStream();
        return ContentTypes.handler(getContentType()).getContent(this);
    }

    public Object getContent(Class<?>[] classes) throws IOException {
        getInputStream();
        return ContentTypes.handler(getContentType()).getContent(this, classes);
    }

    public static synchronized void setContentHandlerFactory(ContentHandlerFactory fac) {
        ContentTypes.setFactory(fac);
    }

    public static String guessContentTypeFromName(String fname) {
        return fileNameMap.getContentTypeFor(fname);
    }

    public static String guessContentTypeFromStream(InputStream is) throws IOException {
        return ContentTypes.fromStream(is);
    }

    public static FileNameMap getFileNameMap() {
        return fileNameMap;
    }

    /** {@code null} brings back the library's own table. */
    public static void setFileNameMap(FileNameMap map) {
        fileNameMap = map == null ? ContentTypes.BY_NAME : map;
    }

    @Override
    public String toString() {
        return getClass().getName() + ":" + url;
    }
}
