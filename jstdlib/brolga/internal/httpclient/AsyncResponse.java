package brolga.internal.httpclient;

import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * The future of {@code sendAsync} and every future made of it: {@code cancel(true)} on any of them
 * ends the exchange and closes its connection (the {@code sendAsync} page, probe `HcAsync`).
 */
final class AsyncResponse<U> extends CompletableFuture<U> {
    private final Exchange<?> exchange;

    AsyncResponse(Exchange<?> exchange) {
        this.exchange = exchange;
    }

    static CompletionException cancellation() {
        CancellationException cancelled = new CancellationException("Request cancelled");
        cancelled.initCause(new IOException("Request cancelled"));
        return new CompletionException(cancelled);
    }

    /**
     * Completes the future on the common pool, where its dependents then run. A failure is stored
     * wrapped, so that {@code handle} and {@code whenComplete} see a {@code CompletionException}
     * (fixture {@code HttpClientAsync}).
     */
    void settle(U value, Throwable thrown) {
        CompletableFuture.runAsync(() -> {
            if (thrown == null) {
                complete(value);
            } else {
                completeExceptionally(thrown instanceof CompletionException
                        ? thrown : new CompletionException(thrown));
            }
        });
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        if (!mayInterruptIfRunning || isDone()) {
            return super.cancel(mayInterruptIfRunning);
        }
        exchange.cancel();
        completeExceptionally(cancellation());
        return true;
    }

    @Override
    public <V> CompletableFuture<V> newIncompleteFuture() {
        return new AsyncResponse<V>(exchange);
    }

    @Override
    public void obtrudeValue(U value) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void obtrudeException(Throwable thrown) {
        throw new UnsupportedOperationException();
    }
}
