package java.net.http;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.function.BiPredicate;

public final class HttpHeaders {
    private final Map<String, List<String>> headers;

    private HttpHeaders(Map<String, List<String>> headers) {
        this.headers = Collections.unmodifiableMap(headers);
    }

    public Optional<String> firstValue(String name) {
        List<String> values = allValues(name);
        return values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
    }

    public OptionalLong firstValueAsLong(String name) {
        Optional<String> value = firstValue(name);
        return value.isPresent() ? OptionalLong.of(Long.parseLong(value.get()))
                : OptionalLong.empty();
    }

    public List<String> allValues(String name) {
        List<String> values = headers.get(Objects.requireNonNull(name));
        return values == null ? List.of() : values;
    }

    public Map<String, List<String>> map() {
        return headers;
    }

    @Override
    public final boolean equals(Object obj) {
        return obj instanceof HttpHeaders other && headers.equals(other.headers);
    }

    /** As a map's, with the names in lower case (probe `HcRequests`, "of hash value"). */
    @Override
    public final int hashCode() {
        int hash = 0;
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            hash += header.getKey().toLowerCase(Locale.ROOT).hashCode()
                    ^ header.getValue().hashCode();
        }
        return hash;
    }

    @Override
    public String toString() {
        return super.toString() + " { " + headers + " }";
    }

    public static HttpHeaders of(Map<String, List<String>> headerMap,
            BiPredicate<String, String> filter) {
        Objects.requireNonNull(headerMap);
        Objects.requireNonNull(filter);
        TreeMap<String, List<String>> kept = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        TreeMap<String, String> seen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, List<String>> header : headerMap.entrySet()) {
            String name = header.getKey().strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("empty key");
            }
            if (seen.put(name, name) != null) {
                throw new IllegalArgumentException("duplicate key: " + name);
            }
            List<String> values = new ArrayList<>();
            for (String raw : header.getValue()) {
                String value = raw.strip();
                if (filter.test(name, value)) {
                    values.add(value);
                }
            }
            if (!values.isEmpty()) {
                kept.put(name, Collections.unmodifiableList(values));
            }
        }
        return new HttpHeaders(kept);
    }
}
