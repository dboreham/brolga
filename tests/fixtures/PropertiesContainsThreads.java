import java.util.*;

/**
 * PropertiesContainsChanges in a program that starts a thread, which must not change an answer.
 */
public class PropertiesContainsThreads {
    static final class V {
        Runnable change = () -> { };

        @Override
        public boolean equals(Object other) {
            change.run();
            return false;
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }

    static void walk() {
        for (String change : new String[] {"none", "add and remove", "add", "remove and put back", "replace"}) {
            for (String method : new String[] {"contains", "containsValue", "values"}) {
                for (boolean held : new boolean[] {false, true}) {
                    Properties table = new Properties();
                    for (int i = 0; i < 4; i++) {
                        table.put("k" + i, "v" + i);
                    }
                    V value = new V();
                    int[] added = {0};
                    value.change = () -> {
                        switch (change) {
                            case "add and remove" -> {
                                table.put("new", "x");
                                table.remove("new");
                            }
                            // No more than the table holds without growing.
                            case "add" -> {
                                if (added[0] < 3) {
                                    table.put("new" + added[0]++, "x");
                                }
                            }
                            case "remove and put back" -> {
                                Object taken = table.remove("k0");
                                table.put("k0", taken);
                            }
                            case "replace" -> table.put("k1", "other");
                            default -> { }
                        }
                    };
                    if (held) {
                        table.put("held", value);
                    }
                    String result;
                    try {
                        result = String.valueOf(switch (method) {
                            case "contains" -> table.contains(value);
                            case "containsValue" -> table.containsValue(value);
                            default -> table.values().contains(value);
                        });
                    } catch (ConcurrentModificationException e) {
                        result = e.getClass().getSimpleName();
                    }
                    System.out.println(change + " " + method + (held ? " held: " : " absent: ") + result);
                }
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread other = new Thread(PropertiesContainsThreads::walk);
        other.start();
        other.join();
        walk();
    }
}
