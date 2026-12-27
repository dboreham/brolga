import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.TypeVariable;

/** Calls each member the reflect type interfaces leave out. */
public class ReflectTypeMembers {
    @interface Mark {}

    static void annotations(AnnotatedElement element) {
        System.out.println(element.getAnnotation(Mark.class));
        System.out.println(element.getAnnotations().length);
        System.out.println(element.getAnnotationsByType(Mark.class).length);
        System.out.println(element.getDeclaredAnnotation(Mark.class));
        System.out.println(element.getDeclaredAnnotations().length);
        System.out.println(element.getDeclaredAnnotationsByType(Mark.class).length);
        System.out.println(element.isAnnotationPresent(Mark.class));
    }

    static void variables(TypeVariable<?> variable) {
        System.out.println(variable.getGenericDeclaration());
        System.out.println(variable.getAnnotatedBounds().length);
    }

    public static void main(String[] args) {
        annotations(String.class);
        variables(null);
    }
}
