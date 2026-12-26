package java.net;

/**
 * The options Java defines. {@code IP_MULTICAST_IF} is left out: its values are network
 * interfaces, which are not supported.
 */
public final class StandardSocketOptions {
    /** An option's name is what it shows. */
    private static final class Standard<T> implements SocketOption<T> {
        private final String name;
        private final Class<T> type;

        Standard(String name, Class<T> type) {
            this.name = name;
            this.type = type;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Class<T> type() {
            return type;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static final SocketOption<Boolean> SO_BROADCAST = new Standard<>("SO_BROADCAST", Boolean.class);
    public static final SocketOption<Boolean> SO_KEEPALIVE = new Standard<>("SO_KEEPALIVE", Boolean.class);
    public static final SocketOption<Integer> SO_SNDBUF = new Standard<>("SO_SNDBUF", Integer.class);
    public static final SocketOption<Integer> SO_RCVBUF = new Standard<>("SO_RCVBUF", Integer.class);
    public static final SocketOption<Boolean> SO_REUSEADDR = new Standard<>("SO_REUSEADDR", Boolean.class);
    public static final SocketOption<Boolean> SO_REUSEPORT = new Standard<>("SO_REUSEPORT", Boolean.class);
    public static final SocketOption<Integer> SO_LINGER = new Standard<>("SO_LINGER", Integer.class);
    public static final SocketOption<Integer> IP_TOS = new Standard<>("IP_TOS", Integer.class);
    public static final SocketOption<Integer> IP_MULTICAST_TTL =
            new Standard<>("IP_MULTICAST_TTL", Integer.class);
    public static final SocketOption<Boolean> IP_MULTICAST_LOOP =
            new Standard<>("IP_MULTICAST_LOOP", Boolean.class);
    public static final SocketOption<Boolean> TCP_NODELAY = new Standard<>("TCP_NODELAY", Boolean.class);

    private StandardSocketOptions() {}
}
