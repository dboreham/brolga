import java.text.ListFormat;
import java.util.AbstractList;
import java.util.List;
import java.util.Locale;

/** ListFormat.format of a list that is longer each time it is read as a whole. */
public class ListChanging {
    static class Growing extends AbstractList<String> {
        int size = 1;
        int reads;

        @Override
        public String get(int index) {
            return "e" + index;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public Object[] toArray() {
            reads++;
            Object[] all = super.toArray();
            size++;
            return all;
        }
    }

    public static void main(String[] args) {
        ListFormat format = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        Growing list = new Growing();
        for (int i = 0; i < 4; i++) {
            System.out.println(format.format((List<String>) list) + " | " + list.reads);
        }
    }
}
