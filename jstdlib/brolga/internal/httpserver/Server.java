package brolga.internal.httpserver;

import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * The HTTP/1.1 server. A virtual thread accepts, each connection reads on a virtual thread of its
 * own, and handlers run on the executor, or one at a time on the thread {@link #start} makes.
 *
 * <p>The connection limit counts places: each connection, each exchange under way that its
 * connection has left, and each given-up task the program's executor still holds. Connections are
 * at most the limit, and so are the other two together, because a connection has one exchange
 * under way: the count can reach twice the limit, and no more. A task the executor dropped is
 * noticed by a collection, which the server causes when places run out.
 */
public final class Server extends HttpServer {
    private static final Runnable END = () -> {};
    private static volatile long endPause;
    /**
     * The server causes at most one collection in this many nanoseconds, and only while a task
     * has not begun for as long, so a program whose tasks begin sooner sees none.
     */
    private static final long COLLECTION_INTERVAL = 1_000_000_000L;

    final Limits limits = new Limits();
    private final ServerSocket listener;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition settled = lock.newCondition();
    private final ArrayList<Context> contexts = new ArrayList<>();
    private final LinkedHashSet<Connection> connections = new LinkedHashSet<>();
    /** How many of the connections wait for a request; guarded by the lock. */
    private int waiting;
    private final LinkedHashSet<Exchange> running = new LinkedHashSet<>();
    private final LinkedBlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
    /** Exchanges under way whose connection has gone or moved on. Each has a place of its own. */
    private final HashSet<Exchange> apart = new HashSet<>();
    /** The tasks handed to the program's executor that have not begun, the oldest first. */
    private final LinkedHashSet<Pending> pending = new LinkedHashSet<>();
    /** Where a collection puts the tasks the program no longer reaches. */
    private final ReferenceQueue<Task> dropped = new ReferenceQueue<>();
    /** How many of the pending tasks are given up, each of which has a place. */
    private int givenUp;
    private long nextCollection = System.nanoTime();
    private volatile InetSocketAddress address;
    private Executor executor;
    private Thread dispatcher;
    private Thread watcher;
    private int borrowed;
    private boolean started;
    private volatile boolean stopped;

    Server() throws IOException {
        listener = new ServerSocket();
    }

    @Override
    public void bind(InetSocketAddress addr, int backlog) throws IOException {
        lock.lock();
        try {
            if (address != null) {
                throw new BindException("HttpServer already bound");
            }
            Objects.requireNonNull(addr, "null address");
            listener.bind(addr, backlog);
            InetSocketAddress bound = (InetSocketAddress) listener.getLocalSocketAddress();
            // The JVM names the wildcard by its IPv6 form (fixture HttpServerApi).
            if (bound.getAddress().isAnyLocalAddress()
                    && !"true".equalsIgnoreCase(System.getProperty("java.net.preferIPv4Stack"))) {
                bound = new InetSocketAddress(InetAddress.ofLiteral("::"), bound.getPort());
            }
            address = bound;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public InetSocketAddress getAddress() {
        return address;
    }

    @Override
    public void start() {
        // A stop() sees all of the threads or none.
        lock.lock();
        try {
            if (address == null || started || stopped) {
                throw new IllegalStateException("server in wrong state");
            }
            dispatcher = new Thread(this::runQueued, "HTTP-Dispatcher");
            dispatcher.start();
            Thread.ofVirtual().start(this::accept);
            watcher = Thread.ofVirtual().start(this::watch);
            started = true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void setExecutor(Executor executor) {
        lock.lock();
        try {
            if (started) {
                throw new IllegalStateException("server already started");
            }
            this.executor = executor;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Executor getExecutor() {
        return executor;
    }

    private void runQueued() {
        while (true) {
            Runnable task;
            try {
                task = queued.take();
            } catch (InterruptedException ignored) {
                // A handler's interrupt of its own thread does not end the server.
                continue;
            }
            if (task == END) {
                return;
            }
            task.run();
        }
    }

    private void accept() {
        while (!stopped) {
            try {
                Socket socket = listener.accept();
                Connection connection = new Connection(this, socket);
                if (admit(connection)) {
                    Thread.ofVirtual().start(connection);
                } else {
                    connection.close();
                }
            } catch (IOException failed) {
                if (stopped || listener.isClosed()) {
                    return;
                }
                // Out of descriptors, for one: wait for some to come back.
                pause(100);
            }
        }
    }

    private static boolean pause(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException ignored) {
            return false;
        }
    }

    /**
     * Closes what a client is slow to take, and ends exchanges past a time the program set. It
     * runs until {@link #stop} has waited for the exchanges.
     */
    private void watch() {
        int tick = limits.requestNanos > 0 || limits.responseNanos > 0 ? 100 : 1000;
        while (pause(tick)) {
            long now = System.nanoTime();
            lock.lock();
            try {
                forgetDropped();
                for (Connection connection : connections) {
                    connection.expire(now);
                    Exchange exchange = connection.exchange;
                    if (exchange != null) {
                        exchange.checkTime();
                    }
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private boolean admit(Connection added) {
        lock.lock();
        try {
            if (stopped || !makeRoom() && !(collect() && makeRoom())) {
                return false;
            }
            connections.add(added);
            count(added, true);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether there is a place for one more connection. At the limit, the connection that has
     * waited longest for a request makes room.
     */
    private boolean makeRoom() {
        if (places() < limits.connections) {
            return true;
        }
        // One connection given up makes room only if nothing else is over the limit.
        if (places() > limits.connections) {
            return false;
        }
        Connection longest = null;
        long since = 0;
        for (Connection connection : connections) {
            long waiting = connection.waitingSince();
            if (waiting != 0 && !connection.isClosed()
                    && (longest == null || waiting - since < 0)) {
                longest = connection;
                since = waiting;
            }
        }
        if (longest == null || !longest.evict(since)) {
            return false;
        }
        unlist(longest);
        return true;
    }

    /** What counts against the connection limit. */
    private int places() {
        forgetDropped();
        return connections.size() + apart.size() + givenUp;
    }

    /**
     * Forgets the tasks a collection found that the program let go of before they began. Nobody
     * will answer their exchanges, so those end and their connections close.
     */
    private void forgetDropped() {
        for (Reference<? extends Task> found = dropped.poll(); found != null;
                found = dropped.poll()) {
            Pending task = (Pending) found;
            if (!pending.remove(task)) {
                continue;
            }
            Exchange exchange = task.exchange;
            if (exchange == null) {
                givenUp--;
            } else {
                exchange.waiting = null;
                exchange.handled = true;
                unlist(exchange.connection);
                exchange.abort();
            }
            settled.signalAll();
        }
    }

    /** Nanoseconds until the server may cause a collection, MAX_VALUE when none would help. */
    private long untilCollection() {
        if (pending.isEmpty()) {
            return Long.MAX_VALUE;
        }
        long now = System.nanoTime();
        long old = pending.iterator().next().since + COLLECTION_INTERVAL;
        return Math.max(nextCollection - now, old - now);
    }

    /** Collects, if a task may have been dropped and the last time is long enough ago. */
    private boolean collect() {
        if (untilCollection() > 0) {
            return false;
        }
        nextCollection = System.nanoTime() + COLLECTION_INTERVAL;
        System.gc();
        return true;
    }

    /** Called when a connection is done with an exchange, whose handler may still run. */
    void leave(Connection connection, Exchange exchange) {
        // Not under the lock, which a connection takes while it holds its own monitor.
        int borrowedHead = connection.unborrow();
        lock.lock();
        try {
            if (running.contains(exchange)) {
                apart.add(exchange);
                exchange.borrowed = borrowedHead;
                borrowedHead = 0;
            }
        } finally {
            lock.unlock();
        }
        connection.reborrow(borrowedHead);
    }

    void remove(Connection connection) {
        lock.lock();
        try {
            unlist(connection);
            settled.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Takes a connection out of the list and the count; the lock is held. */
    private void unlist(Connection connection) {
        count(connection, false);
        connections.remove(connection);
    }

    private void count(Connection connection, boolean waits) {
        if (connection.counted != waits) {
            connection.counted = waits;
            waiting += waits ? 1 : -1;
        }
    }

    /** Called when a connection begins or ends to wait for a request. */
    void waits(Connection connection, boolean waits) {
        lock.lock();
        try {
            // One that made room for another is no longer listed.
            if (!waits || connections.contains(connection)) {
                count(connection, waits);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Whether one more connection may wait between requests. */
    boolean mayIdle(Connection asking) {
        lock.lock();
        try {
            int others = asking.counted ? waiting - 1 : waiting;
            return others < limits.idleConnections;
        } finally {
            lock.unlock();
        }
    }

    boolean borrow(int bytes) {
        lock.lock();
        try {
            if (bytes > Limits.SHARED_HEADS - borrowed) {
                return false;
            }
            borrowed += bytes;
            return true;
        } finally {
            lock.unlock();
        }
    }

    void giveBack(int bytes) {
        lock.lock();
        try {
            borrowed -= bytes;
        } finally {
            lock.unlock();
        }
    }

    /**
     * A handler's run as an executor holds it. It lets go of an exchange that is given up before
     * the run begins, because nothing can take it out of the program's executor.
     */
    final class Task implements Runnable {
        /** Null once the run has begun or the exchange is given up; guarded by the lock. */
        private Exchange exchange;
        private Pending pendingAs;

        Task(Exchange exchange) {
            this.exchange = exchange;
        }

        @Override
        public void run() {
            Exchange begun = begin(this);
            if (begun == null) {
                return;
            }
            begun.checkTime();
            if (begun.isAborted()) {
                begun.returned();
            } else {
                begun.handle(executor != null);
            }
        }
    }

    /**
     * A task that has not begun, held so that a collection can tell that the program dropped it.
     * Neither the exchange nor its connection may hold the task itself.
     */
    static final class Pending extends WeakReference<Task> {
        /** Null once the run has begun or the exchange is given up; guarded by the lock. */
        private Exchange exchange;
        private long since;

        Pending(Task task, Exchange exchange, ReferenceQueue<Task> dropped) {
            super(task, dropped);
            this.exchange = exchange;
        }
    }

    /** The exchange the task is to run, or null when it has begun or been given up. */
    private Exchange begin(Task task) {
        lock.lock();
        try {
            Pending held = task.pendingAs;
            if (pending.remove(held) && held.exchange == null) {
                givenUp--;
                settled.signalAll();
            }
            Exchange exchange = task.exchange;
            if (exchange != null) {
                task.exchange = null;
                held.exchange = null;
                exchange.waiting = null;
            }
            return exchange;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Hands an exchange to the executor; false when the server takes no more. While there are
     * more places than the limit, it waits until {@code end} for one.
     */
    boolean dispatch(Connection connection, Exchange exchange, long end)
            throws InterruptedException {
        Task task = new Task(exchange);
        Pending held = new Pending(task, exchange, dropped);
        task.pendingAs = held;
        lock.lock();
        try {
            boolean collected = false;
            long left = end - System.nanoTime();
            while (!stopped && places() > limits.connections && left > 0) {
                if (!collected && collect()) {
                    collected = true;
                } else {
                    // One collection a request: then only a signal ends the wait early.
                    settled.awaitNanos(collected ? left : Math.min(left, untilCollection()));
                }
                left = end - System.nanoTime();
            }
            if (stopped || places() > limits.connections) {
                return false;
            }
            connection.exchange = exchange;
            exchange.waiting = held;
            running.add(exchange);
            if (executor != null) {
                held.since = System.nanoTime();
                pending.add(held);
            }
        } finally {
            lock.unlock();
        }
        if (executor == null) {
            queued.add(task);
            return true;
        }
        try {
            executor.execute(task);
        } catch (Throwable refused) {
            // As on the JVM the connection closes, also under a run that had begun, which then
            // stays counted until it returns (fixture HttpServerExecutors).
            boolean unbegun = begin(task) != null;
            exchange.abort();
            if (unbegun) {
                exchange.returned();
            }
        }
        return true;
    }

    /**
     * Lets go of all an exchange holds once its end is decided and its handler has returned, or
     * its handler's run can no longer begin. In either order with {@link #leave}.
     */
    void settle(Exchange exchange) {
        lock.lock();
        try {
            Pending held = exchange.waiting;
            if (exchange.isOver() && (held != null || exchange.handled)) {
                if (held != null) {
                    exchange.waiting = null;
                    held.exchange = null;
                    Task task = held.get();
                    if (task != null) {
                        task.exchange = null;
                        if (executor == null) {
                            queued.remove(task);
                        }
                    }
                    // The program's executor still holds the task, which has a place.
                    if (pending.contains(held)) {
                        givenUp++;
                    }
                }
                running.remove(exchange);
                if (apart.remove(exchange)) {
                    borrowed -= exchange.borrowed;
                }
            }
            settled.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * For {@code TestHooks}: what counts against the server's limits, and the exchanges its tasks
     * still refer to (fixture HttpServerHolds).
     */
    public static String holds(HttpServer of) {
        Server server = (Server) of;
        server.lock.lock();
        try {
            server.forgetDropped();
            int tasks = 0;
            for (Pending held : server.pending) {
                if (held.exchange != null) {
                    tasks++;
                }
            }
            for (Runnable queued : server.queued) {
                if (queued instanceof Task task && task.exchange != null) {
                    tasks++;
                }
            }
            return "connections=" + server.connections.size() + " running=" + server.running.size()
                    + " apart=" + server.apart.size() + " borrowed=" + server.borrowed
                    + " tasks=" + tasks + " givenUp=" + server.givenUp;
        } finally {
            server.lock.unlock();
        }
    }

    /** For {@code TestHooks}: an exchange's end wakes its connection this long before it settles. */
    public static void pauseEnds(long millis) {
        endPause = millis;
    }

    static void pauseEnd() {
        long millis = endPause;
        if (millis > 0) {
            pause(millis);
        }
    }

    /**
     * Whether an exchange is under way, other than a finished one whose handler is calling, and
     * those queued for the dispatcher while it is the caller.
     */
    private boolean busy() {
        boolean dispatching = Thread.currentThread() == dispatcher;
        for (Exchange exchange : running) {
            if (dispatching && exchange.handlerThread == null) {
                continue;
            }
            if (!exchange.isOver() || exchange.handlerThread != Thread.currentThread()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns when the handlers have finished or after {@code delay} seconds, whichever is first.
     * Every call does so, also a second one. A handler that has not returned by then is left
     * behind, and with it the dispatcher if it runs there, which ends when the handler does.
     */
    @Override
    public void stop(int delay) {
        if (delay < 0) {
            throw new IllegalArgumentException("negative delay parameter");
        }
        long until = System.nanoTime() + delay * 1_000_000_000L;
        List<Connection> open;
        boolean wasStarted;
        lock.lock();
        try {
            wasStarted = started;
            stopped = true;
            settled.signalAll();
            open = new ArrayList<>(connections);
        } finally {
            lock.unlock();
        }
        try {
            listener.close();
        } catch (IOException ignored) {
            // It takes no connections either way.
        }
        for (Connection connection : open) {
            if (connection.exchange == null) {
                connection.close();
            }
        }
        if (!wasStarted) {
            return;
        }
        boolean interrupted = false;
        lock.lock();
        try {
            long left = until - System.nanoTime();
            while (left > 0 && busy()) {
                left = settled.awaitNanos(left);
            }
        } catch (InterruptedException ignored) {
            interrupted = true;
        } finally {
            lock.unlock();
        }
        for (Connection connection : open) {
            Exchange exchange = connection.exchange;
            if (exchange != null) {
                exchange.abort();
            }
            connection.close();
        }
        watcher.interrupt();
        queued.add(END);
        // An interrupted caller has asked not to wait.
        if (!interrupted && Thread.currentThread() != dispatcher) {
            try {
                // An idle dispatcher, or one whose handler the closing just freed, ends at once.
                dispatcher.join(Math.max((until - System.nanoTime()) / 1_000_000, 100));
            } catch (InterruptedException ignored) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Context add(String path, HttpHandler handler) {
        if (path.isEmpty() || path.charAt(0) != '/') {
            throw new IllegalArgumentException("Illegal value for path or protocol");
        }
        lock.lock();
        try {
            if (exact(path) != null) {
                throw new IllegalArgumentException("cannot add context to list");
            }
            Context context = new Context(this, path, handler);
            contexts.add(context);
            return context;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public HttpContext createContext(String path, HttpHandler handler) {
        Objects.requireNonNull(path, "null handler, or path parameter");
        Objects.requireNonNull(handler, "null handler, or path parameter");
        return add(path, handler);
    }

    @Override
    public HttpContext createContext(String path) {
        Objects.requireNonNull(path, "null path parameter");
        return add(path, null);
    }

    private Context exact(String path) {
        for (Context context : contexts) {
            if (context.getPath().equals(path)) {
                return context;
            }
        }
        return null;
    }

    /** The context with the longest path that starts {@code path}. */
    Context find(String path) {
        lock.lock();
        try {
            Context best = null;
            for (Context context : contexts) {
                if (path.startsWith(context.getPath())
                        && (best == null || context.getPath().length() > best.getPath().length())) {
                    best = context;
                }
            }
            return best;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void removeContext(String path) {
        Objects.requireNonNull(path, "null path parameter");
        lock.lock();
        try {
            if (!contexts.remove(exact(path))) {
                throw new IllegalArgumentException("cannot remove element from list");
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void removeContext(HttpContext context) {
        Objects.requireNonNull(context);
        if (!(context instanceof Context)) {
            throw new IllegalArgumentException("wrong HttpContext type");
        }
        lock.lock();
        try {
            if (!contexts.remove(context)) {
                throw new IllegalArgumentException("no such context in list");
            }
        } finally {
            lock.unlock();
        }
    }
}
