package java.net;

import java.io.InterruptedIOException;

/** The time limit of an accept, a connect or a read passed. */
public class SocketTimeoutException extends InterruptedIOException {
    public SocketTimeoutException() {}

    public SocketTimeoutException(String message) {
        super(message);
    }
}
