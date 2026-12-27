package java.security;

/** An identity, such as a user. There is no {@code javax.security.auth}, so no {@code implies}. */
public interface Principal {
    boolean equals(Object another);

    String toString();

    int hashCode();

    String getName();
}
