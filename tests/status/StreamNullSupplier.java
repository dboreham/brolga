import java.util.stream.StreamSupport;

public class StreamNullSupplier {
    public static void main(String[] args) {
        try {
            StreamSupport.intStream(null, 0, false);
            System.out.println("made");
        } catch (NullPointerException refused) {
            System.out.println("refused");
        }
    }
}
