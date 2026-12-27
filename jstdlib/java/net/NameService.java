package java.net;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.locks.ReentrantLock;

import brolga.internal.NameCacheSettings;
import brolga.internal.NativeNames;
import brolga.internal.SecuritySettings;

/**
 * Lookups by the system's resolver, and what is kept of them: a name's addresses for 30 seconds
 * and its failure for 10, unless a security property says otherwise, and the machine's own address
 * for 5 (probes `Cache`, `Shared`; fixture `SecurityNameCache`). A reverse
 * lookup is kept only by the address that asked. Lookups of one name take turns: a later one
 * waits for the earlier one's answer, however long, and no interrupt ends that.
 */
final class NameService {
    private static final long KEPT = 30_000_000_000L;
    private static final long FAILURE_KEPT = 10_000_000_000L;
    private static final long LOCAL_KEPT = 5_000_000_000L;

    /** One name. Its fields but the lock are guarded by {@link #CACHE}. */
    private static final class Entry {
        final ReentrantLock looking = new ReentrantLock();
        /** Null for a failure. */
        InetAddress[] found;
        boolean answered;
        long expires;
        /** How many lookups hold on to this entry. */
        int users;

        boolean fresh() {
            return answered && System.nanoTime() - expires < 0;
        }

        void keep(InetAddress[] addresses) {
            keep(addresses, chosen != null ? chosen.lifetime(addresses != null)
                    : addresses == null ? FAILURE_KEPT : KEPT);
        }

        void keep(InetAddress[] addresses, long nanos) {
            found = addresses;
            answered = true;
            expires = System.nanoTime() + nanos;
        }

        InetAddress[] answer(String name) throws UnknownHostException {
            if (found == null) {
                // The resolver's reason is told once, to who asked it. The name then loses the
                // spaces at its ends and no other character (probe `Names`).
                throw new UnknownHostException(unspaced(name));
            }
            return found;
        }
    }

    private static String unspaced(String name) {
        int from = 0;
        int to = name.length();
        while (from < to && name.charAt(from) == ' ') {
            from++;
        }
        while (to > from && name.charAt(to - 1) == ' ') {
            to--;
        }
        return name.substring(from, to);
    }

    private static final HashMap<String, Entry> CACHE = new HashMap<>();

    /** The size at which entries that are over are next removed. */
    private static int sweepAt = 64;

    private static InetAddress local;
    private static long localExpires;

    /** Null unless the program had set a security property by the first lookup. */
    private static NameCacheSettings chosen;
    private static boolean settingsRead;

    private NameService() {}

    /**
     * Takes the program's times at the first lookup, and never again (fixture
     * `SecurityNameCache`). Called under {@link #CACHE}, as every use of {@link #chosen} is.
     */
    private static void readSettings() {
        if (!settingsRead) {
            settingsRead = true;
            SecuritySettings set = SecuritySettings.current;
            if (set != null) {
                chosen = set.nameCache();
            }
        }
    }

    private static InetAddress[] stale(String name) {
        return chosen == null ? null : (InetAddress[]) chosen.stale(name);
    }

    private static Entry entry(String name) {
        Entry entry = CACHE.get(name);
        if (entry == null) {
            if (CACHE.size() >= sweepAt) {
                CACHE.values().removeIf(old -> old.users == 0 && !old.fresh());
                sweepAt = Math.max(64, 2 * CACHE.size());
            }
            entry = new Entry();
            CACHE.put(name, entry);
        }
        return entry;
    }

    /** The addresses of a name, in the order preferred. The array is the cache's own. */
    static InetAddress[] addresses(String name) throws UnknownHostException {
        Entry entry;
        synchronized (CACHE) {
            readSettings();
            entry = entry(name);
            if (entry.fresh()) {
                return entry.answer(name);
            }
            // While another lookup refreshes the name, this one takes what there is (fixture
            // `SecurityNameCache`).
            InetAddress[] old = entry.users > 0 ? stale(name) : null;
            if (old != null) {
                return old;
            }
            entry.users++;
        }
        entry.looking.lock();
        try {
            synchronized (CACHE) {
                if (entry.fresh()) {
                    return entry.answer(name);
                }
            }
            InetAddress[] found = null;
            boolean old = false;
            try {
                found = ask(name);
            } catch (UnknownHostException failed) {
                synchronized (CACHE) {
                    found = stale(name);
                }
                if (found == null) {
                    throw failed;
                }
                old = true;
            } finally {
                synchronized (CACHE) {
                    if (old) {
                        entry.keep(found, chosen.retryAfter(name));
                    } else {
                        entry.keep(found);
                        if (chosen != null && found != null) {
                            chosen.found(name, found);
                        }
                    }
                }
            }
            return found;
        } finally {
            entry.looking.unlock();
            synchronized (CACHE) {
                entry.users--;
            }
        }
    }

    /**
     * The first address of the machine's name. It asks the resolver whatever the cache holds for
     * the name, and leaves what it gets there.
     */
    static InetAddress localHost() throws UnknownHostException {
        synchronized (CACHE) {
            readSettings();
            if (local != null && System.nanoTime() - localExpires < 0) {
                return local;
            }
        }
        byte[] bytes = new byte[256];
        String name = new String(bytes, 0, NativeNames.hostName(bytes), StandardCharsets.UTF_8);
        InetAddress[] found = null;
        try {
            found = ask(name);
        } catch (UnknownHostException failed) {
            UnknownHostException thrown = new UnknownHostException(failed.getMessage());
            thrown.initCause(failed);
            throw thrown;
        } finally {
            synchronized (CACHE) {
                entry(name).keep(found);
                if (chosen != null) {
                    if (found != null) {
                        chosen.found(name, found);
                    } else {
                        chosen.forget(name);
                    }
                }
            }
        }
        synchronized (CACHE) {
            local = found[0];
            localExpires = System.nanoTime() + LOCAL_KEPT;
        }
        return found[0];
    }

    private static InetAddress[] ask(String name) throws UnknownHostException {
        byte[] asked = name.getBytes(StandardCharsets.UTF_8);
        int length = NativeNames.lookup(asked, InetAddress.IPV4_ONLY);
        if (length < 0) {
            byte[] text = new byte[128];
            int count = NativeNames.errorText(length, text);
            throw new UnknownHostException(
                    name + ": " + new String(text, 0, count, StandardCharsets.UTF_8));
        }
        byte[] answer = new byte[length];
        NativeNames.answer(answer);
        ArrayList<InetAddress> addresses = read(name, answer);
        if (addresses.isEmpty()) {
            throw new UnknownHostException(name);
        }
        return ordered(addresses);
    }

    /** The addresses in an answer of {@link NativeNames#lookup}, each once. */
    private static ArrayList<InetAddress> read(String name, byte[] answer) {
        ArrayList<InetAddress> addresses = new ArrayList<>();
        int at = 0;
        while (at < answer.length) {
            byte[] bytes = new byte[answer[at]];
            System.arraycopy(answer, at + 1, bytes, 0, bytes.length);
            at += 1 + bytes.length;
            int scope = 0;
            for (int i = 0; i < 4; i++) {
                scope = scope << 8 | answer[at++] & 0xff;
            }
            InetAddress address;
            if (bytes.length == Inet4Address.BYTES) {
                address = new Inet4Address(name, bytes);
            } else if (scope != 0) {
                address = new Inet6Address(name, bytes, scope, true);
            } else {
                address = Inet6Address.plain(name, bytes);
            }
            if (!addresses.contains(address)) {
                addresses.add(address);
            }
        }
        return addresses;
    }

    /** One family before the other, each in the resolver's order, unless that order is kept. */
    private static InetAddress[] ordered(ArrayList<InetAddress> addresses) {
        InetAddress[] ordered = new InetAddress[addresses.size()];
        int next = 0;
        if (InetAddress.SYSTEM_ORDER) {
            return addresses.toArray(ordered);
        }
        for (int pass = 0; pass < 2; pass++) {
            boolean six = InetAddress.IPV6_FIRST == (pass == 0);
            for (InetAddress address : addresses) {
                if (address instanceof Inet6Address == six) {
                    ordered[next++] = address;
                }
            }
        }
        return ordered;
    }

    /**
     * The name of an address by a reverse lookup, taken only when a lookup of that name gives the
     * address back, and otherwise the address's text (probe `Names`).
     */
    static String nameOf(InetAddress of) {
        int scope = of instanceof Inet6Address six ? six.getScopeId() : 0;
        int length = NativeNames.reverse(of.address, scope);
        if (length >= 0) {
            byte[] bytes = new byte[length];
            NativeNames.answer(bytes);
            String name = new String(bytes, StandardCharsets.UTF_8);
            try {
                for (InetAddress address : InetAddress.getAllByName(name)) {
                    if (address.equals(of)) {
                        return name;
                    }
                }
            } catch (UnknownHostException unknown) {
                // A name that leads nowhere is not taken.
            }
        }
        return of.getHostAddress();
    }
}
