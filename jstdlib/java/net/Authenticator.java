package java.net;

/**
 * A program's answer to a server or proxy that asks who is there. What a request says is held in
 * the authenticator while {@link #getPasswordAuthentication} runs and stays there afterwards, one
 * request at a time (probes `HcAuth` and `HcAuth2`). The default one is asked only by the static
 * methods here: an {@code HttpClient} asks the one it was built with.
 */
public abstract class Authenticator {
    /** Whether a proxy or a server asks. */
    public enum RequestorType {
        PROXY,
        SERVER
    }

    private static volatile Authenticator theDefault;

    private String host;
    private InetAddress site;
    private int port;
    private String protocol;
    private String prompt;
    private String scheme;
    private URL url;
    private RequestorType type;
    /** What URL connections keep for this authenticator, or null. */
    private Object urlStore;

    public Authenticator() {
    }

    /**
     * What URL connections keep for this authenticator: {@code made} if nothing was kept yet.
     * The caller holds its own lock, so that two threads get one object.
     */
    public final Object __jrtUrlStore(Object made) {
        if (urlStore == null) {
            urlStore = made;
        }
        return urlStore;
    }

    public static void setDefault(Authenticator a) {
        theDefault = a;
    }

    public static Authenticator getDefault() {
        return theDefault;
    }

    public static PasswordAuthentication requestPasswordAuthentication(InetAddress addr, int port,
            String protocol, String prompt, String scheme) {
        return requestPasswordAuthentication(theDefault, null, addr, port, protocol, prompt,
                scheme, null, RequestorType.SERVER);
    }

    public static PasswordAuthentication requestPasswordAuthentication(String host,
            InetAddress addr, int port, String protocol, String prompt, String scheme) {
        return requestPasswordAuthentication(theDefault, host, addr, port, protocol, prompt,
                scheme, null, RequestorType.SERVER);
    }

    public static PasswordAuthentication requestPasswordAuthentication(String host,
            InetAddress addr, int port, String protocol, String prompt, String scheme, URL url,
            RequestorType reqType) {
        return requestPasswordAuthentication(theDefault, host, addr, port, protocol, prompt,
                scheme, url, reqType);
    }

    public static PasswordAuthentication requestPasswordAuthentication(Authenticator authenticator,
            String host, InetAddress addr, int port, String protocol, String prompt,
            String scheme, URL url, RequestorType reqType) {
        Authenticator asked = authenticator != null ? authenticator : theDefault;
        return asked == null ? null : asked.requestPasswordAuthenticationInstance(
                host, addr, port, protocol, prompt, scheme, url, reqType);
    }

    public synchronized PasswordAuthentication requestPasswordAuthenticationInstance(String host,
            InetAddress addr, int port, String protocol, String prompt, String scheme, URL url,
            RequestorType reqType) {
        this.host = host;
        this.site = addr;
        this.port = port;
        this.protocol = protocol;
        this.prompt = prompt;
        this.scheme = scheme;
        this.url = url;
        this.type = reqType;
        return getPasswordAuthentication();
    }

    protected final String getRequestingHost() {
        return host;
    }

    protected final InetAddress getRequestingSite() {
        return site;
    }

    protected final int getRequestingPort() {
        return port;
    }

    protected final String getRequestingProtocol() {
        return protocol;
    }

    protected final String getRequestingPrompt() {
        return prompt;
    }

    protected final String getRequestingScheme() {
        return scheme;
    }

    protected PasswordAuthentication getPasswordAuthentication() {
        return null;
    }

    protected URL getRequestingURL() {
        return url;
    }

    protected RequestorType getRequestorType() {
        return type;
    }
}
