package brolga.internal.httpclient;

import java.io.IOException;
import java.net.CookieHandler;
import java.util.List;
import java.util.Map;

/** A client's cookie handler: asked before each request and told of each answer. */
final class Cookies {
    final CookieHandler handler;

    Cookies(CookieHandler handler) {
        this.handler = handler;
    }

    /**
     * The request's head with the handler's {@code Cookie} and {@code Cookie2} values, others being
     * passed over. A {@code Cookie2} of the request's own stands instead of the handler's. A value
     * that cannot be a field is left out (probes `HcCookie3` and `HcCookie6`).
     */
    byte[] head(Message message) throws IOException {
        Map<String, List<String>> answer =
                handler.get(message.uri, message.request.headers().map());
        StringBuilder second = new StringBuilder();
        StringBuilder first = null;
        for (Map.Entry<String, List<String>> field : answer.entrySet()) {
            boolean one = field.getKey().equalsIgnoreCase("Cookie");
            if (!one && (message.ownCookie2 || !field.getKey().equalsIgnoreCase("Cookie2"))) {
                continue;
            }
            for (String value : field.getValue()) {
                if (!sendable(value)) {
                    continue;
                }
                if (one) {
                    if (first == null) {
                        first = new StringBuilder(value);
                    } else {
                        first.append("; ").append(value);
                    }
                } else {
                    second.append("Cookie2: ").append(value).append("\r\n");
                }
            }
        }
        return message.head(second.toString(), first == null ? null : first.toString());
    }

    /** What {@code put} throws comes out as an {@code IOException}. */
    void answered(Message message, AnswerReader.Head answer) throws IOException {
        try {
            handler.put(message.uri, answer.headers().map());
        } catch (RuntimeException failed) {
            throw new IOException(failed);
        }
    }

    private static boolean sendable(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\t' && (c < ' ' || c >= 127)) {
                return false;
            }
        }
        return true;
    }
}
