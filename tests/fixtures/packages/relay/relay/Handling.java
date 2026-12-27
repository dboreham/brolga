package relay;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the relay does with messages, without any I/O. */
final class Handling {
    /** An answer's bytes, its status, and whether the connection ends after it. */
    record Reply(int status, byte[] bytes, boolean close) {}

    /** The bytes to send upstream for a request, or an error for one the relay does not take. */
    static byte[] upstreamRequest(Message request) throws HttpError {
        boolean post = request.first.equals("POST");
        if (!post && !request.first.equals("GET")) {
            throw new HttpError(501);
        }
        minimum(request.second);
        StringBuilder head = new StringBuilder()
                .append(request.first).append(' ').append(request.second)
                .append(" HTTP/1.1\r\nHost: upstream\r\n");
        String type = request.headers.get("content-type");
        if (type != null) {
            head.append("Content-Type: ").append(type).append("\r\n");
        }
        // A body goes on with its length whatever the method (RFC 9112, section 6): without one,
        // upstream would read it as the start of its next request.
        if (post || request.body.length > 0) {
            head.append("Content-Length: ").append(request.body.length).append("\r\n");
        }
        head.append("\r\n");
        return join(head, request.body);
    }

    /** The answer to a request, given what upstream said. */
    static Reply reply(Message request, Message upstream) throws HttpError {
        boolean close = !request.keepAlive(request.third);
        int status = Integer.parseInt(upstream.second);
        String type = upstream.headers.get("content-type");
        byte[] body = upstream.body;
        if (status == 200 && type != null && type.startsWith("application/json")) {
            body = process(body, request.second);
        }
        return answer(status, upstream.third, type, body, close);
    }

    static Reply error(int status, boolean close) {
        return error(status, close, true);
    }

    /** An error's answer; without {@code content} for a HEAD request, which takes a head only. */
    static Reply error(int status, boolean close, boolean content) {
        String reason = reason(status);
        byte[] body = (reason + "\n").getBytes(StandardCharsets.US_ASCII);
        Reply reply = answer(status, reason, "text/plain", body, close);
        if (content) {
            return reply;
        }
        byte[] head = Arrays.copyOf(reply.bytes(), reply.bytes().length - body.length);
        return new Reply(status, head, close);
    }

    private static Reply answer(int status, String reason, String type, byte[] body, boolean close) {
        StringBuilder head = new StringBuilder()
                .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        if (type != null) {
            head.append("Content-Type: ").append(type).append("\r\n");
        }
        // These two have no body, and a length would describe one.
        if (status != 204 && status != 304) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        if (close) {
            head.append("Connection: close\r\n");
        }
        head.append("\r\n");
        return new Reply(status, join(head, body), close);
    }

    private static String reason(int status) {
        return switch (status) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 408 -> "Request Timeout";
            case 413 -> "Content Too Large";
            case 431 -> "Request Header Fields Too Large";
            case 501 -> "Not Implemented";
            case 502 -> "Bad Gateway";
            case 504 -> "Gateway Timeout";
            default -> "Error";
        };
    }

    /** Head and body in one array, so that a small message is one write. */
    private static byte[] join(StringBuilder head, byte[] body) {
        byte[] first = head.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[first.length + body.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(body, 0, all, first.length, body.length);
        return all;
    }

    private static String parameter(String target, String name) {
        int at = target.indexOf('?');
        while (at >= 0) {
            int next = target.indexOf('&', at + 1);
            String pair = target.substring(at + 1, next < 0 ? target.length() : next);
            if (pair.startsWith(name) && pair.startsWith("=", name.length())) {
                return pair.substring(name.length() + 1);
            }
            at = next;
        }
        return null;
    }

    private static double minimum(String target) throws HttpError {
        String min = parameter(target, "min");
        if (min == null) {
            return 0;
        }
        try {
            return Double.parseDouble(min);
        } catch (NumberFormatException e) {
            throw new HttpError(400);
        }
    }

    /** Keeps the active items that cost at least {@code min} and carry {@code tag}. */
    private static byte[] process(byte[] body, String target) throws HttpError {
        double min = minimum(target);
        String tag = parameter(target, "tag");
        Object document;
        try {
            document = Json.read(new String(body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new HttpError(502);
        }
        if (!(document instanceof Map<?, ?> root) || !(root.get("items") instanceof List<?> items)) {
            throw new HttpError(502);
        }
        List<Object> kept = new ArrayList<>();
        double total = 0;
        for (Object element : items) {
            if (element instanceof Map<?, ?> item
                    && Boolean.TRUE.equals(item.get("active"))
                    && item.get("price") instanceof Number price
                    && price.doubleValue() >= min
                    && (tag == null || item.get("tags") instanceof List<?> tags && tags.contains(tag))) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", item.get("id"));
                out.put("name", item.get("name"));
                out.put("price", price);
                kept.add(out);
                total += price.doubleValue();
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", kept.size());
        result.put("total", total);
        result.put("items", kept);
        StringBuilder text = new StringBuilder(body.length);
        Json.write(text, result);
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }
}
