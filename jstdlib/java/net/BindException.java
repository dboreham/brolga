package java.net;

/** A socket could not be bound to the address. */
public class BindException extends SocketException {
    public BindException() {}

    public BindException(String message) {
        super(message);
    }
}
