import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

/** {@code Collections.rotate} against the formula of its documentation, for the ends of the int range. */
public class RotateByExtremes {
    public static void main(String[] args) {
        int wrong = 0;
        for (int size : new int[] {1, 2, 3, 7, 64, 99, 100, 101, 128, 1000}) {
            for (int distance : new int[] {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, Integer.MAX_VALUE, -1, 1}) {
                for (List<Integer> list : List.of(new ArrayList<Integer>(), new LinkedList<Integer>())) {
                    for (int i = 0; i < size; i++) {
                        list.add(i);
                    }
                    Collections.rotate(list, distance);
                    int at = 0;
                    boolean same = true;
                    for (int element : list) {
                        same &= element == Math.floorMod((long) at++ - distance, (long) size);
                    }
                    if (!same) {
                        wrong++;
                        System.out.println(list.getClass().getSimpleName() + " of " + size + " by " + distance);
                    }
                }
            }
        }
        System.out.println(wrong + " wrong");
    }
}
