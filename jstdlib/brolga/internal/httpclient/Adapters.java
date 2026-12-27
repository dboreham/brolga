package brolga.internal.httpclient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The subscribers of {@code HttpResponse.BodySubscribers} that run the program's code or stand
 * around another subscriber. Each behaviour is as its method page says and probe `HcStage3` prints.
 */
public final class Adapters {
    private Adapters() {}

    /** A subscriber of the library's around another, which alone may hold code of the program's. */
    interface Around {
        BodySubscriber<?> inner();
    }

    /** Whether the client's own thread may call {@code to}: nothing in it is the program's. */
    static boolean runsNoProgramCode(Object to) {
        while (to instanceof Around around) {
            to = around.inner();
        }
        return to instanceof Subscribers.Own;
    }

    /**
     * Whether the body of {@code to} is completed beside the call of its {@code onComplete}, so
     * that a success may overtake what that call throws.
     */
    static boolean completesBesideItsCall(Object to) {
        while (to instanceof Around around) {
            to = around.inner();
        }
        return to instanceof Forwarding<?, ?>;
    }

    /**
     * The body of {@code to} as the client takes it: a {@code mapping} in it, also inside the
     * library's wrappers, which hand their inner body on, runs its function on {@code executor}.
     */
    @SuppressWarnings("unchecked")
    static <T> CompletionStage<T> bodyOf(BodySubscriber<T> to, Executor executor) {
        if (to instanceof Mapping<?, ?> mapping) {
            return (CompletionStage<T>) mapping.body(executor);
        }
        if (to instanceof Around around && around.inner() != null) {
            return bodyOf((BodySubscriber<T>) around.inner(), executor);
        }
        return to.getBody();
    }

    public static <S extends Flow.Subscriber<? super List<ByteBuffer>>, T> BodySubscriber<T>
            forwarding(S to, Function<? super S, ? extends T> finisher) {
        Objects.requireNonNull(to);
        Objects.requireNonNull(finisher);
        return new Forwarding<>(to, finisher);
    }

    /**
     * Each signal goes to the program's subscriber as it comes, also after the end and with the
     * upstream subscription itself. Fixture {@code HttpClientStreams} walks what a throwing
     * method and a second subscription do.
     */
    private static final class Forwarding<S extends Flow.Subscriber<? super List<ByteBuffer>>, T>
            implements BodySubscriber<T> {
        private final S to;
        /** Completed once the program's subscriber was told that the body is complete. */
        private final CompletableFuture<Void> told = new CompletableFuture<>();
        private final CompletableFuture<T> body = new CompletableFuture<>();
        private Flow.Subscription from;

        Forwarding(S to, Function<? super S, ? extends T> finisher) {
            this.to = to;
            // The finisher runs once, on the common pool, and not after a failure.
            told.<T>thenApplyAsync(ignored -> finisher.apply(to)).whenComplete((value, thrown) -> {
                if (thrown == null) {
                    body.complete(value);
                } else {
                    body.completeExceptionally(thrown);
                }
            });
        }

        @Override
        public CompletionStage<T> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            Objects.requireNonNull(subscription);
            if (from != null) {
                subscription.cancel();
                return;
            }
            from = subscription;
            to.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            Objects.requireNonNull(item);
            try {
                to.onNext(item);
            } catch (Throwable thrown) {
                if (from != null) {
                    from.cancel();
                }
                onError(thrown);
            }
        }

        @Override
        public void onError(Throwable thrown) {
            Objects.requireNonNull(thrown);
            try {
                to.onError(thrown);
            } finally {
                body.completeExceptionally(thrown);
                told.completeExceptionally(thrown);
            }
        }

        @Override
        public void onComplete() {
            try {
                to.onComplete();
            } finally {
                told.complete(null);
            }
        }
    }

    public static BodySubscriber<Void> consuming(Consumer<Optional<byte[]>> consumer) {
        Objects.requireNonNull(consumer);
        return new BodySubscriber<Void>() {
            private final CompletableFuture<Void> body = new CompletableFuture<>();
            private Flow.Subscription from;

            @Override
            public CompletionStage<Void> getBody() {
                return body;
            }

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                if (from != null) {
                    subscription.cancel();
                    return;
                }
                from = subscription;
                subscription.request(1);
            }

            @Override
            public void onNext(List<ByteBuffer> item) {
                for (ByteBuffer buffer : item) {
                    byte[] bytes = new byte[buffer.remaining()];
                    buffer.get(bytes);
                    consumer.accept(Optional.of(bytes));
                }
                from.request(1);
            }

            @Override
            public void onError(Throwable thrown) {
                body.completeExceptionally(thrown);
            }

            @Override
            public void onComplete() {
                try {
                    consumer.accept(Optional.empty());
                    body.complete(null);
                } catch (Throwable thrown) {
                    body.completeExceptionally(thrown);
                }
            }
        };
    }

    public static <T, U> BodySubscriber<U> mapping(BodySubscriber<T> upstream,
            Function<? super T, ? extends U> mapper) {
        return new Mapping<>(Objects.requireNonNull(upstream), Objects.requireNonNull(mapper));
    }

    /**
     * The function is a task of its own on the client's executor, so that one that reads a stream
     * does not keep the client from filling it (the method's page; fixture
     * {@code HttpClientFailures}).
     */
    static final class Mapping<T, U> implements BodySubscriber<U>, Around {
        private final BodySubscriber<T> upstream;
        private final Function<? super T, ? extends U> mapper;

        Mapping(BodySubscriber<T> upstream, Function<? super T, ? extends U> mapper) {
            this.upstream = upstream;
            this.mapper = mapper;
        }

        @Override
        public BodySubscriber<?> inner() {
            return upstream;
        }

        /** The body as the client takes it, with the function run on {@code executor}. */
        CompletionStage<U> body(Executor executor) {
            return bodyOf(upstream, executor).thenApplyAsync(mapper, executor);
        }

        @Override
        public CompletionStage<U> getBody() {
            return upstream.getBody().thenApply(mapper);
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            upstream.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            upstream.onNext(item);
        }

        @Override
        public void onError(Throwable thrown) {
            upstream.onError(thrown);
        }

        @Override
        public void onComplete() {
            upstream.onComplete();
        }
    }

    public static <T> BodySubscriber<T> limiting(BodySubscriber<T> downstream, long capacity) {
        Objects.requireNonNull(downstream);
        if (capacity < 0) {
            throw new IllegalArgumentException("capacity must not be negative: " + capacity);
        }
        return new Limiting<>(downstream, capacity);
    }

    private static final class Limiting<T> implements BodySubscriber<T>, Around {
        private final BodySubscriber<T> downstream;
        private final long capacity;
        private Flow.Subscription from;
        private long left;
        private boolean over;

        Limiting(BodySubscriber<T> downstream, long capacity) {
            this.downstream = downstream;
            this.capacity = capacity;
            left = capacity;
        }

        @Override
        public BodySubscriber<?> inner() {
            return downstream;
        }

        @Override
        public CompletionStage<T> getBody() {
            return downstream.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            if (from != null) {
                subscription.cancel();
                return;
            }
            from = subscription;
            downstream.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            Objects.requireNonNull(item);
            if (over) {
                return;
            }
            for (ByteBuffer buffer : item) {
                if (buffer.remaining() > left) {
                    // The whole item is held back.
                    over = true;
                    from.cancel();
                    downstream.onError(
                            new IOException("body exceeds capacity: " + capacity));
                    return;
                }
                left -= buffer.remaining();
            }
            downstream.onNext(item);
        }

        @Override
        public void onError(Throwable thrown) {
            Objects.requireNonNull(thrown);
            if (!over) {
                over = true;
                downstream.onError(thrown);
            }
        }

        @Override
        public void onComplete() {
            if (!over) {
                over = true;
                downstream.onComplete();
            }
        }
    }

    public static <T> BodySubscriber<T> buffering(BodySubscriber<T> downstream, int size) {
        Objects.requireNonNull(downstream);
        if (size <= 0) {
            throw new IllegalArgumentException("must be greater than 0");
        }
        return new Buffering<>(downstream, size);
    }

    /** Hands on exactly {@code size} bytes at a time, and what is left at the end. */
    private static final class Buffering<T> extends Relay<List<ByteBuffer>, T>
            implements Around {
        private final BodySubscriber<T> downstream;
        private final int size;
        /** What is still to be handed on, each a view of the buffer in {@link #given}. */
        private final ArrayDeque<ByteBuffer> held = new ArrayDeque<>();
        private final ArrayDeque<ByteBuffer> given = new ArrayDeque<>();
        private long bytes;

        Buffering(BodySubscriber<T> downstream, int size) {
            super(downstream);
            this.downstream = downstream;
            this.size = size;
        }

        @Override
        public BodySubscriber<?> inner() {
            return downstream;
        }

        @Override
        public CompletionStage<T> getBody() {
            return downstream.getBody();
        }

        @Override
        void add(ByteBuffer buffer) {
            if (buffer.hasRemaining()) {
                held.addLast(buffer.slice());
                given.addLast(buffer);
                bytes += buffer.remaining();
            }
        }

        @Override
        List<ByteBuffer> poll(boolean last) {
            if (bytes < size && !(last && bytes > 0)) {
                return null;
            }
            List<ByteBuffer> item = new ArrayList<>();
            int wanted = (int) Math.min(size, bytes);
            bytes -= wanted;
            while (wanted > 0) {
                ByteBuffer next = held.peekFirst();
                int count = Math.min(wanted, next.remaining());
                ByteBuffer part = next.slice();
                part.limit(count);
                item.add(part.asReadOnlyBuffer());
                next.position(next.position() + count);
                ByteBuffer whole = given.peekFirst();
                if (!next.hasRemaining()) {
                    held.removeFirst();
                    given.removeFirst();
                } else {
                    // The buffer that was given moves only where it is cut (probe `HcBuffers`).
                    whole.position(Math.min(whole.limit(), whole.position() + count));
                }
                wanted -= count;
            }
            return item;
        }

        @Override
        boolean isDrained() {
            return bytes == 0;
        }
    }

    public static <S extends Flow.Subscriber<? super String>, T> BodySubscriber<T> lines(S to,
            Function<? super S, ? extends T> finisher, Charset charset, String separator) {
        Objects.requireNonNull(to);
        Objects.requireNonNull(finisher);
        Objects.requireNonNull(charset);
        if (separator != null && separator.isEmpty()) {
            throw new IllegalArgumentException("empty line separator");
        }
        return new Lines<>(to, finisher, charset, separator);
    }

    /**
     * Lines as {@code BufferedReader.readLine} cuts them, or at each {@code separator}. What a
     * method of the program's subscriber throws cancels the body and goes no further (fixture
     * {@code HttpClientStreams}).
     */
    private static final class Lines<S extends Flow.Subscriber<? super String>, T>
            extends Relay<String, T> {
        private final S to;
        private final Function<? super S, ? extends T> finisher;
        private final CompletableFuture<T> body = new CompletableFuture<>();
        private final String separator;
        private final CharsetDecoder decoder;
        private final StringBuilder text = new StringBuilder();
        /** The bytes of a character that is not whole yet. */
        private byte[] partial = new byte[0];
        /** Where the next line begins, and how far no end of it was found. */
        private int start;
        private int searched;
        /** A carriage return ended the last line, so a line feed here belongs to it. */
        private boolean afterReturn;
        private boolean flushed;
        /** Set when the program's {@code onSubscribe} threw, which may be before it asked. */
        private boolean unjoined;

        Lines(S to, Function<? super S, ? extends T> finisher, Charset charset, String separator) {
            super(to);
            this.to = to;
            this.finisher = finisher;
            this.separator = separator;
            decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
        }

        @Override
        public CompletionStage<T> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            try {
                super.onSubscribe(subscription);
            } catch (Throwable thrown) {
                unjoined = true;
                throw thrown;
            }
        }

        /** The body of an unjoined subscriber settles without waiting for it to ask. */
        @Override
        public void onComplete() {
            if (unjoined) {
                settle();
            }
            super.onComplete();
        }

        @Override
        void next(String line) {
            try {
                to.onNext(line);
            } catch (Throwable thrown) {
                abandon();
                error(thrown);
            }
        }

        @Override
        void complete() {
            try {
                to.onComplete();
            } catch (Throwable ignored) {
                abandon();
            }
            settle();
        }

        private void settle() {
            if (body.isDone()) {
                return;
            }
            try {
                body.complete(finisher.apply(to));
            } catch (Throwable thrown) {
                // The body fails rather than stay pending.
                body.completeExceptionally(thrown);
            }
        }

        @Override
        void error(Throwable thrown) {
            try {
                to.onError(thrown);
            } catch (Throwable ignored) {
                abandon();
            } finally {
                body.completeExceptionally(thrown);
            }
        }

        @Override
        void add(ByteBuffer buffer) {
            text.delete(0, start);
            searched -= start;
            start = 0;
            decode(buffer, false);
        }

        private void decode(ByteBuffer buffer, boolean last) {
            byte[] joined = new byte[partial.length + buffer.remaining()];
            System.arraycopy(partial, 0, joined, 0, partial.length);
            buffer.get(joined, partial.length, joined.length - partial.length);
            ByteBuffer in = ByteBuffer.wrap(joined);
            CharBuffer out = CharBuffer.allocate(1024);
            boolean more = true;
            while (more) {
                more = decoder.decode(in, out, last).isOverflow();
                take(out);
            }
            if (last) {
                while (decoder.flush(out).isOverflow()) {
                    take(out);
                }
                take(out);
            }
            partial = new byte[in.remaining()];
            in.get(partial);
        }

        private void take(CharBuffer out) {
            out.flip();
            text.append(out.toString());
            out.clear();
        }

        @Override
        String poll(boolean last) {
            if (last && !flushed) {
                flushed = true;
                decode(ByteBuffer.allocate(0), true);
            }
            if (afterReturn && start < text.length()) {
                afterReturn = false;
                if (text.charAt(start) == '\n') {
                    start++;
                    searched = start;
                }
            }
            int end = -1;
            int length = 1;
            if (separator == null) {
                for (int i = searched; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c == '\n' || c == '\r') {
                        end = i;
                        afterReturn = c == '\r';
                        break;
                    }
                }
                searched = end < 0 ? text.length() : searched;
            } else {
                length = separator.length();
                end = text.indexOf(separator, searched);
                if (end < 0) {
                    // The separator may have begun in what is there already.
                    searched = Math.max(start, text.length() - length + 1);
                }
            }
            if (end >= 0) {
                String line = text.substring(start, end);
                start = end + length;
                searched = start;
                return line;
            }
            if (last && start < text.length()) {
                String line = text.substring(start);
                start = text.length();
                searched = start;
                return line;
            }
            return null;
        }

        @Override
        boolean isDrained() {
            if (!flushed) {
                flushed = true;
                decode(ByteBuffer.allocate(0), true);
            }
            return start >= text.length()
                    || afterReturn && start == text.length() - 1 && text.charAt(start) == '\n';
        }
    }

    /** {@code BodySubscribers.ofLines}: the lines of the stream subscriber's stream. */
    public static BodySubscriber<Stream<String>> lineStream(Charset charset) {
        Objects.requireNonNull(charset);
        BodySubscriber<InputStream> stream = Subscribers.stream();
        return new Subscribers.Own<Stream<String>>() {
            @Override
            public CompletionStage<Stream<String>> getBody() {
                return stream.getBody().thenApply(in -> {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(in, charset));
                    return reader.lines().onClose(() -> {
                        try {
                            reader.close();
                        } catch (IOException failed) {
                            throw new UncheckedIOException(failed);
                        }
                    });
                });
            }

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                stream.onSubscribe(subscription);
            }

            @Override
            public void onNext(List<ByteBuffer> item) {
                stream.onNext(item);
            }

            @Override
            public void onError(Throwable thrown) {
                stream.onError(thrown);
            }

            @Override
            public void onComplete() {
                stream.onComplete();
            }
        };
    }

    public static BodySubscriber<Flow.Publisher<List<ByteBuffer>>> publishing() {
        return new Publishing();
    }

    /** The body as a publisher, which one subscriber may take. */
    private static final class Publishing
            implements BodySubscriber<Flow.Publisher<List<ByteBuffer>>>,
                    Flow.Publisher<List<ByteBuffer>> {
        private final ReentrantLock lock = new ReentrantLock();
        /**
         * Completed by {@code onSubscribe}, so that nothing can subscribe before there is a
         * subscription to hand on (fixture {@code HttpClientStreams}).
         */
        private final CompletableFuture<Flow.Publisher<List<ByteBuffer>>> body =
                new CompletableFuture<>();
        private Flow.Subscription from;
        private Flow.Subscriber<? super List<ByteBuffer>> to;
        /** Whether the subscriber has its subscription, after which it may be told of the end. */
        private boolean joined;
        private boolean ended;
        private Throwable failure;

        @Override
        public CompletionStage<Flow.Publisher<List<ByteBuffer>>> getBody() {
            return body;
        }

        @Override
        public void subscribe(Flow.Subscriber<? super List<ByteBuffer>> subscriber) {
            Objects.requireNonNull(subscriber, "subscriber must not be null");
            boolean first;
            lock.lock();
            try {
                first = to == null;
                if (first) {
                    to = subscriber;
                }
            } finally {
                lock.unlock();
            }
            if (first) {
                join();
                return;
            }
            subscriber.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {}

                @Override
                public void cancel() {}
            });
            subscriber.onError(
                    new IllegalStateException("This publisher has already one subscriber"));
        }

        /** Hands the subscription over, and an end that came before. */
        private void join() {
            to.onSubscribe(from);
            boolean over;
            lock.lock();
            try {
                joined = true;
                over = ended;
            } finally {
                lock.unlock();
            }
            if (over) {
                tell();
            }
        }

        private void tell() {
            if (failure == null) {
                to.onComplete();
            } else {
                to.onError(failure);
            }
        }

        private void end(Throwable thrown) {
            boolean now;
            lock.lock();
            try {
                if (ended) {
                    return;
                }
                ended = true;
                failure = thrown;
                now = joined;
            } finally {
                lock.unlock();
            }
            if (now) {
                tell();
            }
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            lock.lock();
            try {
                if (from != null) {
                    subscription.cancel();
                    return;
                }
                from = subscription;
            } finally {
                lock.unlock();
            }
            body.complete(this);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            to.onNext(item);
        }

        @Override
        public void onError(Throwable thrown) {
            end(Objects.requireNonNull(thrown));
        }

        @Override
        public void onComplete() {
            end(null);
        }
    }
}
