package com.sun.net.httpserver;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

import brolga.internal.HeaderAccess;

/**
 * Header names and values. A name is stored with its first ASCII letter in upper case if it
 * starts with one, and every later ASCII letter in lower case (fixture {@code HttpHeaders}).
 */
public class Headers implements Map<String, List<String>> {
    // 32 buckets give the order the JVM writes and prints names in (fixture HttpServerWire).
    final HashMap<String, List<String>> map = new HashMap<>(32);

    static {
        HeaderAccess.headers = new Access();
    }

    private static final class Access extends HeaderAccess {
        @Override
        public Headers fixed(Headers checked) {
            return new FixedHeaders(checked);
        }
    }

    public Headers() {}

    public Headers(Map<String, List<String>> headers) {
        Objects.requireNonNull(headers);
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
    }

    /**
     * The index of the first character a header line can't carry, or the length. A line break is
     * carried only in a value, and only as CR LF before a space or a tab (RFC 9112, 5.2).
     */
    private static int carried(String text, boolean folds) {
        int at = 0;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c <= 0xff && c != '\r' && c != '\n') {
                at++;
            } else if (folds && (text.startsWith("\r\n ", at) || text.startsWith("\r\n\t", at))) {
                at += 3;
            } else {
                break;
            }
        }
        return at;
    }

    /** Refuses a name or a value; the messages are the JVM's (fixture {@code HttpHeaders}). */
    private static void checkText(String text, boolean folds) {
        int at = carried(text, folds);
        if (at == text.length()) {
            return;
        }
        String complaint;
        if (text.charAt(at) > 0xff) {
            complaint = "Illegal character found in header";
        } else if (text.charAt(at) == '\n') {
            complaint = "Illegal LF found in header";
        } else if (!folds || at + 2 >= text.length()) {
            complaint = "Illegal CR found in header";
        } else if (text.charAt(at + 1) != '\n') {
            complaint = "Illegal char found after CR in header";
        } else {
            complaint = "No whitespace found after CRLF in header";
        }
        throw new IllegalArgumentException(complaint);
    }

    /**
     * The form a name is kept and looked up in. A lookup refuses only CR and LF, and only ASCII
     * letters change case (fixture {@code HttpHeaders}).
     */
    private static String stored(String name) {
        StringBuilder stored = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("illegal character in key at index " + i);
            }
            boolean otherCase = i == 0 ? c >= 'a' && c <= 'z' : c >= 'A' && c <= 'Z';
            stored.append(otherCase ? (char) (c ^ 0x20) : c);
        }
        return stored.toString();
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    @Override
    public boolean containsKey(Object key) {
        Objects.requireNonNull(key);
        return key instanceof String name && map.containsKey(stored(name));
    }

    @Override
    public boolean containsValue(Object value) {
        Objects.requireNonNull(value);
        return map.containsValue(value);
    }

    @Override
    public List<String> get(Object key) {
        Objects.requireNonNull(key);
        return map.get(stored((String) key));
    }

    public String getFirst(String key) {
        // Not through get, which a subclass may override (fixture HttpHeaders).
        Objects.requireNonNull(key);
        List<String> values = map.get(stored(key));
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    @Override
    public List<String> put(String key, List<String> value) {
        checkText(key, false);
        for (String text : value) {
            checkText(text, true);
        }
        return map.put(stored(key), value);
    }

    public void add(String key, String value) {
        checkText(key, false);
        checkText(value, true);
        String name = stored(key);
        List<String> values = map.get(name);
        if (values == null) {
            // put appends to a bucket, computeIfAbsent would not (fixture HttpServerWire).
            values = new ArrayList<>();
            map.put(name, values);
        }
        values.add(value);
    }

    public void set(String key, String value) {
        // Through put, which a subclass sees (fixture HttpHeaders); put checks both.
        List<String> only = new ArrayList<>();
        only.add(value);
        put(key, only);
    }

    @Override
    public List<String> remove(Object key) {
        Objects.requireNonNull(key);
        return map.remove(stored((String) key));
    }

    @Override
    public boolean remove(Object key, Object value) {
        Objects.requireNonNull(value);
        return Map.super.remove(key, value);
    }

    @Override
    public void putAll(Map<? extends String, ? extends List<String>> t) {
        for (Map.Entry<? extends String, ? extends List<String>> entry : t.entrySet()) {
            put(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public void replaceAll(
            BiFunction<? super String, ? super List<String>, ? extends List<String>> function) {
        Objects.requireNonNull(function);
        // Each list is checked before it goes in; the earlier ones stay (fixture HttpHeaders).
        map.replaceAll((name, values) -> {
            List<String> replacement = function.apply(name, values);
            for (String text : replacement) {
                checkText(text, true);
            }
            return replacement;
        });
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public Set<String> keySet() {
        return map.keySet();
    }

    @Override
    public Collection<List<String>> values() {
        return map.values();
    }

    @Override
    public Set<Map.Entry<String, List<String>>> entrySet() {
        return map.entrySet();
    }

    @Override
    public boolean equals(Object o) {
        return this == o || map.equals(o);
    }

    @Override
    public int hashCode() {
        return map.hashCode();
    }

    @Override
    public String toString() {
        return "Headers { " + map + " }";
    }

    public static Headers of(String... headers) {
        // The count, then every null, then each pair (fixture HttpHeaders).
        if (headers.length % 2 != 0) {
            throw new IllegalArgumentException(
                    "wrong number, " + headers.length + ", of elements");
        }
        for (String text : headers) {
            Objects.requireNonNull(text);
        }
        Headers made = new Headers();
        for (int i = 0; i < headers.length; i += 2) {
            made.add(headers[i], headers[i + 1]);
        }
        return new FixedHeaders(made);
    }

    public static Headers of(Map<String, List<String>> headers) {
        return new FixedHeaders(new Headers(headers));
    }
}
