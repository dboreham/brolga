package brolga.internal.httpclient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The idle connections of one client, the latest used first. It holds nothing of the client, so a
 * dropped client goes while its connections wait out their idle time.
 */
final class Pool {
    /** How long a connection may stay idle, in milliseconds. */
    final int idleMillis;
    /** How many are kept, the module page's 0 meaning any number. */
    private final long most;
    /** How many of them for one destination. */
    private final long perKey;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, List<Connection>> idle = new HashMap<>();
    /** The same connections, the longest idle first. */
    private final LinkedHashSet<Connection> byAge = new LinkedHashSet<>();
    private boolean closed;

    Pool() {
        long seconds = Math.max(Settings.number("jdk.httpclient.keepalive.timeout", 30), 0);
        // A time of 0 milliseconds would be none.
        idleMillis = (int) Math.max(Math.min(seconds, Integer.MAX_VALUE / 1000) * 1000, 1);
        most = Settings.limit("jdk.httpclient.connectionPoolSize", 0);
        perKey = Long.MAX_VALUE;
    }

    Pool(int idleMillis, long perKey) {
        this.idleMillis = idleMillis;
        this.most = Long.MAX_VALUE;
        this.perKey = perKey;
    }

    /** An idle connection for {@code key}, which the caller then owns, or null. */
    Connection take(String key) {
        while (true) {
            Connection found;
            lock.lock();
            try {
                List<Connection> waiting = idle.get(key);
                if (waiting == null) {
                    return null;
                }
                found = waiting.get(waiting.size() - 1);
                forget(found);
            } finally {
                lock.unlock();
            }
            if (found.claim()) {
                return found;
            }
        }
    }

    /** Keeps {@code connection} and returns the one the caller has to close, if any. */
    Connection put(Connection connection) {
        Connection dropped = null;
        lock.lock();
        try {
            if (closed) {
                dropped = connection;
            } else {
                List<Connection> waiting =
                        idle.computeIfAbsent(connection.key, ignored -> new ArrayList<>());
                waiting.add(connection);
                byAge.add(connection);
                if (waiting.size() > perKey) {
                    dropped = waiting.get(0);
                } else if (byAge.size() > most) {
                    dropped = byAge.iterator().next();
                }
                if (dropped != null) {
                    forget(dropped);
                }
            }
        } finally {
            lock.unlock();
        }
        return dropped;
    }

    /** Takes {@code connection} out if it is idle here; the caller then owns it. */
    boolean reclaim(Connection connection) {
        lock.lock();
        try {
            return forget(connection);
        } finally {
            lock.unlock();
        }
    }

    private boolean forget(Connection connection) {
        if (byAge.remove(connection)) {
            List<Connection> waiting = idle.get(connection.key);
            waiting.remove(connection);
            if (waiting.isEmpty()) {
                idle.remove(connection.key);
            }
            return true;
        }
        return false;
    }

    void remove(Connection connection) {
        lock.lock();
        try {
            forget(connection);
        } finally {
            lock.unlock();
        }
    }

    /** Closes every idle connection, and whatever is given back later. */
    void close() {
        List<Connection> all;
        lock.lock();
        try {
            closed = true;
            all = new ArrayList<>(byAge);
            byAge.clear();
            idle.clear();
        } finally {
            lock.unlock();
        }
        for (Connection connection : all) {
            connection.close();
        }
    }
}
