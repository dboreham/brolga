package java.net;

/** The name of a socket option and the type of its values. */
public interface SocketOption<T> {
    String name();

    Class<T> type();
}
