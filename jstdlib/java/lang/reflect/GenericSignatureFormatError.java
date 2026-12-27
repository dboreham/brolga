package java.lang.reflect;

/** Thrown where a generic signature does not have the form of JVMS 4.7.9. */
public class GenericSignatureFormatError extends ClassFormatError {
    public GenericSignatureFormatError() {
    }

    public GenericSignatureFormatError(String message) {
        super(message);
    }
}
