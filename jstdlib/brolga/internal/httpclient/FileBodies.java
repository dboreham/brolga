package brolga.internal.httpclient;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

import brolga.internal.http.Grammar;

/** The bodies that go to a file (their method pages, probe `HcStage3`). */
public final class FileBodies {
    private FileBodies() {}

    public static BodySubscriber<Path> file(Path file, OpenOption... options) {
        Objects.requireNonNull(file);
        OpenOption[] own = options.clone();
        for (OpenOption option : own) {
            Objects.requireNonNull(option);
            if (option == StandardOpenOption.READ
                    || option == StandardOpenOption.DELETE_ON_CLOSE) {
                throw new IllegalArgumentException("invalid openOptions: " + Arrays.toString(own));
            }
        }
        return new Stored(file, own);
    }

    public static BodyHandler<Path> handler(Path file, OpenOption... options) {
        // Checked now, and a subscriber is made for each response.
        file(file, options);
        OpenOption[] own = options.clone();
        return info -> new Stored(file, own);
    }

    public static BodyHandler<Path> download(Path directory, OpenOption... options) {
        Objects.requireNonNull(directory);
        OpenOption[] own = options.clone();
        for (OpenOption option : own) {
            if (Objects.requireNonNull(option) == StandardOpenOption.DELETE_ON_CLOSE) {
                throw new IllegalArgumentException("invalid option: " + option);
            }
        }
        if (!Files.exists(directory)) {
            throw new IllegalArgumentException("non-existent directory: " + directory);
        }
        if (!Files.isDirectory(directory)) {
            throw new IllegalArgumentException("not a directory: " + directory);
        }
        if (!Files.isWritable(directory)) {
            throw new IllegalArgumentException("non-writable directory: " + directory);
        }
        return info -> {
            String disposition = info.headers().firstValue("Content-Disposition").orElse(null);
            if (disposition == null) {
                throw refused("No Content-Disposition header in response");
            }
            return new Stored(directory.resolve(fileName(disposition)), own);
        };
    }

    private static UncheckedIOException refused(String why) {
        return new UncheckedIOException(new IOException(why));
    }

    /**
     * The name of a file directly in the folder: the last part of the {@code filename} parameter
     * of an {@code attachment}. The server chooses it, so nothing else is taken.
     */
    private static String fileName(String disposition) {
        int at = disposition.indexOf(';');
        if (at < 0 || !disposition.substring(0, at).equalsIgnoreCase("attachment")) {
            throw refused("Unknown Content-Disposition type in response");
        }
        String bad = "Bad Content-Disposition filename parameter in response";
        int end = disposition.length();
        while (true) {
            while (at < end && (disposition.charAt(at) == ';'
                    || Grammar.isBlank(disposition.charAt(at)))) {
                at++;
            }
            int from = at;
            while (at < end && Grammar.isTokenChar(disposition.charAt(at))) {
                at++;
            }
            String parameter = disposition.substring(from, at);
            at = skipBlanks(disposition, at);
            if (parameter.isEmpty() || at == end || disposition.charAt(at) != '=') {
                throw refused(bad);
            }
            at = skipBlanks(disposition, at + 1);
            StringBuilder value = new StringBuilder();
            if (at < end && disposition.charAt(at) == '"') {
                for (at++; at < end && disposition.charAt(at) != '"'; at++) {
                    if (disposition.charAt(at) == '\\' && at + 1 < end) {
                        at++;
                    }
                    value.append(disposition.charAt(at));
                }
                if (at == end) {
                    throw refused(bad);
                }
                at++;
            } else {
                while (at < end && Grammar.isTokenChar(disposition.charAt(at))) {
                    value.append(disposition.charAt(at++));
                }
            }
            at = skipBlanks(disposition, at);
            if (at < end && disposition.charAt(at) != ';') {
                throw refused(bad);
            }
            if (parameter.equalsIgnoreCase("filename")) {
                return lastPart(value.toString());
            }
            if (at == end) {
                throw refused(bad);
            }
        }
    }

    private static int skipBlanks(String text, int at) {
        while (at < text.length() && Grammar.isBlank(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static String lastPart(String value) {
        String name = value.substring(
                Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\')) + 1);
        boolean control = false;
        for (int i = 0; i < name.length(); i++) {
            control |= name.charAt(i) < ' ' || name.charAt(i) == 0x7f;
        }
        if (control || name.isBlank() || name.equals(".") || name.equals("..")) {
            throw refused("Prohibited Content-Disposition filename parameter: " + name);
        }
        return name;
    }

    /** Writes the body to a file, which is opened as the body begins. */
    private static final class Stored extends Subscribers.Own<Path> {
        private final Path file;
        private final OpenOption[] options;
        private final CompletableFuture<Path> body = new CompletableFuture<>();
        private OutputStream out;

        Stored(Path file, OpenOption[] options) {
            this.file = file;
            this.options = options;
        }

        @Override
        public CompletionStage<Path> getBody() {
            return body;
        }

        /**
         * Without {@code WRITE} or {@code APPEND} a file is not opened for writing, so there is no
         * stream and the first byte fails.
         */
        private OutputStream open() throws IOException {
            List<OpenOption> writing = new ArrayList<>();
            boolean writes = false;
            for (OpenOption option : options) {
                writes |= option == StandardOpenOption.WRITE
                        || option == StandardOpenOption.APPEND;
                if (option != StandardOpenOption.READ) {
                    writing.add(option);
                }
            }
            if (!writes) {
                if (!Files.exists(file)) {
                    throw new NoSuchFileException(file.toString());
                }
                return null;
            }
            return Files.newOutputStream(file, writing.toArray(new OpenOption[0]));
        }

        @Override
        public void onSubscribe(Flow.Subscription given) {
            Objects.requireNonNull(given);
            if (subscription != null) {
                given.cancel();
                return;
            }
            subscription = given;
            try {
                out = open();
            } catch (Throwable thrown) {
                given.cancel();
                body.completeExceptionally(thrown);
                return;
            }
            given.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            try {
                for (ByteBuffer buffer : item) {
                    byte[] bytes = new byte[buffer.remaining()];
                    buffer.get(bytes);
                    if (out == null) {
                        throw new IOException("the open options give no way to write " + file);
                    }
                    out.write(bytes);
                }
            } catch (IOException failed) {
                subscription.cancel();
                onError(failed);
            }
        }

        @Override
        public void onError(Throwable thrown) {
            try {
                close();
            } catch (IOException also) {
                thrown.addSuppressed(also);
            }
            body.completeExceptionally(thrown);
        }

        @Override
        public void onComplete() {
            try {
                close();
                body.complete(file);
            } catch (IOException failed) {
                body.completeExceptionally(failed);
            }
        }

        private void close() throws IOException {
            if (out != null) {
                out.close();
            }
        }
    }
}
