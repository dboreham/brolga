package brolga.internal.httpclient;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Flow;
import java.util.function.Supplier;

/** The request bodies of {@code HttpRequest.BodyPublishers}: each subscription starts anew. */
public final class Publishers {
    private static final int CHUNK = 16384;

    private Publishers() {}

    /** A publisher that runs no code of the program's, so it needs no executor. */
    abstract static class Own implements HttpRequest.BodyPublisher {}

    /** The bytes of one subscription, piece by piece. */
    private interface Source {
        /** The next piece, or null at the end. */
        ByteBuffer next() throws IOException;

        /** False once it is known that nothing is left. */
        default boolean more() {
            return true;
        }

        default void close() {}
    }

    private interface Opener {
        Source open() throws IOException;
    }

    /** A publisher that hands out what was asked for on the thread that asks. */
    private static final class Pulled extends Own {
        private final long length;
        private final Opener opener;

        Pulled(long length, Opener opener) {
            this.length = length;
            this.opener = opener;
        }

        @Override
        public long contentLength() {
            return length;
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            Objects.requireNonNull(subscriber);
            subscriber.onSubscribe(new Pull(subscriber, opener));
        }
    }

    private static final class Pull implements Flow.Subscription {
        private final Flow.Subscriber<? super ByteBuffer> subscriber;
        private final Opener opener;
        private Source source;
        private long demand;
        private boolean emitting;
        private boolean over;
        private boolean closed;

        Pull(Flow.Subscriber<? super ByteBuffer> subscriber, Opener opener) {
            this.subscriber = subscriber;
            this.opener = opener;
        }

        @Override
        public void request(long n) {
            synchronized (this) {
                if (over) {
                    return;
                }
                if (n > 0) {
                    demand += Math.min(n, Long.MAX_VALUE - demand);
                    if (emitting) {
                        return;
                    }
                    emitting = true;
                }
            }
            if (n <= 0) {
                cancel();
                subscriber.onError(
                        new IllegalArgumentException("non-positive subscription request: " + n));
                return;
            }
            emit();
        }

        private void emit() {
            try {
                if (source == null) {
                    Source opened = opener.open();
                    synchronized (this) {
                        source = opened;
                    }
                }
                while (true) {
                    boolean cancelled;
                    synchronized (this) {
                        cancelled = over;
                        if (!over && demand == 0) {
                            emitting = false;
                            return;
                        }
                        demand--;
                    }
                    if (cancelled) {
                        // A cancel that came while the source opened found nothing to close.
                        cancel();
                        return;
                    }
                    ByteBuffer next = source.next();
                    if (next != null) {
                        subscriber.onNext(next);
                    }
                    if (next == null || !source.more()) {
                        boolean report;
                        synchronized (this) {
                            report = !over;
                        }
                        cancel();
                        if (report) {
                            subscriber.onComplete();
                        }
                        return;
                    }
                }
            } catch (Throwable thrown) {
                cancel();
                subscriber.onError(thrown);
            }
        }

        @Override
        public void cancel() {
            synchronized (this) {
                over = true;
                if (source != null && !closed) {
                    closed = true;
                    source.close();
                }
            }
        }
    }

    private static ByteBuffer copy(byte[] from, int offset, int length) {
        byte[] piece = new byte[length];
        System.arraycopy(from, offset, piece, 0, length);
        return ByteBuffer.wrap(piece);
    }

    public static HttpRequest.BodyPublisher bytes(byte[] buf, int offset, int length) {
        Objects.requireNonNull(buf);
        return new Pulled(length, () -> new Source() {
            private int sent;

            @Override
            public ByteBuffer next() {
                if (sent == length) {
                    return null;
                }
                int count = Math.min(CHUNK, length - sent);
                ByteBuffer piece = copy(buf, offset + sent, count);
                sent += count;
                return piece;
            }

            @Override
            public boolean more() {
                return sent < length;
            }
        });
    }

    private static Source reading(InputStream in) {
        return new Source() {
            @Override
            public ByteBuffer next() throws IOException {
                byte[] piece = new byte[CHUNK];
                int count;
                do {
                    try {
                        count = in.read(piece);
                    } catch (IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                } while (count == 0);
                return count < 0 ? null : ByteBuffer.wrap(piece, 0, count);
            }

            @Override
            public void close() {
                try {
                    in.close();
                } catch (IOException failed) {
                    throw new UncheckedIOException(failed);
                }
            }
        };
    }

    public static HttpRequest.BodyPublisher stream(Supplier<? extends InputStream> supplier) {
        Objects.requireNonNull(supplier);
        return new Pulled(-1, () -> {
            InputStream in = supplier.get();
            if (in == null) {
                throw new IOException("streamSupplier returned null");
            }
            return reading(in);
        });
    }

    public static HttpRequest.BodyPublisher file(Path path) throws FileNotFoundException {
        Objects.requireNonNull(path);
        long size;
        try {
            size = Files.size(path);
        } catch (IOException missing) {
            throw new FileNotFoundException(path + " not found");
        }
        return new Pulled(size, () -> reading(Files.newInputStream(path)));
    }

    public static HttpRequest.BodyPublisher arrays(Iterable<byte[]> arrays) {
        Objects.requireNonNull(arrays);
        return new Pulled(-1, () -> {
            Iterator<byte[]> pieces = arrays.iterator();
            return () -> {
                while (pieces.hasNext()) {
                    byte[] piece = pieces.next();
                    if (piece.length > 0) {
                        return copy(piece, 0, piece.length);
                    }
                }
                return null;
            };
        });
    }

    /** The program's publisher with a length, or -1. */
    public static HttpRequest.BodyPublisher from(
            Flow.Publisher<? extends ByteBuffer> publisher, long length) {
        Objects.requireNonNull(publisher);
        return new HttpRequest.BodyPublisher() {
            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                publisher.subscribe(subscriber);
            }
        };
    }

    public static HttpRequest.BodyPublisher concat(List<HttpRequest.BodyPublisher> parts) {
        return new HttpRequest.BodyPublisher() {
            @Override
            public long contentLength() {
                long total = 0;
                for (HttpRequest.BodyPublisher part : parts) {
                    long length = part.contentLength();
                    if (length < 0 || length > Long.MAX_VALUE - total) {
                        return -1;
                    }
                    total += length;
                }
                return total;
            }

            @Override
            public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                Objects.requireNonNull(subscriber);
                subscriber.onSubscribe(new Joined(parts, subscriber));
            }
        };
    }

    /** Subscribes to one part after the other, passing the demand on. */
    private static final class Joined implements Flow.Subscription, Flow.Subscriber<ByteBuffer> {
        private final List<HttpRequest.BodyPublisher> parts;
        private final Flow.Subscriber<? super ByteBuffer> down;
        private Flow.Subscription part;
        private int next;
        private long demand;
        private boolean subscribing;
        private boolean over;

        Joined(List<HttpRequest.BodyPublisher> parts, Flow.Subscriber<? super ByteBuffer> down) {
            this.parts = parts;
            this.down = down;
        }

        @Override
        public void request(long n) {
            if (over) {
                return;
            }
            if (n <= 0) {
                cancel();
                down.onError(
                        new IllegalArgumentException("non-positive subscription request: " + n));
                return;
            }
            demand += Math.min(n, Long.MAX_VALUE - demand);
            if (part != null) {
                part.request(n);
            } else {
                advance();
            }
        }

        private void advance() {
            if (!subscribing && !over) {
                subscribing = true;
                parts.get(next++).subscribe(this);
            }
        }

        @Override
        public void cancel() {
            over = true;
            if (part != null) {
                part.cancel();
            }
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            part = subscription;
            subscribing = false;
            if (over) {
                subscription.cancel();
            } else if (demand > 0) {
                subscription.request(demand);
            }
        }

        @Override
        public void onNext(ByteBuffer item) {
            if (demand != Long.MAX_VALUE) {
                demand--;
            }
            down.onNext(item);
        }

        @Override
        public void onError(Throwable thrown) {
            over = true;
            down.onError(thrown);
        }

        @Override
        public void onComplete() {
            part = null;
            if (over) {
                return;
            }
            if (next == parts.size()) {
                over = true;
                down.onComplete();
            } else if (demand > 0) {
                advance();
            }
        }
    }
}
