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
    private final long most = Settings.limit("jdk.httpclient.connectionPoolSize", 0);
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, List<Connection>> idle = new HashMap<>();
    /** The same connections, the longest idle first. */
    private final LinkedHashSet<Connection> byAge = new LinkedHashSet<>();
    private boolean closed;

    Pool() {
        long seconds = Math.max(Settings.number("jdk.httpclient.keepalive.timeout", 30), 0);
        // A time of 0 milliseconds would be none.
        idleMillis = (int) Math.max(Math.min(seconds, Integer.MAX_VALUE / 1000) * 1000, 1);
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
                idle.computeIfAbsent(connection.key, ignored -> new ArrayList<>()).add(connection);
                byAge.add(connection);
                if (byAge.size() > most) {
                    dropped = byAge.iterator().next();
                    forget(dropped);
                }
            }
        } finally {
            lock.unlock();
        }
        return dropped;
    }

    private void forget(Connection connection) {
        if (byAge.remove(connection)) {
            List<Connection> waiting = idle.get(connection.key);
            waiting.remove(connection);
            if (waiting.isEmpty()) {
                idle.remove(connection.key);
            }
        }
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
