package brolga.internal.httpclient;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import brolga.internal.http.Grammar;
import brolga.internal.http.Malformed;

/**
 * One {@code send} or {@code sendAsync}, with the requests its redirects make. Its virtual thread
 * takes a connection, writes the request head and reads the answer; a second one writes a request
 * body, so that an early answer is read. A body that nothing asks for keeps no thread. Code of the
 * program's runs on the client's executor and never decides when the exchange can end:
 * {@link #fail} completes the response and closes the connection from any thread.
 */
final class Exchange<T> implements Runnable {
    /** How long delivery waits for demand before it gives up its thread, in nanoseconds. */
    private static final long PARK_AFTER = 100_000_000L;
    /** How long a body waits for {@code 100 Continue} before it goes anyway (probe `Ec`). */
    private static final long CONTINUE_AFTER = 5_000_000_000L;
    /** The longest body that is read for its connection's sake alone. */
    private static final int MOST_UNREAD = 1024;

    private final Client client;
    private final HttpResponse.BodyHandler<T> handler;
    CompletableFuture<HttpResponse<T>> response = new CompletableFuture<>();

    /** The request now under way. */
    private Message message;
    /** The answers that redirected to it, the latest of them first in the chain. */
    private Response<T> previous;
    private byte[] asked;
    /** The part of the first request's time limit that asking took, in nanoseconds. */
    private long spent;
    private Throwable unanswered;
    /** The time limit of the request now under way, or null. */
    private CompletableFuture<Void> timer;
    /** The upload of the latest request, which may still wait for {@code 100 Continue}. */
    private Upload waiting;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private Throwable failure;
    private Connection connection;
    private boolean connecting;
    /** Whether the exchange's own thread is done. */
    private boolean ran;
    /** A delivery that waits for demand without a thread. */
    private Delivery parked;

    /** The body's subscriber once it has been subscribed. */
    private Flow.Subscriber<List<ByteBuffer>> subscriber;
    /** Whether a call of the subscriber's is running on the executor. */
    private boolean subscriberBusy;
    /** Whether the subscriber still has to hear of the failure. */
    private boolean errorOwed;
    private boolean completed;
    private long demand;
    private boolean cancelled;
    /** Completed once a subscriber's {@code onComplete} has returned. */
    private final CompletableFuture<Void> completeReturned = new CompletableFuture<>();

    Exchange(Client client, HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        this.client = client;
        this.handler = handler;
        message = new Message(request, client::route);
    }

    /**
     * Makes {@link #response} the cancellable one, before the exchange starts. Named apart from
     * the constructor so that a program that only calls {@code send} links no part of it.
     */
    void cancellable() {
        response = new AsyncResponse<HttpResponse<T>>(this);
    }

    static long nanos(Duration duration) {
        long most = Long.MAX_VALUE / 1_000_000_000L - 1;
        if (duration.getSeconds() >= most) {
            return Long.MAX_VALUE / 2;
        }
        return duration.getSeconds() <= -most ? 0 : duration.toNanos();
    }

    /**
     * For {@code send}, whose first request the cookie handler is asked about on the caller's
     * thread (probe `HcCookie3`). What it answers or throws is kept for the exchange.
     */
    void askCookies() {
        if (client.cookies != null && message.scheme.equalsIgnoreCase("http")) {
            long from = System.nanoTime();
            try {
                asked = client.cookies.head(message);
            } catch (Throwable failed) {
                unanswered = failed;
            }
            spent = System.nanoTime() - from;
        }
    }

    void start() {
        Thread.ofVirtual().start(this);
    }

    @Override
    public void run() {
        boolean done = true;
        try {
            done = exchange();
        } catch (Throwable thrown) {
            failed(thrown);
        } finally {
            disarm();
            if (waiting != null) {
                waiting.neverStart();
            }
            if (done) {
                finishRun();
            }
        }
    }

    private void failed(Throwable thrown) {
        fail(thrown instanceof Malformed ? new ProtocolException(thrown.getMessage()) : thrown);
    }

    /** Starts the time limit of the request now under way. */
    private void arm() {
        Duration limit = message.timeout;
        if (limit == null) {
            return;
        }
        CompletableFuture<Void> armed = new CompletableFuture<>();
        armed.whenComplete((ignored, expired) -> {
            if (expired != null) {
                timedOut(armed);
            }
        });
        lock.lock();
        try {
            timer = armed;
        } finally {
            lock.unlock();
        }
        armed.orTimeout(nanos(limit) - spent, TimeUnit.NANOSECONDS);
        spent = 0;
    }

    private void disarm() {
        CompletableFuture<Void> armed;
        lock.lock();
        try {
            armed = timer;
            timer = null;
        } finally {
            lock.unlock();
        }
        if (armed != null) {
            armed.complete(null);
        }
    }

    /** Completes the response, which for {@code sendAsync} happens on the common pool. */
    private void settle(HttpResponse<T> value, Throwable thrown) {
        if (response instanceof AsyncResponse<HttpResponse<T>> async) {
            async.settle(value, thrown);
        } else if (thrown == null) {
            response.complete(value);
        } else {
            response.completeExceptionally(thrown);
        }
    }

    /** What {@code cancel(true)} does to the future of {@code sendAsync} or one made of it. */
    void cancel() {
        if (response.isDone()) {
            return;
        }
        CompletionException cancelled = AsyncResponse.cancellation();
        response.completeExceptionally(cancelled);
        fail(cancelled.getCause().getCause());
    }

    private void finishRun() {
        Connection held;
        boolean tell;
        Throwable why;
        lock.lock();
        try {
            held = connection;
            connection = null;
            ran = true;
            why = failure;
            tell = why != null && errorOwed && !subscriberBusy;
            errorOwed &= !tell;
        } finally {
            lock.unlock();
        }
        if (held != null) {
            held.close();
        }
        if (tell) {
            tellError(why);
        }
        response.whenComplete((answer, thrown) -> client.over(this));
    }

    /**
     * Ends the exchange from any thread: the response fails if it has not come, and the socket
     * is closed, which ends every read and write. Once the connection was given back, only the
     * response is left to fail.
     */
    void fail(Throwable thrown) {
        fail(thrown, true);
    }

    /** As above; a subscriber whose own body failed is not told (fixture
     * {@code HttpClientFailures}). */
    private void fail(Throwable thrown, boolean tellSubscriber) {
        Connection held;
        boolean tell;
        lock.lock();
        try {
            if (failure != null) {
                return;
            }
            failure = thrown;
            // A subscriber that cancelled and has not completed its body hears of it too (probe
            // `HcCore2`, "shutdownNow").
            errorOwed = tellSubscriber && subscriber != null && !completed;
            tell = errorOwed && ran && !subscriberBusy;
            errorOwed &= !tell;
            parked = null;
            held = connection;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        if (held != null) {
            held.close();
        }
        if (tell) {
            tellError(thrown);
        }
        settle(null, thrown);
        response.whenComplete((answer, problem) -> client.over(this));
    }

    /** A timer that fires late, when another request is under way, ends nothing. */
    private void timedOut(CompletableFuture<Void> expired) {
        boolean early;
        lock.lock();
        try {
            if (timer != expired) {
                return;
            }
            early = connecting;
        } finally {
            lock.unlock();
        }
        if (early) {
            fail(connectTimedOut());
        } else {
            fail(new HttpTimeoutException("request timed out"));
        }
    }

    private static HttpConnectTimeoutException connectTimedOut() {
        HttpConnectTimeoutException late =
                new HttpConnectTimeoutException("HTTP connect timed out");
        late.initCause(new ConnectException("HTTP connect timed out"));
        return late;
    }

    private void check() throws Throwable {
        lock.lock();
        try {
            if (failure != null) {
                throw failure;
            }
        } finally {
            lock.unlock();
        }
    }

    private void adopt(Connection taken) throws Throwable {
        lock.lock();
        try {
            if (failure == null) {
                connection = taken;
                return;
            }
        } finally {
            lock.unlock();
        }
        taken.close();
        check();
    }

    private Connection connect(String key) throws Throwable {
        Connection fresh = new Connection(client.pool, key, client.nextLabel());
        lock.lock();
        try {
            connecting = true;
        } finally {
            lock.unlock();
        }
        adopt(fresh);
        boolean created = false;
        try {
            InetSocketAddress proxy = message.proxy;
            String name = proxy != null ? proxy.getHostString() : message.host;
            if (name.startsWith("[")) {
                name = name.substring(1, name.length() - 1);
            }
            int millis = client.connectTimeout()
                    .map(limit -> (int) Math.max(1,
                            Math.min(nanos(limit) / 1_000_000, Integer.MAX_VALUE)))
                    .orElse(0);
            InetAddress address = proxy != null && !proxy.isUnresolved()
                    ? proxy.getAddress() : InetAddress.getByName(name);
            fresh.create();
            created = true;
            fresh.open(address, proxy != null ? proxy.getPort() : message.port, millis);
        } catch (SocketTimeoutException late) {
            check();
            throw connectTimedOut();
        } catch (UnknownHostException | ConnectException refused) {
            check();
            ConnectException failed = new ConnectException();
            failed.initCause(refused);
            throw failed;
        } catch (SocketException other) {
            check();
            if (!created) {
                throw other;
            }
            ConnectException failed = new ConnectException(other.getMessage());
            failed.initCause(other);
            throw failed;
        }
        lock.lock();
        try {
            connecting = false;
        } finally {
            lock.unlock();
        }
        return fresh;
    }

    /**
     * Sends, follows redirects and delivers the last answer. False while delivery waits for demand
     * without this thread.
     */
    private boolean exchange() throws Throwable {
        Authentication.Attempts login = client.authentication == null
                ? null : client.authentication.attempts();
        for (int sends = 1, followed = 0;; sends++) {
            Message current = message;
            if (!current.scheme.equalsIgnoreCase("http")) {
                // The one place that knows there is no TLS. Nothing is refused at build time.
                throw new IOException("https is not supported yet");
            }
            if (current.port > 65535) {
                throw new IllegalArgumentException("port out of range:" + current.port);
            }
            // The handler may have used up the limit before anything was sent (probe
            // `HcReview`, "slow get").
            if (current.timeout != null && spent >= nanos(current.timeout)) {
                throw connectTimedOut();
            }
            arm();
            byte[] head = current.head;
            if (client.cookies != null) {
                if (sends == 1 && unanswered != null) {
                    throw unanswered;
                }
                head = sends == 1 && asked != null ? asked : client.cookies.head(current);
            }
            if (login != null) {
                head = login.sign(current, head);
            }
            InetSocketAddress proxy = current.proxy;
            String key = proxy != null ? "proxy " + proxy
                    : current.host + ":" + current.port;
            Connection used;
            Upload upload;
            boolean again = false;
            while (true) {
                used = again ? null : client.pool.take(key);
                if (used == null) {
                    used = connect(key);
                } else {
                    adopt(used);
                }
                if (!used.ask()) {
                    // Nothing was sent, so any method may go on another connection.
                    giveUp(used);
                    check();
                    continue;
                }
                upload = current.length == 0 ? null : new Upload(used, current);
                waiting = upload;
                IOException broken = null;
                boolean begun = false;
                try {
                    used.write(head, 0, head.length);
                    if (upload != null) {
                        if (current.expectContinue) {
                            upload.startLater(CONTINUE_AFTER);
                        } else {
                            upload.start();
                        }
                    }
                    begun = used.awaitAnswer();
                } catch (IOException failed) {
                    broken = failed;
                }
                if (begun) {
                    break;
                }
                check();
                // No byte of an answer: a GET or HEAD is sent once more (probe `HcConnections`).
                boolean may = current.method.equals("GET") || current.method.equals("HEAD")
                        || Boolean.getBoolean("jdk.httpclient.enableAllMethodRetry");
                if (again || !may) {
                    throw new IOException("HTTP/1.1 header parser received no bytes",
                            broken != null ? broken
                                    : new EOFException("EOF reached while reading"));
                }
                again = true;
                if (upload != null) {
                    upload.neverStart();
                }
                giveUp(used);
            }

            AnswerReader reader = new AnswerReader(used);
            long mostInterim = Settings.limit("jdk.httpclient.maxNonFinalResponses", 8);
            AnswerReader.Head answer = reader.readHead();
            for (int interim = 1; answer.status < 200; interim++) {
                if (answer.status == 101) {
                    throw new Malformed("Unexpected 101 response, when not upgrading");
                }
                if (interim > mostInterim) {
                    throw new Malformed("Too many interim responses received: " + interim + " > "
                            + mostInterim);
                }
                if (answer.status == 100 && upload != null && current.expectContinue) {
                    upload.start();
                }
                answer = reader.readHead();
            }
            if (upload != null) {
                upload.neverStart();
            }
            if (client.cookies != null) {
                client.cookies.answered(current, answer);
            }
            Callable<Void> ask = login == null ? null : login.answered(current, answer);
            Message next = null;
            if (ask != null) {
                // The program's authenticator, on the executor; the same request follows.
                call(false, false, ask);
                next = current;
            } else if (client.redirects != null) {
                next = client.redirects.next(current, answer, followed + 1);
                if (next != null) {
                    followed++;
                    if (login != null) {
                        login.another();
                    }
                }
            }
            check();
            AnswerReader.Body body = reader.body(answer, current.method);
            boolean keep = answer.keep && !current.closeAsked;
            if (next == null) {
                return deliver(used, upload, answer, body, keep);
            }
            drain(used, upload, body, keep);
            disarm();
            previous = new Response<>(current.request, answer.status, answer.headers(), null,
                    used.label, previous);
            message = next;
        }
    }

    /**
     * Ends an answer that another request follows. A body of a known length of at most 1024 bytes
     * is read, within the request's time limit, and any other is left unread with its connection
     * (probes `HcDrain` and `HcDrain3`). One that is cut short fails nothing.
     */
    private void drain(Connection used, Upload upload, AnswerReader.Body body, boolean keep)
            throws Throwable {
        boolean read = body.isShort(MOST_UNREAD);
        if (read) {
            byte[] piece = new byte[MOST_UNREAD];
            try {
                while (body.read(piece) >= 0) {
                    check();
                }
            } catch (IOException broken) {
                check();
                read = false;
            }
        }
        finish(used, upload, keep && read);
    }

    /** Closes a connection that the exchange goes on without. */
    private void giveUp(Connection used) {
        lock.lock();
        try {
            connection = null;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        used.close();
    }

    /** Gives the connection back or closes it, once all of the answer has been read. */
    private void finish(Connection used, Upload upload, boolean keep) {
        // A request that was not all written leaves the connection in the middle of it. The answer
        // does not wait for the rest (fixture {@code HttpClientStray}).
        boolean whole = upload == null || upload.isWritten();
        lock.lock();
        try {
            if (connection != used || failure != null) {
                return;
            }
            connection = null;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        if (keep && whole) {
            used.release();
        } else {
            used.close();
        }
    }

    private static final class Info implements HttpResponse.ResponseInfo {
        private final int status;
        private final HttpHeaders headers;

        Info(int status, HttpHeaders headers) {
            this.status = status;
            this.headers = headers;
        }

        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public HttpHeaders headers() {
            return headers;
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    /** The subscriber's side of the body. */
    private final class Demand implements Flow.Subscription {
        @Override
        public void request(long n) {
            if (n <= 0) {
                // Once the body has ended or been given up, a request means nothing (fixture
                // {@code HttpClientFailures}).
                boolean over;
                lock.lock();
                try {
                    over = completed || cancelled;
                } finally {
                    lock.unlock();
                }
                if (!over) {
                    fail(new IllegalArgumentException("non-positive subscription request: " + n));
                }
                return;
            }
            lock.lock();
            try {
                demand += Math.min(n, Long.MAX_VALUE - demand);
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            resume();
        }

        @Override
        public void cancel() {
            Connection held;
            lock.lock();
            try {
                cancelled = true;
                errorOwed = false;
                held = connection;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (held != null) {
                held.close();
            }
            resume();
        }
    }

    /** Gives a parked delivery a thread again. */
    private void resume() {
        Delivery delivery;
        lock.lock();
        try {
            delivery = parked;
            parked = null;
            ran &= delivery == null;
        } finally {
            lock.unlock();
        }
        if (delivery != null) {
            Thread.ofVirtual().start(delivery);
        }
    }

    private boolean deliver(Connection used, Upload upload, AnswerReader.Head answer,
            AnswerReader.Body body, boolean keep) throws Throwable {
        String label = used.label;
        Info info = new Info(answer.status, answer.headers());
        HttpRequest request = message.request;
        Response<T> redirects = previous;
        HttpResponse.BodySubscriber<T> to =
                Objects.requireNonNull(call(false, false, () -> {
                    // The request's time limit ends when the program's handler starts: one that
                    // the executor never runs is still timed (probe `HcCore2`).
                    disarm();
                    return handler.apply(info);
                }));
        boolean own = Adapters.runsNoProgramCode(to);
        if (body.isEnded()) {
            finish(used, upload, keep);
        }
        lock.lock();
        try {
            subscriber = to;
        } finally {
            lock.unlock();
        }
        call(own, true, () -> {
            to.onSubscribe(new Demand());
            return null;
        });
        Callable<Void> take = () -> {
            takeBody(to, request, info, label, redirects);
            return null;
        };
        if (own) {
            take.call();
        } else {
            // Not waited for: a program's {@code getBody} may read the stream that the delivery
            // below is to fill (fixture {@code HttpClientFailures}).
            execute(new Task<>(take, false));
        }
        return new Delivery(used, upload, to, body, keep).pump();
    }

    /** Completes the response once the subscriber's body has. */
    private void takeBody(HttpResponse.BodySubscriber<T> to, HttpRequest request, Info info,
            String label, Response<T> redirects) {
        try {
            // A forwarded success waits for onComplete to return, so that one that throws fails
            // the response (fixture {@code HttpClientFailures}).
            CompletableFuture<Void> returned = Adapters.completesBesideItsCall(to)
                    ? completeReturned : CompletableFuture.completedFuture(null);
            Adapters.bodyOf(to, this::execute).whenComplete((value, thrown) -> {
                if (thrown == null) {
                    returned.thenRun(() -> settle(new Response<>(request, info.status,
                            info.headers, value, label, redirects), null));
                } else {
                    fail(thrown instanceof CompletionException && thrown.getCause() != null
                            ? thrown.getCause() : thrown, false);
                }
            });
        } catch (Throwable thrown) {
            fail(thrown);
        }
    }

    /** The body on its way to the subscriber, as far as it is asked for. */
    private final class Delivery implements Runnable {
        private final Connection used;
        private final Upload upload;
        private final HttpResponse.BodySubscriber<T> to;
        private final AnswerReader.Body body;
        private final boolean keep;

        Delivery(Connection used, Upload upload, HttpResponse.BodySubscriber<T> to,
                AnswerReader.Body body, boolean keep) {
            this.used = used;
            this.upload = upload;
            this.to = to;
            this.body = body;
            this.keep = keep;
        }

        @Override
        public void run() {
            boolean done = true;
            try {
                done = pump();
            } catch (Throwable thrown) {
                failed(thrown);
            } finally {
                if (done) {
                    finishRun();
                }
            }
        }

        /** True when delivery is over, false when it is parked until there is demand. */
        boolean pump() throws Throwable {
            boolean own = Adapters.runsNoProgramCode(to);
            byte[] piece = new byte[(int) Math.max(1,
                    Math.min(Settings.number("jdk.httpclient.bufsize", 16384), 1 << 20))];
            while (true) {
                lock.lock();
                try {
                    long patience = PARK_AFTER;
                    while (failure == null && !cancelled && demand == 0 && !body.isEnded()) {
                        if (patience <= 0) {
                            parked = this;
                            ran = true;
                            return false;
                        }
                        try {
                            patience = changed.awaitNanos(patience);
                        } catch (InterruptedException ignored) {
                            patience = 0;
                        }
                    }
                    if (failure != null) {
                        throw failure;
                    }
                    if (cancelled) {
                        return true;
                    }
                } finally {
                    lock.unlock();
                }
                int count;
                try {
                    count = body.read(piece);
                } catch (IOException broken) {
                    lock.lock();
                    try {
                        // The cancel closed the connection under the read.
                        if (cancelled) {
                            return true;
                        }
                    } finally {
                        lock.unlock();
                    }
                    check();
                    throw broken;
                }
                if (count == 0) {
                    continue;
                }
                if (body.isEnded()) {
                    finish(used, upload, keep);
                }
                if (count < 0) {
                    break;
                }
                byte[] copy = new byte[count];
                System.arraycopy(piece, 0, copy, 0, count);
                List<ByteBuffer> item = List.of(ByteBuffer.wrap(copy).asReadOnlyBuffer());
                lock.lock();
                try {
                    if (demand != Long.MAX_VALUE) {
                        demand--;
                    }
                } finally {
                    lock.unlock();
                }
                call(own, true, () -> {
                    to.onNext(item);
                    return null;
                });
            }
            check();
            lock.lock();
            try {
                if (cancelled) {
                    return true;
                }
                completed = true;
            } finally {
                lock.unlock();
            }
            try {
                call(own, true, () -> {
                    to.onComplete();
                    return null;
                });
            } catch (Throwable thrown) {
                // A forwarded subscriber whose onComplete threw hears of it (fixture
                // {@code HttpClientFailures}).
                if (Adapters.completesBesideItsCall(to)) {
                    lock.lock();
                    try {
                        completed = false;
                    } finally {
                        lock.unlock();
                    }
                }
                throw thrown;
            }
            completeReturned.complete(null);
            return true;
        }
    }

    /** A call of the program's code, which runs once however often the executor runs it. */
    private final class Task<R> implements Runnable {
        private final Callable<R> code;
        private final boolean ofSubscriber;
        private boolean claimed;
        private boolean done;
        private R value;
        private Throwable thrown;

        Task(Callable<R> code, boolean ofSubscriber) {
            this.code = code;
            this.ofSubscriber = ofSubscriber;
        }

        @Override
        public void run() {
            lock.lock();
            try {
                if (claimed || failure != null) {
                    return;
                }
                claimed = true;
                subscriberBusy |= ofSubscriber;
            } finally {
                lock.unlock();
            }
            R result = null;
            Throwable problem = null;
            try {
                result = code.call();
            } catch (Throwable caught) {
                problem = caught;
            }
            Throwable owed = null;
            lock.lock();
            try {
                value = result;
                thrown = problem;
                done = true;
                if (ofSubscriber) {
                    subscriberBusy = false;
                    if (errorOwed) {
                        errorOwed = false;
                        owed = failure;
                    }
                }
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (owed != null) {
                tellError(owed);
            }
        }
    }

    private void execute(Runnable task) {
        Executor executor = client.executor().orElse(null);
        if (executor == null) {
            Thread.ofVirtual().start(task);
        } else {
            executor.execute(task);
        }
    }

    /**
     * Runs {@code code}, on this thread if it is the library's own, and else on the executor,
     * waiting until it has run or the exchange has failed.
     */
    private <R> R call(boolean own, boolean ofSubscriber, Callable<R> code) throws Throwable {
        if (own) {
            check();
            return code.call();
        }
        Task<R> task = new Task<>(code, ofSubscriber);
        execute(task);
        lock.lock();
        try {
            while (!task.done && failure == null) {
                changed.awaitUninterruptibly();
            }
            if (!task.done) {
                throw failure;
            }
            if (task.thrown != null) {
                throw task.thrown;
            }
            return task.value;
        } finally {
            lock.unlock();
        }
    }

    /** Tells the subscriber, whom nothing waits for. */
    private void tellError(Throwable why) {
        Flow.Subscriber<List<ByteBuffer>> to = subscriber;
        AtomicBoolean told = new AtomicBoolean();
        Runnable tell = () -> {
            // An executor may run a task twice.
            if (told.getAndSet(true)) {
                return;
            }
            try {
                to.onError(why);
            } catch (Throwable ignored) {
                // The exchange has failed already.
            }
        };
        if (Adapters.runsNoProgramCode(to)) {
            tell.run();
        } else {
            try {
                execute(tell);
            } catch (Throwable refused) {
                // An executor that takes no task leaves nobody to call the subscriber.
            }
        }
    }

    /** Writes the request body as its publisher hands it out. */
    private final class Upload implements Runnable, Flow.Subscriber<ByteBuffer> {
        private final Connection to;
        private final Message of;
        private final ArrayDeque<ByteBuffer> items = new ArrayDeque<>();
        private Flow.Subscription from;
        /** Whether the thread that writes it has started, or never will. */
        private boolean started;
        /** The wait for {@code 100 Continue}, or null. */
        private CompletableFuture<Void> patience;
        private boolean complete;
        private Throwable error;
        /** Whether every byte of the request has been written. */
        private boolean written;
        /** Whether nothing more is read of the publisher. */
        private boolean left;

        Upload(Connection to, Message of) {
            this.to = to;
            this.of = of;
        }

        void start() {
            if (claim()) {
                Thread.ofVirtual().start(this);
            }
        }

        /** Starts in {@code nanos} unless {@link #start} or {@link #neverStart} comes first. */
        void startLater(long nanos) {
            CompletableFuture<Void> wait = new CompletableFuture<>();
            wait.whenComplete((ignored, expired) -> {
                if (expired != null) {
                    start();
                }
            });
            patience = wait;
            wait.orTimeout(nanos, TimeUnit.NANOSECONDS);
        }

        /** For a body that has not started: the answer came without asking for it. */
        void neverStart() {
            claim();
            if (patience != null) {
                patience.complete(null);
            }
        }

        private boolean claim() {
            lock.lock();
            try {
                // Nothing starts once the exchange has failed.
                boolean first = !started && failure == null;
                started = true;
                return first;
            } finally {
                lock.unlock();
            }
        }

        boolean isWritten() {
            lock.lock();
            try {
                return written;
            } finally {
                lock.unlock();
            }
        }

        private void allWritten() {
            lock.lock();
            try {
                written = true;
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void run() {
            try {
                send();
            } catch (Throwable thrown) {
                // Not for an attempt that was given up for another.
                if (current()) {
                    fail(thrown);
                }
            } finally {
                leave();
            }
        }

        private boolean current() {
            lock.lock();
            try {
                return connection == to;
            } finally {
                lock.unlock();
            }
        }

        /** Writes {@code bytes}; false once the connection takes no more, which the reader sees. */
        private boolean write(byte[] bytes, int length) {
            try {
                to.write(bytes, 0, length);
                return true;
            } catch (IOException gone) {
                return false;
            }
        }

        private void send() throws Throwable {
            boolean own = of.publisher instanceof Publishers.Own;
            call(own, false, () -> {
                of.publisher.subscribe(this);
                return null;
            });
            byte[] ascii = new byte[0];
            long sent = 0;
            while (true) {
                Flow.Subscription asked;
                lock.lock();
                try {
                    while (from == null && error == null && failure == null && connection == to) {
                        changed.awaitUninterruptibly();
                    }
                    asked = from;
                } finally {
                    lock.unlock();
                }
                if (asked != null) {
                    call(own, false, () -> {
                        asked.request(1);
                        return null;
                    });
                }
                ByteBuffer item;
                lock.lock();
                try {
                    while (items.isEmpty() && !complete && error == null && failure == null
                            && connection == to) {
                        changed.awaitUninterruptibly();
                    }
                    if (failure != null || connection != to) {
                        break;
                    }
                    item = items.pollFirst();
                    if (item == null && error != null) {
                        throw error;
                    }
                } finally {
                    lock.unlock();
                }
                if (item == null) {
                    if (of.length > 0 && sent < of.length) {
                        throw new IOException("Too few bytes returned by the publisher (" + sent
                                + "/" + of.length + ")");
                    }
                    if (of.length < 0) {
                        ascii = "0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
                        if (write(ascii, ascii.length)) {
                            allWritten();
                        }
                    }
                    return;
                }
                int size = item.remaining();
                if (size == 0) {
                    continue;
                }
                if (of.length > 0 && size > of.length - sent) {
                    throw new IOException("Too many bytes in request body. Expected: " + of.length
                            + ", got: " + (sent + size));
                }
                sent += size;
                byte[] bytes = new byte[size];
                item.get(bytes);
                boolean taken = true;
                if (of.length < 0) {
                    ascii = (Integer.toHexString(size) + "\r\n")
                            .getBytes(StandardCharsets.US_ASCII);
                    taken = write(ascii, ascii.length);
                }
                taken = taken && write(bytes, size);
                if (of.length < 0) {
                    taken = taken && write(new byte[] {'\r', '\n'}, 2);
                }
                if (!taken) {
                    break;
                }
                if (sent == of.length) {
                    allWritten();
                }
            }
        }

        /** Cancels a subscription that has not ended, however the upload did. */
        private void leave() {
            Flow.Subscription asked;
            lock.lock();
            try {
                left = true;
                asked = from;
                // A program's publisher whose body went out whole is left to complete.
                if (complete || error != null
                        || written && failure == null && !(of.publisher instanceof Publishers.Own)) {
                    asked = null;
                }
            } finally {
                lock.unlock();
            }
            if (asked != null) {
                cancel(asked);
            }
        }

        private void cancel(Flow.Subscription asked) {
            try {
                if (of.publisher instanceof Publishers.Own) {
                    asked.cancel();
                } else {
                    execute(asked::cancel);
                }
            } catch (Throwable ignored) {
                // The upload is over, and the exchange has its own outcome.
            }
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            boolean late;
            lock.lock();
            try {
                from = subscription;
                late = left;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (late) {
                cancel(subscription);
            }
        }

        @Override
        public void onNext(ByteBuffer item) {
            Objects.requireNonNull(item);
            lock.lock();
            try {
                items.addLast(item);
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void onError(Throwable thrown) {
            lock.lock();
            try {
                error = Objects.requireNonNull(thrown);
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void onComplete() {
            lock.lock();
            try {
                complete = true;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }
}
