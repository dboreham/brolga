package com.sun.net.httpserver;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Headers that can't be changed, neither through a method nor through a view or a list. Every
 * mutator throws, also one that would change nothing.
 */
final class FixedHeaders extends Headers {
    FixedHeaders(Headers source) {
        for (Map.Entry<String, List<String>> entry : source.map.entrySet()) {
            map.put(entry.getKey(),
                    Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
        }
    }

    private static UnsupportedOperationException refused() {
        return new UnsupportedOperationException("unsupported operation");
    }

    @Override
    public List<String> put(String key, List<String> value) {
        throw refused();
    }

    @Override
    public void add(String key, String value) {
        throw refused();
    }

    @Override
    public void set(String key, String value) {
        throw refused();
    }

    @Override
    public List<String> remove(Object key) {
        throw refused();
    }

    @Override
    public void putAll(Map<? extends String, ? extends List<String>> t) {
        throw refused();
    }

    @Override
    public void clear() {
        throw refused();
    }

    @Override
    public boolean remove(Object key, Object value) {
        throw refused();
    }

    @Override
    public List<String> putIfAbsent(String key, List<String> value) {
        throw refused();
    }

    @Override
    public List<String> replace(String key, List<String> value) {
        throw refused();
    }

    @Override
    public boolean replace(String key, List<String> oldValue, List<String> newValue) {
        throw refused();
    }

    @Override
    public void replaceAll(
            BiFunction<? super String, ? super List<String>, ? extends List<String>> function) {
        throw refused();
    }

    @Override
    public List<String> compute(String key,
            BiFunction<? super String, ? super List<String>, ? extends List<String>> remapping) {
        throw refused();
    }

    @Override
    public List<String> computeIfAbsent(String key,
            Function<? super String, ? extends List<String>> mapping) {
        throw refused();
    }

    @Override
    public List<String> computeIfPresent(String key,
            BiFunction<? super String, ? super List<String>, ? extends List<String>> remapping) {
        throw refused();
    }

    @Override
    public List<String> merge(String key, List<String> value,
            BiFunction<? super List<String>, ? super List<String>, ? extends List<String>> remapping) {
        throw refused();
    }

    @Override
    public Set<String> keySet() {
        return Collections.unmodifiableSet(map.keySet());
    }

    @Override
    public Collection<List<String>> values() {
        return Collections.unmodifiableCollection(map.values());
    }

    @Override
    public Set<Map.Entry<String, List<String>>> entrySet() {
        return Collections.unmodifiableMap(map).entrySet();
    }
}
