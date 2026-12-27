import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Type;

/** Asks a Class object about its interfaces in a program that never calls getTypeName on a Type. */
public class ReflectClassOnly {
    public static void main(String[] args) {
        Object[] types = new Type[1];
        types[0] = String.class;
        System.out.println(types[0]);
        Object[] declarations = new GenericDeclaration[1];
        declarations[0] = int.class;
        System.out.println(declarations[0]);
        Object value = String.class;
        System.out.println(value instanceof AnnotatedElement);
        System.out.println(Type.class.isInstance(value));
        Object classes = new Class<?>[] {int.class};
        System.out.println(((Type[]) classes)[0]);
    }
}
