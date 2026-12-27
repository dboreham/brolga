package java.net;

import java.io.IOException;

/** Makes an object of what a connection reads. */
public abstract class ContentHandler {
    public ContentHandler() {
    }

    public abstract Object getContent(URLConnection urlc) throws IOException;

    /** The object, if one of {@code classes} takes it, else null. */
    @SuppressWarnings("rawtypes")
    public Object getContent(URLConnection urlc, Class[] classes) throws IOException {
        Object content = getContent(urlc);
        for (Class<?> wanted : classes) {
            if (wanted.isInstance(content)) {
                return content;
            }
        }
        return null;
    }
}
