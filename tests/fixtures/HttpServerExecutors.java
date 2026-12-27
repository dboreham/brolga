import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Every way an executor can treat a task it does not drop, every way a handler can end, and
 * answers from another thread after the handler has returned, as on the JVM.
 */
public class HttpServerExecutors {
    static final AtomicInteger RUNS = new AtomicInteger();

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    static Thread started(Runnable task) {
        Thread thread = new Thread(task);
        thread.setUncaughtExceptionHandler((t, thrown) -> {});
        thread.start();
        return thread;
    }

    static Executor executor(String kind) {
        return switch (kind) {
            case "inline" -> Runnable::run;
            case "thread" -> HttpServerExecutors::started;
            case "twice" -> task -> {
                task.run();
                task.run();
            };
            case "throws an exception" -> task -> {
                throw new RejectedExecutionException("no");
            };
            case "throws an Error" -> task -> {
                throw new Error("no");
            };
            case "starts, then throws" -> task -> {
                started(task);
                pause(200);
                throw new RejectedExecutionException("late");
            };
            case "runs, then throws" -> task -> {
                task.run();
                throw new Error("after");
            };
            default -> null;
        };
    }

    /** Answers {@code e}, which may already be closed. */
    static void answer(HttpExchange e) {
        try {
            byte[] body = "body".getBytes(StandardCharsets.ISO_8859_1);
            e.sendResponseHeaders(200, body.length);
            e.getResponseBody().write(body);
            e.close();
        } catch (IOException closed) {
            // Nothing to tell.
        }
    }

    static HttpServer server(Executor executor) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/ok", e -> {
            RUNS.incrementAndGet();
            pause(400);
            answer(e);
        });
        server.createContext("/later", e -> started(() -> {
            pause(300);
            answer(e);
        }));
        server.createContext("/later/head", e -> {
            e.sendResponseHeaders(200, 4);
            started(() -> {
                pause(300);
                try {
                    e.getResponseBody().write("late".getBytes(StandardCharsets.ISO_8859_1));
                } catch (IOException closed) {
                    // Nothing to tell.
                }
                e.close();
            });
        });
        server.createContext("/throws/io", e -> {
            throw new IOException("handler");
        });
        server.createContext("/throws/runtime", e -> {
            throw new IllegalStateException("handler");
        });
        server.createContext("/throws/error", e -> {
            throw new Error("handler");
        });
        server.createContext("/throws/after", e -> {
            answer(e);
            throw new Error("handler");
        });
        server.start();
        return server;
    }

    static String ask(HttpServer server, String path) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.getAddress().getPort())) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write(("GET " + path
                    + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            InputStream in = socket.getInputStream();
            StringBuilder all = new StringBuilder();
            try {
                // Up to the body's end: the JVM may keep a connection open here.
                while (!all.toString().endsWith("body") && !all.toString().endsWith("late")) {
                    int b = in.read();
                    if (b < 0) {
                        break;
                    }
                    all.append((char) b);
                }
            } catch (SocketTimeoutException slow) {
                return "still waiting";
            } catch (IOException reset) {
                return "nothing";
            }
            return all.length() == 0 ? "nothing"
                    : all.substring(9, 12) + " " + all.substring(all.indexOf("\r\n\r\n") + 4);
        }
    }

    public static void main(String[] args) throws IOException {
        Logger.getLogger("com.sun.net.httpserver").setLevel(Level.OFF);
        for (String kind : new String[] {"none", "inline", "thread", "twice",
                "throws an exception", "throws an Error", "starts, then throws",
                "runs, then throws"}) {
            HttpServer server = server(executor(kind));
            for (int i = 0; i < 2; i++) {
                int before = RUNS.get();
                String got = ask(server, "/ok");
                // A run whose connection was closed under it may still be going.
                pause(600);
                System.out.println(kind + ": " + got + ", runs " + (RUNS.get() - before));
            }
            server.stop(0);
        }
        for (String kind : new String[] {"none", "thread"}) {
            HttpServer server = server(executor(kind));
            for (String path : new String[] {"/later", "/later/head", "/throws/after"}) {
                System.out.println(kind + " " + path + ": " + ask(server, path));
            }
            server.stop(0);
        }
        // With no executor a handler's failure closes the connection, and the server goes on.
        HttpServer server = server(null);
        for (String path : new String[] {"/throws/io", "/throws/runtime", "/throws/error", "/ok"}) {
            System.out.println(path + ": " + ask(server, path));
        }
        server.stop(0);
        System.exit(0);
    }
}
