package com.sun.net.httpserver;

import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

public abstract class Filter {
    protected Filter() {}

    public static class Chain {
        private final Iterator<Filter> filters;
        private final HttpHandler handler;

        public Chain(List<Filter> filters, HttpHandler handler) {
            this.filters = filters.iterator();
            this.handler = handler;
        }

        public void doFilter(HttpExchange exchange) throws IOException {
            Objects.requireNonNull(exchange);
            if (filters.hasNext()) {
                filters.next().doFilter(exchange, this);
            } else {
                handler.handle(exchange);
            }
        }
    }

    public abstract void doFilter(HttpExchange exchange, Chain chain) throws IOException;

    public abstract String description();

    public static Filter beforeHandler(String description, Consumer<HttpExchange> operation) {
        Objects.requireNonNull(description);
        Objects.requireNonNull(operation);
        return new Filter() {
            @Override
            public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                Objects.requireNonNull(exchange);
                operation.accept(exchange);
                chain.doFilter(exchange);
            }

            @Override
            public String description() {
                return description;
            }
        };
    }

    public static Filter afterHandler(String description, Consumer<HttpExchange> operation) {
        Objects.requireNonNull(description);
        Objects.requireNonNull(operation);
        return new Filter() {
            @Override
            public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                Objects.requireNonNull(exchange);
                chain.doFilter(exchange);
                operation.accept(exchange);
            }

            @Override
            public String description() {
                return description;
            }
        };
    }

    public static Filter adaptRequest(String description, UnaryOperator<Request> requestOperator) {
        Objects.requireNonNull(description);
        Objects.requireNonNull(requestOperator);
        return new Filter() {
            @Override
            public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                Objects.requireNonNull(exchange);
                chain.doFilter(new AdaptedExchange(exchange, requestOperator.apply(exchange)));
            }

            @Override
            public String description() {
                return description;
            }
        };
    }
}
