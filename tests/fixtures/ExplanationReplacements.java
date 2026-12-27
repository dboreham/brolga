import com.sun.net.httpserver.HttpServer;
import java.lang.reflect.TypeVariable;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.InputStream;
import java.text.DateFormat;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.ByteBuffer;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Scanner;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;
import java.util.logging.*;
import java.io.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ExplanationReplacements {
    static int sum(int[] a, int lo, int hi) {
        if (hi - lo == 1) return a[lo];
        int mid = (lo + hi) / 2;
        return sum(a, lo, mid) + sum(a, mid, hi);
    }

    public static class Messages extends ListResourceBundle {
        protected Object[][] getContents() { return new Object[][] {{"hello", "translated"}}; }
    }

    static final class Closer implements AutoCloseable {
        public void close() { System.out.println("closed"); }
    }

    // BEGIN replacement: References
    static void exampleReferences() throws Exception {
        LinkedHashMap<String, String> cache = new LinkedHashMap<>() {
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 1; }
        };
        cache.put("a", "1"); cache.put("b", "2"); System.out.println(cache.size());
        try (Closer c = new Closer()) { System.out.println("open"); }
        HashMap<String, String> attached = new HashMap<>();
        attached.put("key", "data"); attached.remove("key"); System.out.println(attached.size());
    }
    // END replacement: References

    // BEGIN replacement: ClassMetadata
    static void exampleClassMetadata() throws Exception {
        Class<?> type = String.class;
        System.out.println(type.getPackageName());
    }
    // END replacement: ClassMetadata

    // BEGIN replacement: GenericSignatures
    static void exampleGenericSignatures() throws Exception {
        Class<?> declaring = ArrayList.class;
        TypeVariable<?> element = declaring.getTypeParameters()[0];
        System.out.println(element.getName() + " is declared by " + declaring.getSimpleName());
    }
    // END replacement: GenericSignatures

    // BEGIN replacement: ResourceURLs
    static void exampleResourceURLs() throws Exception {
        try (InputStream resource = ExplanationReplacements.class.getResourceAsStream("/absent")) {
            System.out.println(resource == null);
        }
    }
    // END replacement: ResourceURLs

    // BEGIN replacement: NioChannels
    static void exampleNioChannels() throws Exception {
        ByteBuffer buffer = ByteBuffer.allocate(4);
        buffer.putInt(7);
        System.out.println(buffer.getInt(0));
    }
    // END replacement: NioChannels

    // BEGIN replacement: ScheduledExecutors
    static void exampleScheduledExecutors() throws Exception {
        Thread.sleep(1);
        System.out.println("delayed");
    }
    // END replacement: ScheduledExecutors

    // BEGIN replacement: ForkJoin
    static void exampleForkJoin() throws Exception {
        int[] a = {1, 2, 3, 4};
        System.out.println(sum(a, 0, 2) + sum(a, 2, 4));
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (Future<Integer> answer : pool.invokeAll(List.<Callable<Integer>>of(() -> 2, () -> 3))) {
                System.out.println(answer.get());
            }
        }
    }
    // END replacement: ForkJoin

    // BEGIN replacement: ConcurrencyExtras
    static void exampleConcurrencyExtras() throws Exception {
        CountDownLatch latch = new CountDownLatch(1); latch.countDown(); latch.await();
        System.out.println("latch");
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        lock.readLock().lock();
        try { System.out.println("read"); }
        finally { lock.readLock().unlock(); }
    }
    // END replacement: ConcurrencyExtras

    // BEGIN replacement: LoggingConfiguration
    static void exampleLoggingConfiguration() throws Exception {
        Logger logger = Logger.getLogger("explain");
        logger.setUseParentHandlers(false);
        Handler console = new ConsoleHandler();
        logger.addHandler(console);
        logger.removeHandler(console);
        console.close();
        Path log = Files.createTempFile("explain-log", ".txt");
        try {
            Handler file = new StreamHandler(Files.newOutputStream(log), new SimpleFormatter());
            logger.addHandler(file);
            logger.info("written");
            logger.removeHandler(file);
            file.close();
            System.out.println(Files.readString(log).contains("written"));
        } finally { Files.deleteIfExists(log); }
    }
    // END replacement: LoggingConfiguration

    // BEGIN replacement: TextSegmentation
    static void exampleTextSegmentation() throws Exception {
        String textToSplit = "a,b"; System.out.println(Arrays.toString(textToSplit.split(",")));
    }
    // END replacement: TextSegmentation

    // BEGIN replacement: FileWatching
    static void exampleFileWatching() throws Exception {
        Path watched = Files.createTempFile("watch", ".txt");
        try { System.out.println(Files.getLastModifiedTime(watched).toMillis() > 0); }
        finally { Files.deleteIfExists(watched); }
    }
    // END replacement: FileWatching

    // BEGIN replacement: MethodHandles
    static void exampleMethodHandles() throws Exception {
        String text = "abc"; System.out.println(text.length());
    }
    // END replacement: MethodHandles

    // BEGIN replacement: Preferences
    static void examplePreferences() throws Exception {
        Properties props = new Properties(); props.setProperty("k", "v");
        StringWriter writer = new StringWriter(); props.store(writer, null);
        Properties loaded = new Properties(); loaded.load(new StringReader(writer.toString()));
        System.out.println(loaded.getProperty("k"));
    }
    // END replacement: Preferences

    // BEGIN replacement: CompletableFuture
    static void exampleCompletableFuture() throws Exception {
        System.out.println(CompletableFuture.completedFuture("done").thenApply(String::length).toCompletableFuture().join());
        System.out.println(CompletableFuture.<String>failedFuture(new IllegalArgumentException("bad")).handle((value, error) -> error != null).join());
    }
    // END replacement: CompletableFuture

    // BEGIN replacement: Reflection
    static void exampleReflection() throws Exception {
        String text = "abc"; System.out.println(text.length());
    }
    // END replacement: Reflection

    // BEGIN replacement: Scanner
    static void exampleScanner() throws Exception {
        try (Scanner s = new Scanner("1,000.5 7").useLocale(Locale.US)) {
            System.out.println(s.nextDouble());
            System.out.println(s.nextInt());
        }
        try (Scanner s = new Scanner("1.000,5")) {
            String german = s.next();
            System.out.println(Double.parseDouble(german.replace(".", "").replace(',', '.')));
        }
    }
    // END replacement: Scanner

    // BEGIN replacement: Finalization
    static void exampleFinalization() throws Exception {
        try (Closer c = new Closer()) { System.out.println("used"); }
    }
    // END replacement: Finalization

    // BEGIN replacement: ThreadControl
    static void exampleThreadControl() throws Exception {
        Thread worker = new Thread(() -> { while (!Thread.currentThread().isInterrupted()) Thread.yield(); });
        worker.start(); worker.interrupt(); worker.join(); System.out.println("stopped");
        ReentrantLock pauseLock = new ReentrantLock();
        Condition resumed = pauseLock.newCondition();
        AtomicBoolean paused = new AtomicBoolean(true);
        Thread pauser = new Thread(() -> {
            pauseLock.lock();
            try {
                while (paused.get()) resumed.await();
                System.out.println("resumed");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pauseLock.unlock();
            }
        });
        pauser.start();
        pauseLock.lock();
        try { paused.set(false); resumed.signalAll(); } finally { pauseLock.unlock(); }
        pauser.join();
    }
    // END replacement: ThreadControl

    // BEGIN replacement: ClassLookup
    static void exampleClassLookup() throws Exception {
        Class<?> type = String.class;
        if (type == String.class) System.out.println("known");
    }
    // END replacement: ClassLookup

    // BEGIN replacement: Unsafe
    static void exampleUnsafe() throws Exception {
        AtomicInteger count = new AtomicInteger(); System.out.println(count.incrementAndGet());
    }
    // END replacement: Unsafe

    // BEGIN replacement: JavaSerialization
    static void exampleJavaSerialization() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes); output.writeInt(42); output.close();
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        System.out.println(input.readInt()); input.close();
    }
    // END replacement: JavaSerialization

    // BEGIN replacement: FileAttributes
    static void exampleFileAttributes() throws Exception {
        Path attrs = Files.createTempFile("attrs", ".txt");
        try { System.out.println(Files.getPosixFilePermissions(attrs) != null); }
        finally { Files.deleteIfExists(attrs); }
    }
    // END replacement: FileAttributes

    // BEGIN replacement: Logging
    static void exampleLogging() throws Exception {
        ResourceBundle messages = new Messages();
        Logger translated = Logger.getLogger("translated");
        translated.setUseParentHandlers(false);
        Handler capture = new Handler() {
            public void publish(LogRecord record) { System.out.println(new SimpleFormatter().formatMessage(record)); }
            public void flush() {}
            public void close() {}
        };
        translated.addHandler(capture);
        translated.info(messages.getString("hello"));
        System.getLogger("translated", messages).log(System.Logger.Level.INFO, "hello");
        translated.removeHandler(capture);
    }
    // END replacement: Logging

    // BEGIN replacement: URIAndURL
    static void exampleURIAndURL() throws Exception {
        java.net.URLConnection connection = java.net.URI.create("http://localhost:8080/").toURL().openConnection();
        connection.setUseCaches(false);
    }
    // END replacement: URIAndURL

    // BEGIN replacement: HttpClient
    static void exampleHttpClient() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:8080/")).build();
        HttpClient client = HttpClient.newHttpClient();
        CompletableFuture<Void> printed = client.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                .thenAccept(response -> response.body().forEach(System.out::println));
        printed.cancel(true);
    }
    // END replacement: HttpClient

    // BEGIN replacement: HttpServer
    static void exampleHttpServer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.stop(0);
    }
    // END replacement: HttpServer

    // BEGIN replacement: Sockets
    static void exampleSockets() throws Exception {
        InetAddress host = InetAddress.ofLiteral("127.0.0.1");
        System.out.println(new InetSocketAddress(host, 8080));
    }
    // END replacement: Sockets

    // BEGIN replacement: Jar
    static void exampleJar() throws Exception {
        Path extracted = Files.createTempFile("extracted", ".txt");
        try { Files.writeString(extracted, "inside"); System.out.println(Files.readString(extracted)); System.out.println(Files.readAllBytes(extracted).length); }
        finally { Files.deleteIfExists(extracted); }
    }
    // END replacement: Jar

    // BEGIN replacement: JMX
    static void exampleJMX() throws Exception {
        AtomicLong countLong = new AtomicLong(); System.out.println(countLong.incrementAndGet());
    }
    // END replacement: JMX

    // BEGIN replacement: Observable
    interface ChangeListener { void changed(String value); }
    static void exampleObservable() throws Exception {
        ChangeListener listener = value -> System.out.println(value);
        listener.changed("ready");
    }
    // END replacement: Observable

    // BEGIN replacement: LegacyDateTime
    static void exampleLegacyDateTime() throws Exception {
        Date epoch = new Date(0);
        DateFormat usDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, Locale.US);
        usDate.setTimeZone(TimeZone.getTimeZone("UTC"));
        System.out.println(usDate.format(epoch));
        DateFormat englishDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, Locale.ENGLISH);
        englishDate.setTimeZone(TimeZone.getTimeZone("UTC"));
        System.out.println(englishDate.format(epoch));
        DateFormat rootDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, Locale.ROOT);
        rootDate.setTimeZone(TimeZone.getTimeZone("UTC"));
        System.out.println(rootDate.format(epoch));
    }
    // END replacement: LegacyDateTime

    // BEGIN replacement: SecureRandom
    static void exampleSecureRandom() throws Exception {
        byte[] key = new byte[16];
        SecureRandom random = SecureRandom.getInstance("NativePRNG");
        random.nextBytes(key);
        System.out.println(key.length + " " + random.getAlgorithm());
    }
    // END replacement: SecureRandom

    public static void main(String[] args) throws Exception {
        exampleReferences();
        exampleClassMetadata();
        exampleResourceURLs();
        exampleGenericSignatures();
        exampleNioChannels();
        exampleScheduledExecutors();
        exampleForkJoin();
        exampleConcurrencyExtras();
        exampleLoggingConfiguration();
        exampleTextSegmentation();
        exampleFileWatching();
        exampleMethodHandles();
        examplePreferences();
        exampleCompletableFuture();
        exampleReflection();
        exampleScanner();
        exampleFinalization();
        exampleThreadControl();
        exampleClassLookup();
        exampleUnsafe();
        exampleJavaSerialization();
        exampleFileAttributes();
        exampleLogging();
        exampleURIAndURL();
        exampleSockets();
        exampleHttpServer();
        exampleHttpClient();
        exampleJar();
        exampleJMX();
        exampleObservable();
        exampleLegacyDateTime();
        exampleSecureRandom();
    }
}
