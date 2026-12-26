import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads the classes of our library, one line each for the class itself and for each method and
 * field a lookup finds in it, and prints every public or protected method and field that the
 * JDK's class of that name declares and ours does not: class, name, descriptor, kind and visibility. A class that a program cannot name in a
 * class literal is left out.
 */
public class JdkMembers {
    public static void main(String[] args) throws Exception {
        var classes = new TreeSet<String>();
        Set<String> ours = new HashSet<>();
        var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = in.readLine()) != null; ) {
            String[] parts = line.split(" ");
            classes.add(parts[0]);
            if (parts.length > 1) {
                ours.add(line);
            }
        }
        var missing = new TreeSet<String>();
        for (String name : classes) {
            Class<?> jdk;
            try {
                jdk = Class.forName(name.replace('/', '.'), false, ClassLoader.getPlatformClassLoader());
            } catch (ClassNotFoundException e) {
                continue;
            }
            if (!nameable(jdk)) {
                continue;
            }
            fields(jdk, name, ours, missing);
            for (Method method : jdk.getDeclaredMethods()) {
                if ((method.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) == 0
                        || method.isSynthetic()) {
                    continue;
                }
                String type = MethodType.methodType(method.getReturnType(), method.getParameterTypes())
                        .descriptorString();
                String member = name + " " + method.getName() + " " + type;
                if (!ours.contains(member)) {
                    missing.add(member + kindAndVisibility(method.getModifiers()));
                }
            }
        }
        missing.forEach(System.out::println);
    }

    /** The public and protected fields of {@code jdk} that ours lacks, in the same form as its methods. */
    private static void fields(Class<?> jdk, String name, Set<String> ours, Set<String> missing) {
        for (Field field : jdk.getDeclaredFields()) {
            if ((field.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) == 0 || field.isSynthetic()) {
                continue;
            }
            String member = name + " " + field.getName() + " " + field.getType().descriptorString();
            if (!ours.contains(member)) {
                missing.add(member + kindAndVisibility(field.getModifiers()));
            }
        }
    }

    private static String kindAndVisibility(int modifiers) {
        return (Modifier.isStatic(modifiers) ? " static" : " virtual")
                + (Modifier.isPublic(modifiers) ? " public" : " protected");
    }

    /** Whether the class and every class around it is public or protected. */
    private static boolean nameable(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
            if ((c.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) == 0) {
                return false;
            }
        }
        return true;
    }
}
