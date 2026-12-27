import java.util.concurrent.atomic.LongAdder;

public class GenericLibrarySupertypes {
    public static void main(String[] args) {
        System.out.println(LongAdder.class.getGenericSuperclass() == Number.class);
    }
}
