package brolga.internal;

import java.io.IOException;
import java.net.InetSocketAddress;

/**
 * What a connecting socket asks once a program has set a default proxy selector. A program that
 * sets none links no selector.
 */
public abstract class SocksCheck {
    public static volatile SocksCheck installed;

    /** A socket the check does not concern: it connects where its owner has chosen. */
    public interface Direct {}

    public abstract void check(InetSocketAddress to) throws IOException;
}
