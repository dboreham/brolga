import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Every read, skip, mark and close of a class resource's stream, open, at its end and closed,
 * against a resource in a folder. {@code ResourceStreamsTest} writes the resources.
 */
public class ResourceStreams {
    static void one(String name, Callable<Object> call) {
        try {
            System.out.println("  " + name + " " + call.call());
        } catch (NullPointerException | IndexOutOfBoundsException e) {
            // The messages of these two differ.
            System.out.println("  " + name + " " + e.getClass().getSimpleName());
        } catch (Exception e) {
            System.out.println("  " + name + " " + e.getClass().getSimpleName() + " "
                    + e.getMessage());
        }
    }

    static String text(byte[] bytes) {
        return bytes.length + ":" + (bytes.length > 20 ? new String(bytes, 0, 20) : new String(bytes));
    }

    static void all(InputStream in, String tag) {
        one(tag + " read()", () -> in.read());
        one(tag + " read(b)", () -> in.read(new byte[2]));
        one(tag + " read(b,0,0)", () -> in.read(new byte[2], 0, 0));
        one(tag + " read(empty)", () -> in.read(new byte[0]));
        one(tag + " read(null)", () -> in.read(null));
        one(tag + " read(null,0,0)", () -> in.read(null, 0, 0));
        one(tag + " read(b,-1,1)", () -> in.read(new byte[2], -1, 1));
        one(tag + " read(b,1,5)", () -> in.read(new byte[2], 1, 5));
        one(tag + " available", () -> in.available());
        one(tag + " skip(0)", () -> in.skip(0));
        one(tag + " skip(-1)", () -> in.skip(-1));
        one(tag + " skipNBytes(0)", () -> {
            in.skipNBytes(0);
            return "ok";
        });
        one(tag + " skipNBytes(-1)", () -> {
            in.skipNBytes(-1);
            return "ok";
        });
        one(tag + " readNBytes(0)", () -> text(in.readNBytes(0)));
        one(tag + " readNBytes(1)", () -> text(in.readNBytes(1)));
        one(tag + " readNBytes(-1)", () -> text(in.readNBytes(-1)));
        one(tag + " readNBytes(b,0,1)", () -> in.readNBytes(new byte[2], 0, 1));
        one(tag + " readNBytes(b,0,0)", () -> in.readNBytes(new byte[2], 0, 0));
        one(tag + " readNBytes(null,0,0)", () -> in.readNBytes(null, 0, 0));
        one(tag + " markSupported", () -> in.markSupported());
        one(tag + " reset without mark", () -> {
            in.reset();
            return "ok";
        });
        one(tag + " mark", () -> {
            in.mark(100);
            return "ok";
        });
        one(tag + " read() after mark", () -> in.read());
        one(tag + " reset", () -> {
            in.reset();
            return "ok";
        });
        one(tag + " read() after reset", () -> in.read());
        one(tag + " transferTo", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            return in.transferTo(out) + " " + text(out.toByteArray());
        });
        one(tag + " transferTo(null)", () -> in.transferTo(null));
        one(tag + " readAllBytes", () -> text(in.readAllBytes()));
        one(tag + " end read()", () -> in.read());
        one(tag + " end read(b,0,0)", () -> in.read(new byte[2], 0, 0));
        one(tag + " end read(b)", () -> in.read(new byte[2]));
        one(tag + " end available", () -> in.available());
        one(tag + " end readNBytes(1)", () -> text(in.readNBytes(1)));
        one(tag + " end readAllBytes", () -> text(in.readAllBytes()));
    }

    static void walk(String name, Supplier<InputStream> open) throws IOException {
        System.out.println("== " + name);
        System.out.println(open.get().getClass().getName());
        all(open.get(), "open");
        InputStream in = open.get();
        in.close();
        one("close again", () -> {
            in.close();
            return "ok";
        });
        all(in, "closed");
        one("closed skip(1)", () -> in.skip(1));
        one("closed skipNBytes(1)", () -> {
            in.skipNBytes(1);
            return "ok";
        });
        InputStream marked = open.get();
        marked.read();
        marked.mark(1);
        marked.readNBytes(2);
        one("past the mark's limit", () -> {
            marked.reset();
            return marked.read();
        });
        // A skip past the end is left out: a file takes it, this stream stops at the end.
        if (!name.equals("empty")) {
            InputStream skipping = open.get();
            one("skip(1)", () -> skipping.skip(1) + " " + skipping.available());
        }
    }

    public static void main(String[] args) throws IOException {
        walk("short", () -> ResourceStreams.class.getResourceAsStream("streams/short.txt"));
        walk("long", () -> ResourceStreams.class.getClassLoader()
                .getResourceAsStream("streams/long.txt"));
        walk("empty", () -> ClassLoader.getSystemResourceAsStream("streams/empty.txt"));
    }
}
