// File APIs that are not here yet: the descriptor of a random access file.
import java.io.RandomAccessFile;

public class FileSystem {
    public static void main(String[] args) throws Exception {
        System.out.println(new RandomAccessFile("data.bin", "r").getFD());
    }
}
