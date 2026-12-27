package java.net;

/** A user name and a password, as an {@link Authenticator} hands them over. */
public final class PasswordAuthentication {
    private final String userName;
    private final char[] password;

    public PasswordAuthentication(String userName, char[] password) {
        this.userName = userName;
        this.password = password.clone();
    }

    public String getUserName() {
        return userName;
    }

    /** The array that is kept, not a copy of it. */
    public char[] getPassword() {
        return password;
    }
}
