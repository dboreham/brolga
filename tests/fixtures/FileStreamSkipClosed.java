import java.io.*;
import java.util.Arrays;

/**
 * Every method of the file streams and of RandomAccessFile with no open descriptor: a stream that was
 * closed, a descriptor another stream closed, one never opened, and standard input, output or error
 * closed. The argument picks the standard descriptor to close; with none, the other states run.
 */
public class FileStreamSkipClosed {
    interface Call {
        Object run() throws Exception;
    }

    static final StringBuilder log = new StringBuilder();

    static void say(String name, Call call) {
        String result;
        try {
            Object value = call.run();
            result = value instanceof byte[] bytes ? Arrays.toString(bytes) : String.valueOf(value);
        } catch (Exception e) {
            result = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        log.append(name).append(": ").append(result).append('\n');
    }

    static void input(String state, FileInputStream in) {
        byte[] two = new byte[2];
        say(state + " read()", () -> in.read());
        say(state + " read(byte[])", () -> in.read(two));
        say(state + " read(empty)", () -> in.read(new byte[0]));
        say(state + " read(byte[],0,2)", () -> in.read(two, 0, 2));
        say(state + " read(byte[],0,0)", () -> in.read(two, 0, 0));
        say(state + " readAllBytes", () -> in.readAllBytes());
        say(state + " readNBytes(0)", () -> in.readNBytes(0));
        say(state + " readNBytes(2)", () -> in.readNBytes(2));
        say(state + " readNBytes(byte[],0,0)", () -> in.readNBytes(two, 0, 0));
        say(state + " readNBytes(byte[],0,2)", () -> in.readNBytes(two, 0, 2));
        for (long n : new long[] {0, 1, -1}) {
            say(state + " skip " + n, () -> in.skip(n));
            say(state + " skipNBytes " + n, () -> {
                in.skipNBytes(n);
                return "done";
            });
        }
        say(state + " available", () -> in.available());
        say(state + " transferTo", () -> in.transferTo(new ByteArrayOutputStream()));
        say(state + " markSupported", () -> in.markSupported());
        say(state + " mark", () -> {
            in.mark(1);
            return "done";
        });
        say(state + " reset", () -> {
            in.reset();
            return "done";
        });
        say(state + " valid", () -> in.getFD().valid());
        say(state + " close", () -> {
            in.close();
            return "done";
        });
    }

    static void output(String state, FileOutputStream out) {
        say(state + " write(int)", () -> {
            out.write('x');
            return "done";
        });
        say(state + " write(byte[])", () -> {
            out.write(new byte[1]);
            return "done";
        });
        say(state + " write(empty)", () -> {
            out.write(new byte[0]);
            return "done";
        });
        say(state + " write(byte[],0,1)", () -> {
            out.write(new byte[1], 0, 1);
            return "done";
        });
        say(state + " write(byte[],0,0)", () -> {
            out.write(new byte[1], 0, 0);
            return "done";
        });
        say(state + " flush", () -> {
            out.flush();
            return "done";
        });
        say(state + " valid", () -> out.getFD().valid());
        say(state + " close", () -> {
            out.close();
            return "done";
        });
    }

    interface Write {
        void run() throws IOException;
    }

    static void done(String name, Write write) {
        say(name, () -> {
            write.run();
            return "done";
        });
    }

    static void random(RandomAccessFile file) {
        byte[] two = new byte[2];
        byte[] none = new byte[0];
        say("random read()", () -> file.read());
        say("random read(byte[])", () -> file.read(two));
        say("random read(empty)", () -> file.read(none));
        say("random read(byte[],0,2)", () -> file.read(two, 0, 2));
        say("random read(byte[],0,0)", () -> file.read(two, 0, 0));
        done("random readFully(byte[])", () -> file.readFully(two));
        done("random readFully(empty)", () -> file.readFully(none));
        done("random readFully(byte[],0,2)", () -> file.readFully(two, 0, 2));
        done("random readFully(byte[],0,0)", () -> file.readFully(two, 0, 0));
        for (int n : new int[] {0, 1, -1}) {
            say("random skipBytes " + n, () -> file.skipBytes(n));
        }
        done("random write(int)", () -> file.write('x'));
        done("random write(byte[])", () -> file.write(two));
        done("random write(empty)", () -> file.write(none));
        done("random write(byte[],0,2)", () -> file.write(two, 0, 2));
        done("random write(byte[],0,0)", () -> file.write(two, 0, 0));
        say("random getFilePointer", () -> file.getFilePointer());
        done("random seek 0", () -> file.seek(0));
        done("random seek -1", () -> file.seek(-1));
        say("random length", () -> file.length());
        done("random setLength 0", () -> file.setLength(0));
        done("random setLength -1", () -> file.setLength(-1));
        say("random readBoolean", () -> file.readBoolean());
        say("random readByte", () -> file.readByte());
        say("random readUnsignedByte", () -> file.readUnsignedByte());
        say("random readShort", () -> file.readShort());
        say("random readUnsignedShort", () -> file.readUnsignedShort());
        say("random readChar", () -> file.readChar());
        say("random readInt", () -> file.readInt());
        say("random readLong", () -> file.readLong());
        say("random readFloat", () -> file.readFloat());
        say("random readDouble", () -> file.readDouble());
        say("random readLine", () -> file.readLine());
        say("random readUTF", () -> file.readUTF());
        done("random writeBoolean", () -> file.writeBoolean(true));
        done("random writeByte", () -> file.writeByte(1));
        done("random writeShort", () -> file.writeShort(1));
        done("random writeChar", () -> file.writeChar(1));
        done("random writeInt", () -> file.writeInt(1));
        done("random writeLong", () -> file.writeLong(1));
        done("random writeFloat", () -> file.writeFloat(1));
        done("random writeDouble", () -> file.writeDouble(1));
        done("random writeBytes", () -> file.writeBytes("a"));
        done("random writeBytes empty", () -> file.writeBytes(""));
        done("random writeChars", () -> file.writeChars("a"));
        done("random writeChars empty", () -> file.writeChars(""));
        done("random writeUTF", () -> file.writeUTF("a"));
        done("random close", () -> file.close());
    }

    public static void main(String[] args) throws IOException {
        File file = File.createTempFile("skip", ".txt");
        file.deleteOnExit();
        try (FileOutputStream text = new FileOutputStream(file)) {
            text.write("abcdef".getBytes());
        }
        if (args.length == 0) {
            FileInputStream closedIn = new FileInputStream(file);
            closedIn.close();
            input("closed", closedIn);

            FileInputStream first = new FileInputStream(file);
            FileInputStream second = new FileInputStream(first.getFD());
            first.close();
            input("shared", second);

            input("never opened", new FileInputStream(new FileDescriptor()));

            FileOutputStream closedOut = new FileOutputStream(file, true);
            closedOut.close();
            output("closed", closedOut);

            FileOutputStream third = new FileOutputStream(file, true);
            FileOutputStream fourth = new FileOutputStream(third.getFD());
            third.close();
            output("shared", fourth);

            output("never opened", new FileOutputStream(new FileDescriptor()));

            RandomAccessFile random = new RandomAccessFile(file, "rw");
            random.close();
            random(random);
            System.out.print(log);
            return;
        }
        FileDescriptor descriptor = switch (args[0]) {
            case "in" -> FileDescriptor.in;
            case "out" -> FileDescriptor.out;
            default -> FileDescriptor.err;
        };
        switch (args[0]) {
            case "in" -> new FileInputStream(descriptor).close();
            case "out" -> System.out.close();
            default -> System.err.close();
        }
        // Another file opened now must not be what the closed descriptor's streams work on.
        try (FileInputStream other = new FileInputStream(file)) {
            input(args[0] + " as input", new FileInputStream(descriptor));
            output(args[0] + " as output", new FileOutputStream(descriptor));
            say("other next", () -> (char) other.read());
        }
        (args[0].equals("out") ? System.err : System.out).print(log);
    }
}
