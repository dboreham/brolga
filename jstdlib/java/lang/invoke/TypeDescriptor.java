package java.lang.invoke;

/** Marks a type or a method type. The library declares none of its methods on it. */
public interface TypeDescriptor {
    interface OfField<F extends OfField<F>> extends TypeDescriptor {
    }

    interface OfMethod<F extends OfField<F>, M extends OfMethod<F, M>> extends TypeDescriptor {
    }
}
