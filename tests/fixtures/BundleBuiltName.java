import java.util.*;

/** A base name built at run time, in a program with no call of {@code newBundle}. */
public class BundleBuiltName {
    public static class Text extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[0][];
        }
    }

    public static void main(String[] args) {
        try {
            ResourceBundle.getBundle(BundleBuiltName.class.getName() + "$Text");
            System.out.println("found");
        } catch (MissingResourceException e) {
            System.out.println("missing");
        }
    }
}
