package java.net;

import java.io.IOException;

/** A socket could not be made or used. */
public class SocketException extends IOException {
    public SocketException() {}

    public SocketException(String message) {
        super(message);
    }

    public SocketException(String message, Throwable cause) {
        super(message, cause);
    }

    public SocketException(Throwable cause) {
        super(cause);
    }
}
