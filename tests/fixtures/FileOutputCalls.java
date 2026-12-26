import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class FileOutputCalls {
    static class Logged extends FileOutputStream {
        Logged(String name) throws IOException { super(name); }
        @Override public void write(int b) throws IOException { System.out.println("    write(int " + b + ")"); super.write(b); }
        @Override public void write(byte[] b) throws IOException { System.out.println("    write(byte[] " + (b == null ? "null" : b.length) + ")"); super.write(b); }
        @Override public void write(byte[] b, int off, int len) throws IOException { System.out.println("    write(byte[], " + off + ", " + len + ")"); super.write(b, off, len); }
        @Override public void flush() throws IOException { System.out.println("    flush"); super.flush(); }
        @Override public void close() throws IOException { System.out.println("    close"); super.close(); }
    }

    interface Action { void run() throws Exception; }

    static void call(String name, Action a) {
        System.out.println(name);
        try {
            a.run();
        } catch (NullPointerException e) {
            System.out.println("  " + e.getClass().getName());
        } catch (Exception e) {
            System.out.println("  " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        Logged f = new Logged("out.bin");
        call("write(int)", () -> f.write('a'));
        call("write(byte[])", () -> f.write(new byte[] {'b', 'c'}));
        call("write(byte[0])", () -> f.write(new byte[0]));
        call("write(null)", () -> f.write((byte[]) null));
        call("write(range)", () -> f.write(new byte[] {'d', 'e'}, 1, 1));
        call("write(bad range)", () -> f.write(new byte[2], 2, 1));
        call("flush", () -> f.flush());
        call("getFD", () -> f.getFD());
        call("print", () -> { PrintStream p = new PrintStream(f); p.print('g'); p.println("h"); p.write('i'); p.write(new byte[] {'j'}); p.flush(); });
        call("data", () -> { DataOutputStream d = new DataOutputStream(f); d.write('k'); d.writeInt(0x6c6d6e6f); d.write(new byte[] {'p'}); d.writeBytes("q"); });
        call("writer", () -> { Writer w = new OutputStreamWriter(f, StandardCharsets.UTF_8); w.write("rs"); w.write('t'); w.flush(); });
        call("buffered", () -> { BufferedOutputStream b = new BufferedOutputStream(f, 2); b.write('u'); b.write(new byte[] {'v', 'w', 'x'}); b.write(new byte[] {'y'}); b.flush(); });
        call("transferTo", () -> new ByteArrayInputStream(new byte[] {'z'}).transferTo(f));
        call("close", () -> f.close());
        call("write(int) closed", () -> f.write('a'));
        call("write(byte[]) closed", () -> f.write(new byte[] {'b'}));
        call("write(byte[0]) closed", () -> f.write(new byte[0]));
        call("write(null) closed", () -> f.write((byte[]) null));
        call("flush closed", () -> f.flush());
        call("close again", () -> f.close());
        System.out.println(new String(new FileInputStream("out.bin").readAllBytes(), StandardCharsets.ISO_8859_1));
    }
}
