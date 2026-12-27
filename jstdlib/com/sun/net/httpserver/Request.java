package com.sun.net.httpserver;

import java.net.URI;
import java.util.List;
import java.util.Objects;

public interface Request {
    URI getRequestURI();

    String getRequestMethod();

    Headers getRequestHeaders();

    default Request with(String headerName, List<String> headerValues) {
        Objects.requireNonNull(headerName);
        Objects.requireNonNull(headerValues);
        for (String value : headerValues) {
            Objects.requireNonNull(value);
        }
        Headers added = new Headers();
        added.putAll(getRequestHeaders());
        if (!added.containsKey(headerName)) {
            added.put(headerName, headerValues);
        }
        Headers fixed = new FixedHeaders(added);
        Request original = this;
        return new Request() {
            @Override
            public URI getRequestURI() {
                return original.getRequestURI();
            }

            @Override
            public String getRequestMethod() {
                return original.getRequestMethod();
            }

            @Override
            public Headers getRequestHeaders() {
                return fixed;
            }
        };
    }
}
