package com.sun.net.httpserver;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Predicate;

public final class HttpHandlers {
    private HttpHandlers() {}

    public static HttpHandler handleOrElse(Predicate<Request> handlerTest, HttpHandler handler,
            HttpHandler fallbackHandler) {
        Objects.requireNonNull(handlerTest);
        Objects.requireNonNull(handler);
        Objects.requireNonNull(fallbackHandler);
        return exchange -> {
            Objects.requireNonNull(exchange);
            if (handlerTest.test(exchange)) {
                handler.handle(exchange);
            } else {
                fallbackHandler.handle(exchange);
            }
        };
    }

    public static HttpHandler of(int statusCode, Headers headers, String body) {
        if (statusCode < 100 || statusCode > 999) {
            throw new IllegalArgumentException("statusCode must be 3-digit: " + statusCode);
        }
        Objects.requireNonNull(headers);
        Objects.requireNonNull(body);
        Headers effective = new Headers(headers);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                byte[] discarded = new byte[4096];
                while (in.read(discarded) >= 0) {
                    // The body is read and dropped.
                }
            }
            exchange.getResponseHeaders().putAll(effective);
            // A HEAD response states the length of the body it leaves out (fixture
            // HttpServerWire).
            boolean head = exchange.getRequestMethod().equals("HEAD");
            if (head) {
                exchange.getResponseHeaders().set("Content-length",
                        Integer.toString(bytes.length));
            }
            boolean empty = head || bytes.length == 0;
            exchange.sendResponseHeaders(statusCode, empty ? -1 : bytes.length);
            if (!empty) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        };
    }
}
