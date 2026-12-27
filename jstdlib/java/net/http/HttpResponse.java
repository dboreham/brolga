package java.net.http;

import brolga.internal.httpclient.FileBodies;
import brolga.internal.httpclient.Adapters;
import java.util.stream.Stream;
import java.util.function.Consumer;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.nio.file.OpenOption;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import brolga.internal.httpclient.PushPromises;
import brolga.internal.httpclient.Subscribers;

public interface HttpResponse<T> {
    interface ResponseInfo {
        int statusCode();

        HttpHeaders headers();

        HttpClient.Version version();
    }

    @FunctionalInterface
    interface BodyHandler<T> {
        BodySubscriber<T> apply(ResponseInfo responseInfo);
    }

    interface BodySubscriber<T> extends Flow.Subscriber<List<ByteBuffer>> {
        CompletionStage<T> getBody();
    }

    interface PushPromiseHandler<T> {
        void applyPushPromise(HttpRequest initiatingRequest, HttpRequest pushPromiseRequest,
                Function<BodyHandler<T>, CompletableFuture<HttpResponse<T>>> acceptor);

        static <T> PushPromiseHandler<T> of(
                Function<HttpRequest, BodyHandler<T>> pushPromiseHandler,
                ConcurrentMap<HttpRequest, CompletableFuture<HttpResponse<T>>> pushPromisesMap) {
            return new PushPromises<>(pushPromiseHandler, pushPromisesMap);
        }
    }

    class BodyHandlers {
        private BodyHandlers() {}

        public static BodyHandler<Void> discarding() {
            return info -> BodySubscribers.discarding();
        }

        public static <U> BodyHandler<U> replacing(U value) {
            return info -> BodySubscribers.replacing(value);
        }

        public static BodyHandler<String> ofString(Charset charset) {
            Objects.requireNonNull(charset);
            return info -> BodySubscribers.ofString(charset);
        }

        public static BodyHandler<String> ofString() {
            return info -> BodySubscribers.ofString(Subscribers.charset(info.headers()));
        }

        public static BodyHandler<byte[]> ofByteArray() {
            return info -> BodySubscribers.ofByteArray();
        }

        public static BodyHandler<InputStream> ofInputStream() {
            return info -> BodySubscribers.ofInputStream();
        }

        public static BodyHandler<Path> ofFile(Path file, OpenOption... openOptions) {
            return FileBodies.handler(file, openOptions);
        }

        public static BodyHandler<Path> ofFile(Path file) {
            return FileBodies.handler(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        }

        public static BodyHandler<Path> ofFileDownload(Path directory, OpenOption... openOptions) {
            return FileBodies.download(directory, openOptions);
        }

        public static BodyHandler<Stream<String>> ofLines() {
            return info -> Adapters.lineStream(Subscribers.charset(info.headers()));
        }

        public static BodyHandler<Void> fromLineSubscriber(
                Flow.Subscriber<? super String> subscriber) {
            Objects.requireNonNull(subscriber);
            return info -> Adapters.lines(subscriber, to -> null,
                    Subscribers.charset(info.headers()), null);
        }

        public static <S extends Flow.Subscriber<? super String>, T> BodyHandler<T>
                fromLineSubscriber(S subscriber, Function<? super S, ? extends T> finisher,
                        String lineSeparator) {
            Objects.requireNonNull(subscriber);
            Objects.requireNonNull(finisher);
            if (lineSeparator != null && lineSeparator.isEmpty()) {
                throw new IllegalArgumentException("empty line separator");
            }
            return info -> Adapters.lines(subscriber, finisher,
                    Subscribers.charset(info.headers()), lineSeparator);
        }

        public static BodyHandler<Void> ofByteArrayConsumer(Consumer<Optional<byte[]>> consumer) {
            Objects.requireNonNull(consumer);
            return info -> Adapters.consuming(consumer);
        }

        public static BodyHandler<Flow.Publisher<List<ByteBuffer>>> ofPublisher() {
            return info -> Adapters.publishing();
        }

        public static BodyHandler<Void> fromSubscriber(
                Flow.Subscriber<? super List<ByteBuffer>> subscriber) {
            Objects.requireNonNull(subscriber);
            return info -> Adapters.forwarding(subscriber, to -> null);
        }

        public static <S extends Flow.Subscriber<? super List<ByteBuffer>>, T> BodyHandler<T>
                fromSubscriber(S subscriber, Function<? super S, ? extends T> finisher) {
            Objects.requireNonNull(subscriber);
            Objects.requireNonNull(finisher);
            return info -> Adapters.forwarding(subscriber, finisher);
        }

        public static <T> BodyHandler<T> buffering(BodyHandler<T> downstreamHandler,
                int bufferSize) {
            Objects.requireNonNull(downstreamHandler);
            if (bufferSize <= 0) {
                throw new IllegalArgumentException("must be greater than 0");
            }
            return info -> Adapters.buffering(downstreamHandler.apply(info), bufferSize);
        }

        public static <T> BodyHandler<T> limiting(BodyHandler<T> downstreamHandler,
                long capacity) {
            Objects.requireNonNull(downstreamHandler);
            if (capacity < 0) {
                throw new IllegalArgumentException("capacity must not be negative: " + capacity);
            }
            return info -> Adapters.limiting(downstreamHandler.apply(info), capacity);
        }
    }

    class BodySubscribers {
        private BodySubscribers() {}

        public static BodySubscriber<String> ofString(Charset charset) {
            return Subscribers.text(Objects.requireNonNull(charset));
        }

        public static BodySubscriber<byte[]> ofByteArray() {
            return Subscribers.bytes();
        }

        public static BodySubscriber<InputStream> ofInputStream() {
            return Subscribers.stream();
        }

        public static <U> BodySubscriber<U> replacing(U value) {
            return Subscribers.replacing(value);
        }

        public static BodySubscriber<Void> discarding() {
            return Subscribers.replacing(null);
        }

        public static BodySubscriber<Void> fromSubscriber(
                Flow.Subscriber<? super List<ByteBuffer>> subscriber) {
            return Adapters.forwarding(subscriber, to -> null);
        }

        public static <S extends Flow.Subscriber<? super List<ByteBuffer>>, T> BodySubscriber<T>
                fromSubscriber(S subscriber, Function<? super S, ? extends T> finisher) {
            return Adapters.forwarding(subscriber, finisher);
        }

        public static BodySubscriber<Void> fromLineSubscriber(
                Flow.Subscriber<? super String> subscriber) {
            return Adapters.lines(subscriber, to -> null, StandardCharsets.UTF_8, null);
        }

        public static <S extends Flow.Subscriber<? super String>, T> BodySubscriber<T>
                fromLineSubscriber(S subscriber, Function<? super S, ? extends T> finisher,
                        Charset charset, String lineSeparator) {
            return Adapters.lines(subscriber, finisher, charset, lineSeparator);
        }

        public static BodySubscriber<Path> ofFile(Path file, OpenOption... openOptions) {
            return FileBodies.file(file, openOptions);
        }

        public static BodySubscriber<Path> ofFile(Path file) {
            return FileBodies.file(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        }

        public static BodySubscriber<Void> ofByteArrayConsumer(
                Consumer<Optional<byte[]>> consumer) {
            return Adapters.consuming(consumer);
        }

        public static BodySubscriber<Stream<String>> ofLines(Charset charset) {
            return Adapters.lineStream(charset);
        }

        public static BodySubscriber<Flow.Publisher<List<ByteBuffer>>> ofPublisher() {
            return Adapters.publishing();
        }

        public static <T> BodySubscriber<T> buffering(BodySubscriber<T> downstream,
                int bufferSize) {
            return Adapters.buffering(downstream, bufferSize);
        }

        public static <T, U> BodySubscriber<U> mapping(BodySubscriber<T> upstream,
                Function<? super T, ? extends U> mapper) {
            return Adapters.mapping(upstream, mapper);
        }

        public static <T> BodySubscriber<T> limiting(BodySubscriber<T> downstreamSubscriber,
                long capacity) {
            return Adapters.limiting(downstreamSubscriber, capacity);
        }
    }

    int statusCode();

    default Optional<String> connectionLabel() {
        return Optional.empty();
    }

    HttpRequest request();

    Optional<HttpResponse<T>> previousResponse();

    HttpHeaders headers();

    T body();

    URI uri();

    HttpClient.Version version();
}
