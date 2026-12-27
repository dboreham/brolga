import java.util.ArrayList;
import java.util.List;

/** Differs: an equals that adds to the ArrayList that remove(Object) is searching. */
public class ListRemoveAddedByEquals {
    static final List<Object> list = new ArrayList<>(List.of("first", "second", "third"));

    static final class Grows {
        boolean grown;

        @Override
        public boolean equals(Object o) {
            if (!grown) {
                grown = true;
                list.add("more");
            }
            return "third".equals(o);
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    public static void main(String[] args) {
        try {
            System.out.println(list.remove(new Grows()) + " " + list);
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName());
        }
    }
}
