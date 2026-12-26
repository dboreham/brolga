import java.util.Properties;

/** The order of the calls Properties makes on a program's own keys. */
public class PropertiesCallOrder {
    static final StringBuilder log = new StringBuilder();

    static final class Key {
        final int id;
        final int hash;

        Key(int id, int hash) {
            this.id = id;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            log.append(" h").append(id);
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            log.append(" e").append(((Key) other).id);
            return this == other;
        }
    }

    public static void main(String[] args) {
        Properties few = new Properties();
        for (int i = 0; i < 4; i++) {
            few.put(new Key(i, i), "v");
        }
        log.setLength(0);
        few.hashCode();
        System.out.println("hashCode of the table:" + log);
        Properties grown = new Properties();
        for (int i = 0; i < 30; i++) {
            log.setLength(0);
            grown.put(new Key(i, i % 3), "v");
        }
        System.out.println("the thirtieth put of keys with three hash codes:" + log);
    }
}
