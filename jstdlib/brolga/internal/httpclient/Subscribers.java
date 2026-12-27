package brolga.internal.httpclient;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import brolga.internal.http.Grammar;

/** The subscribers of {@code HttpResponse.BodySubscribers}. */
public final class Subscribers {
    private Subscribers() {}

    /**
     * A subscriber that runs no code of the program's, so the client calls it directly and no
     * executor can keep its calls from it.
     */
    abstract static class Own<T> implements BodySubscriber<T> {
        Flow.Subscription subscription;

        @Override
        public void onSubscribe(Flow.Subscription given) {
            Objects.requireNonNull(given);
            if (subscription != null) {
                given.cancel();
                return;
            }
            subscription = given;
            given.request(first());
        }

        long first() {
            return Long.MAX_VALUE;
        }
    }

    /**
     * The charset the {@code Content-Type} names, or UTF-8. Blanks around the {@code =} hide the
     * parameter, and a value without quotes runs to the end of the field (fixture
     * {@code HttpClientBodies}).
     */
    public static Charset charset(HttpHeaders headers) {
        String type = headers.firstValue("Content-Type").orElse("");
        int at = 0;
        for (String part : Grammar.split(type, ';')) {
            String parameter = part.strip();
            int equals = parameter.indexOf('=');
            if (equals >= 0 && parameter.substring(0, equals).equalsIgnoreCase("charset")) {
                String name = type.substring(type.indexOf('=', at) + 1).strip();
                int quote = name.startsWith("\"") ? name.indexOf('"', 1) : -1;
                if (quote > 0) {
                    name = name.substring(1, quote);
                }
                try {
                    return Charset.forName(name);
                } catch (IllegalArgumentException unknown) {
                    return StandardCharsets.UTF_8;
                }
            }
            at += part.length() + 1;
        }
        return StandardCharsets.UTF_8;
    }

    /** Gathers the whole body and makes {@code T} of it. */
    private static final class Gathered<T> extends Own<T> {
        private final Function<byte[], T> made;
        private final CompletableFuture<T> body = new CompletableFuture<>();
        private final List<byte[]> pieces = new ArrayList<>();
        private long length;

        Gathered(Function<byte[], T> made) {
            this.made = made;
        }

        @Override
        public CompletionStage<T> getBody() {
            return body;
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            for (ByteBuffer buffer : item) {
                byte[] piece = new byte[buffer.remaining()];
                buffer.get(piece);
                pieces.add(piece);
                length += piece.length;
            }
        }

        @Override
        public void onError(Throwable thrown) {
            drop();
            body.completeExceptionally(thrown);
        }

        /**
         * A throw fails the body and reaches the caller. A body longer than an {@code int} fails
         * without a throw, as probed on the JVM; {@code new byte[]} refuses one past the
         * runtime's own array limit.
         */
        @Override
        public void onComplete() {
            if (body.isDone() && pieces.isEmpty()) {
                return;
            }
            try {
                if (length > Integer.MAX_VALUE) {
                    drop();
                    body.completeExceptionally(new IllegalArgumentException("too many bytes"));
                    return;
                }
                byte[] all = new byte[(int) length];
                int at = 0;
                for (byte[] piece : pieces) {
                    System.arraycopy(piece, 0, all, at, piece.length);
                    at += piece.length;
                }
                drop();
                body.complete(made.apply(all));
            } catch (Throwable thrown) {
                drop();
                body.completeExceptionally(thrown);
                throw thrown;
            }
        }

        private void drop() {
            pieces.clear();
            length = 0;
        }
    }

    /**
     * Keeps the buffers as they come and reads them when the body has ended, as the JVM does:
     * a program that was handed the same list finds them unread until then (fixture
     * {@code HttpClientStreams}).
     */
    private static final class Deferred<T> extends Own<T> {
        private final BodySubscriber<T> to;
        private final List<ByteBuffer> kept = new ArrayList<>();

        Deferred(BodySubscriber<T> to) {
            this.to = to;
        }

        @Override
        public CompletionStage<T> getBody() {
            return to.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription given) {
            to.onSubscribe(given);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            kept.addAll(item);
        }

        @Override
        public void onError(Throwable thrown) {
            kept.clear();
            to.onError(thrown);
        }

        @Override
        public void onComplete() {
            to.onNext(kept);
            kept.clear();
            to.onComplete();
        }
    }

    public static BodySubscriber<byte[]> bytes() {
        return new Deferred<>(new Gathered<>(all -> all));
    }

    public static BodySubscriber<String> text(Charset charset) {
        return new Deferred<>(new Gathered<>(all -> new String(all, charset)));
    }

    /** Drops the body and gives {@code value} for it. */
    public static <U> BodySubscriber<U> replacing(U value) {
        return new Own<U>() {
            private final CompletableFuture<U> body = new CompletableFuture<>();

            @Override
            public CompletionStage<U> getBody() {
                return body;
            }

            @Override
            public void onNext(List<ByteBuffer> item) {}

            @Override
            public void onError(Throwable thrown) {
                body.completeExceptionally(thrown);
            }

            @Override
            public void onComplete() {
                body.complete(value);
            }
        };
    }

    public static BodySubscriber<InputStream> stream() {
        return new Streamed();
    }

    /**
     * Hands the body out as it is read, holding one item at a time: the next is asked for when
     * the last has been read.
     */
    private static final class Streamed extends Own<InputStream> {
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition changed = lock.newCondition();
        private final ArrayDeque<ByteBuffer> ready = new ArrayDeque<>();
        private boolean complete;
        private boolean closed;
        private Throwable failure;

        private final InputStream stream = new InputStream() {
            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                Objects.checkFromIndexSize(off, len, b.length);
                return take(b, off, len);
            }

            @Override
            public int available() {
                lock.lock();
                try {
                    return closed || ready.isEmpty() ? 0 : ready.peekFirst().remaining();
                } finally {
                    lock.unlock();
                }
            }

            @Override
            public void close() {
                shut();
            }
        };

        private int take(byte[] b, int off, int len) throws IOException {
            boolean drained = false;
            int count;
            lock.lock();
            try {
                while (true) {
                    if (closed) {
                        throw new IOException("closed");
                    }
                    if (len == 0) {
                        return 0;
                    }
                    ByteBuffer next = ready.peekFirst();
                    if (next != null) {
                        count = Math.min(len, next.remaining());
                        next.get(b, off, count);
                        if (!next.hasRemaining()) {
                            ready.removeFirst();
                            drained = ready.isEmpty();
                        }
                        break;
                    }
                    if (failure != null) {
                        throw new IOException("closed", failure);
                    }
                    if (complete) {
                        return -1;
                    }
                    try {
                        changed.await();
                    } catch (InterruptedException interrupted) {
                        // The documented end of an interrupted read: cancelled and closed.
                        shut();
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    }
                }
            } finally {
                lock.unlock();
            }
            if (drained) {
                subscription.request(1);
            }
            return count;
        }

        private void shut() {
            boolean cancel;
            lock.lock();
            try {
                cancel = !closed && !complete && failure == null && subscription != null;
                closed = true;
                ready.clear();
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (cancel) {
                subscription.cancel();
            }
        }

        @Override
        long first() {
            return 1;
        }

        @Override
        public CompletionStage<InputStream> getBody() {
            return CompletableFuture.completedFuture(stream);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            boolean empty;
            lock.lock();
            try {
                for (ByteBuffer buffer : item) {
                    if (buffer.hasRemaining() && !closed) {
                        ready.addLast(buffer);
                    }
                }
                empty = ready.isEmpty() && !closed;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (empty) {
                subscription.request(1);
            }
        }

        private void end(Throwable thrown) {
            lock.lock();
            try {
                failure = thrown;
                complete = thrown == null;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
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
