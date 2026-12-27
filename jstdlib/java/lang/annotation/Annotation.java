package java.lang.annotation;

/** The interface every annotation interface extends. */
public interface Annotation {
    @Override
    boolean equals(Object obj);

    @Override
    int hashCode();

    @Override
    String toString();

    Class<? extends Annotation> annotationType();
}
