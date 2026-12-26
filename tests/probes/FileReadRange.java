import java.io.*;
import java.nio.file.*;

/** What FileInputStream.read(byte[], int, int) throws for a bad range, a null array and a closed stream. */
public class FileReadRange {
    static void one(String name, FileInputStream in, byte[] b, int off, int len) {
        try { System.out.println(name + ": " + in.read(b, off, len)); } catch (Throwable t) { System.out.println(name + ": " + t.getClass().getName() + ": " + t.getMessage()); }
    }
    public static void main(String[] a) throws Exception {
        Path f = Files.createTempFile("r", ""); Files.write(f, new byte[] {1, 2, 3, 4});
        for (boolean closed : new boolean[] {false, true}) {
            FileInputStream in = new FileInputStream(f.toFile()); if (closed) in.close();
            String s = closed ? "closed " : "open ";
            one(s + "2,5 of 3", in, new byte[3], 2, 5); one(s + "-1,1", in, new byte[3], -1, 1); one(s + "0,-1", in, new byte[3], 0, -1);
            one(s + "4,0 of 3", in, new byte[3], 4, 0); one(s + "3,0 of 3", in, new byte[3], 3, 0); one(s + "0,0", in, new byte[3], 0, 0);
            one(s + "max,max", in, new byte[3], Integer.MAX_VALUE, Integer.MAX_VALUE); one(s + "null", in, null, 0, 1); one(s + "null, bad", in, null, -1, 1);
            in.close();
        }
        Files.delete(f);
    }
}
