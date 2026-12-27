import java.util.ArrayList;
import java.util.List;

/** Asks a Class object only what every program could ask before. */
public class ClassMetadataUnused {
    interface Named {}

    static final class Box implements Named {}

    public static void main(String[] args) {
        class Local implements Named {}
        List<Object> values = new ArrayList<>();
        values.add(new Box());
        values.add(new Local());
        values.add(new int[1]);
        for (Object value : values) {
            Class<?> type = value.getClass();
            System.out.println(type.getName() + " " + type.getSimpleName() + " "
                    + (value instanceof Named));
        }
    }
}
