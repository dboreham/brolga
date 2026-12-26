package java.net;

/** No route leads to the host. */
public class NoRouteToHostException extends SocketException {
    public NoRouteToHostException() {}

    public NoRouteToHostException(String message) {
        super(message);
    }
}
