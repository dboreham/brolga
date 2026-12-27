package java.lang.reflect;

/** Thrown where a signature names a parameterized type that cannot be made. */
public class MalformedParameterizedTypeException extends RuntimeException {
    public MalformedParameterizedTypeException() {
    }

    public MalformedParameterizedTypeException(String message) {
        super(message);
    }
}
