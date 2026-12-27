import java.lang.reflect.TypeVariable;

public class GenericSignatures<T> {
    public static void main(String[] args) {
        TypeVariable<?> variable = GenericSignatures.class.getTypeParameters()[0];
        System.out.println(variable.getGenericDeclaration());
    }
}
