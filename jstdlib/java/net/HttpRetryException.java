package java.net;

import java.io.IOException;

/** A request whose body was streamed and so cannot be sent again as the answer asks. */
public class HttpRetryException extends IOException {
    private final int code;
    private final String location;

    public HttpRetryException(String detail, int code) {
        this(detail, code, null);
    }

    public HttpRetryException(String detail, int code, String location) {
        super(detail);
        this.code = code;
        this.location = location;
    }

    public int responseCode() {
        return code;
    }

    public String getReason() {
        return getMessage();
    }

    public String getLocation() {
        return location;
    }
}
