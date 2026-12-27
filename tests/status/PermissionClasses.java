import java.security.Permissions;

/** Missing: the JDK's own permissions and their collection. */
public class PermissionClasses {
    public static void main(String[] args) {
        System.out.println(new Permissions().isReadOnly());
    }
}
