package java.net.http;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Flow;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import brolga.internal.httpclient.Publishers;
import brolga.internal.httpclient.RequestBuilder;

public abstract class HttpRequest {
    public interface Builder {
        Builder uri(URI uri);

        Builder expectContinue(boolean enable);

        Builder version(HttpClient.Version version);

        Builder header(String name, String value);

        Builder headers(String... headers);

        Builder timeout(Duration duration);

        Builder setHeader(String name, String value);

        Builder GET();

        Builder POST(BodyPublisher bodyPublisher);

        Builder PUT(BodyPublisher bodyPublisher);

        Builder DELETE();

        default Builder HEAD() {
            return method("HEAD", BodyPublishers.noBody());
        }

        Builder method(String method, BodyPublisher bodyPublisher);

        HttpRequest build();

        Builder copy();
    }

    public interface BodyPublisher extends Flow.Publisher<ByteBuffer> {
        long contentLength();
    }

    public static class BodyPublishers {
        private BodyPublishers() {}

        public static BodyPublisher fromPublisher(Flow.Publisher<? extends ByteBuffer> publisher) {
            return Publishers.from(publisher, -1);
        }

        public static BodyPublisher fromPublisher(Flow.Publisher<? extends ByteBuffer> publisher,
                long contentLength) {
            if (contentLength <= 0) {
                throw new IllegalArgumentException("non-positive contentLength: " + contentLength);
            }
            return Publishers.from(publisher, contentLength);
        }

        public static BodyPublisher ofString(String body) {
            return ofString(body, StandardCharsets.UTF_8);
        }

        public static BodyPublisher ofString(String s, Charset charset) {
            return ofByteArray(s.getBytes(charset));
        }

        public static BodyPublisher ofInputStream(Supplier<? extends InputStream> streamSupplier) {
            return Publishers.stream(streamSupplier);
        }

        public static BodyPublisher ofByteArray(byte[] buf) {
            return Publishers.bytes(buf, 0, buf.length);
        }

        public static BodyPublisher ofByteArray(byte[] buf, int offset, int length) {
            Objects.checkFromIndexSize(offset, length, buf.length);
            return Publishers.bytes(buf, offset, length);
        }

        public static BodyPublisher ofFile(Path path) throws FileNotFoundException {
            return Publishers.file(path);
        }

        public static BodyPublisher ofByteArrays(Iterable<byte[]> iter) {
            return Publishers.arrays(iter);
        }

        public static BodyPublisher noBody() {
            return Publishers.bytes(new byte[0], 0, 0);
        }

        public static BodyPublisher concat(BodyPublisher... publishers) {
            List<BodyPublisher> all = List.of(publishers);
            if (all.isEmpty()) {
                return noBody();
            }
            return all.size() == 1 ? all.get(0) : Publishers.concat(all);
        }
    }

    protected HttpRequest() {}

    public static Builder newBuilder(URI uri) {
        return new RequestBuilder().uri(uri);
    }

    public static Builder newBuilder(HttpRequest request, BiPredicate<String, String> filter) {
        return RequestBuilder.from(request, filter);
    }

    public static Builder newBuilder() {
        return new RequestBuilder();
    }

    public abstract Optional<BodyPublisher> bodyPublisher();

    public abstract String method();

    public abstract Optional<Duration> timeout();

    public abstract boolean expectContinue();

    public abstract URI uri();

    public abstract Optional<HttpClient.Version> version();

    public abstract HttpHeaders headers();

    @Override
    public final boolean equals(Object obj) {
        return obj == this || obj instanceof HttpRequest other && method().equals(other.method())
                && uri().equals(other.uri()) && headers().equals(other.headers());
    }

    @Override
    public final int hashCode() {
        return 31 * (31 * method().hashCode() + uri().hashCode()) + headers().hashCode();
    }
}
