package brolga.internal;

import java.io.IOException;
import java.io.InputStream;

/** What more than one of the library's streams does. */
public final class Streams {
    // A small array means many reads, and a large one has to be cleared even by a skip that
    // finds the stream already at its end.
    private static final int LARGEST_ARRAY = 8192;

    private Streams() {
    }

    /**
     * Reads and discards n bytes, which is not negative, or up to the first -1, and returns how
     * many that were: fewer than n only after a -1. What a read throws passes through.
     */
    public static long discard(InputStream in, long n) throws IOException {
        // Every read of one skip gets the same array (probe InputStreamSkip). A skip shorter than
        // the limit clears no more than it can use.
        byte[] unwanted = new byte[(int) Math.min(n, LARGEST_ARRAY)];
        long done = 0;
        int got;
        // The two stops that InputStream.skip documents: the count and the end. A read of 0 is
        // neither, and the offset stays 0: probes InputStreamSkip and InflaterStreamSkip.
        while (done < n
                && (got = in.read(unwanted, 0, (int) Math.min(n - done, unwanted.length))) != -1) {
            done += got;
        }
        return done;
    }
}
