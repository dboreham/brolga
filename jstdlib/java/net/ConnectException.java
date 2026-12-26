package java.net;

/** A connection could not be made, as when nothing listens. */
public class ConnectException extends SocketException {
    public ConnectException() {}

    public ConnectException(String message) {
        super(message);
    }
}
