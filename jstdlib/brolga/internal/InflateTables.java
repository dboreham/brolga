/*
 * Altered: translated to Java.
 *
 * inftrees.c, inftrees.h -- generate Huffman trees for efficient decoding, version 1.3.1
 * Copyright (C) 1995-2024 Mark Adler
 *
 * This software is provided 'as-is', without any express or implied
 * warranty.  In no event will the authors be held liable for any damages
 * arising from the use of this software.
 *
 * Permission is granted to anyone to use this software for any purpose,
 * including commercial applications, and to alter it and redistribute it
 * freely, subject to the following restrictions:
 *
 * 1. The origin of this software must not be misrepresented; you must not
 *    claim that you wrote the original software. If you use this software
 *    in a product, an acknowledgment in the product documentation would be
 *    appreciated but is not required.
 * 2. Altered source versions must be plainly marked as such, and must not be
 *    misrepresented as being the original software.
 * 3. This notice may not be removed or altered from any source distribution.
 *
 * Jean-loup Gailly        Mark Adler
 * jloup@gzip.org          madler@alumni.caltech.edu
 */

package brolga.internal;

/**
 * The decoding tables of {@link Inflate}. An entry packs zlib's code structure into an int, with
 * op in the low byte, bits in the next one and val in the upper half.
 *
 * <p>op 0 is a literal, 0000tttt links to a table of tttt index bits, 0001eeee is a length or
 * distance with eeee extra bits, 01100000 ends a block and 01000000 is an invalid code.
 */
public final class InflateTables {
    static final int CODES = 0;
    static final int LENS = 1;
    static final int DISTS = 2;

    private static final int MAXBITS = 15;

    // The largest tables that 286 length and literal codes of root 9, and 30 distance codes of
    // root 6, can need.
    private static final int ENOUGH_LENS = 852;
    private static final int ENOUGH_DISTS = 592;
    static final int ENOUGH = ENOUGH_LENS + ENOUGH_DISTS;

    /** The order in which a dynamic block gives the code length code lengths. */
    static final int[] ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    // Length codes 257..285 and two that are invalid
    private static final int[] LBASE = {
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258, 0, 0};
    private static final int[] LEXT = {
        16, 16, 16, 16, 16, 16, 16, 16, 17, 17, 17, 17, 18, 18, 18, 18,
        19, 19, 19, 19, 20, 20, 20, 20, 21, 21, 21, 21, 16, 203, 77};

    // Distance codes 0..29 and two that are invalid
    private static final int[] DBASE = {
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145,
        8193, 12289, 16385, 24577, 0, 0};
    private static final int[] DEXT = {
        16, 16, 16, 16, 17, 17, 18, 18, 19, 19, 20, 20, 21, 21, 22, 22,
        23, 23, 24, 24, 25, 25, 26, 26, 27, 27,
        28, 28, 29, 29, 64, 64};

    // The tables of the fixed code, built as zlib's BUILDFIXED does
    static final int LENFIX = 0;
    static final int DISTFIX = 512;
    static final int[] FIXED = new int[DISTFIX + 32];

    static {
        char[] lens = new char[288];
        char[] work = new char[288];

        // literal/length table
        int sym = 0;
        while (sym < 144) {
            lens[sym++] = 8;
        }
        while (sym < 256) {
            lens[sym++] = 9;
        }
        while (sym < 280) {
            lens[sym++] = 7;
        }
        while (sym < 288) {
            lens[sym++] = 8;
        }
        build(LENS, lens, 0, 288, FIXED, LENFIX, 9, work);

        // distance table
        for (sym = 0; sym < 32; sym++) {
            lens[sym] = 5;
        }
        build(DISTS, lens, 0, 32, FIXED, DISTFIX, 5, work);
    }

    private InflateTables() {}

    private static int entry(int op, int bits, int val) {
        return op | bits << 8 | val << 16;
    }

    /**
     * inflate_table. Builds the tables for the canonical Huffman code whose lengths are
     * {@code lens[first]} to {@code lens[first + codes - 1]}, starting at {@code table[start]}.
     * The lengths are at most 15. {@code work} holds at least {@code codes} entries.
     *
     * <p>Returns -1 for an over-subscribed or incomplete set of lengths. Otherwise the low byte is
     * the number of index bits of the root table, and the rest the number of entries used.
     */
    static int build(int type, char[] lens, int first, int codes, int[] table, int start, int rootBits,
            char[] work) {
        int[] count = new int[MAXBITS + 1];  // number of codes of each length
        int[] offs = new int[MAXBITS + 1];   // offsets in work for each length

        // accumulate lengths for codes
        for (int sym = 0; sym < codes; sym++) {
            count[lens[first + sym]]++;
        }

        // bound code lengths, force root to be within code lengths
        int root = rootBits;
        int max;
        for (max = MAXBITS; max >= 1; max--) {
            if (count[max] != 0) {
                break;
            }
        }
        if (root > max) {
            root = max;
        }
        if (max == 0) {
            // no symbols to code at all, so make a table that forces an error
            table[start] = entry(64, 1, 0);
            table[start + 1] = entry(64, 1, 0);
            return 2 << 8 | 1;
        }
        int min;
        for (min = 1; min < max; min++) {
            if (count[min] != 0) {
                break;
            }
        }
        if (root < min) {
            root = min;
        }

        // check for an over-subscribed or incomplete set of lengths
        int left = 1;
        for (int len = 1; len <= MAXBITS; len++) {
            left <<= 1;
            left -= count[len];
            if (left < 0) {
                return -1;
            }
        }
        if (left > 0 && (type == CODES || max != 1)) {
            return -1;
        }

        // sort symbols by length, and by symbol order within each length
        for (int len = 1; len < MAXBITS; len++) {
            offs[len + 1] = offs[len] + count[len];
        }
        for (int sym = 0; sym < codes; sym++) {
            if (lens[first + sym] != 0) {
                work[offs[lens[first + sym]]++] = (char) sym;
            }
        }

        // Symbols below match - 1 are literals, and those from match on have a base and extra bits.
        int[] base = null;
        int[] extra = null;
        int match;
        if (type == CODES) {
            match = 20;
        } else if (type == LENS) {
            base = LBASE;
            extra = LEXT;
            match = 257;
        } else {
            base = DBASE;
            extra = DEXT;
            match = 0;
        }

        int huff = 0;                // the code, with its bits reversed
        int sym = 0;                 // code symbol
        int len = min;               // code length
        int next = start;            // current table to fill in
        int curr = root;             // current table index bits
        int drop = 0;                // code bits to drop for the current table
        int low = -1;                // trigger a new sub-table when len > root
        int used = 1 << root;        // entries used
        int mask = used - 1;         // mask for comparing low

        checkSpace(type, used);

        // process all codes and make table entries
        for (;;) {
            int here;
            if (work[sym] + 1 < match) {
                here = entry(0, len - drop, work[sym]);
            } else if (work[sym] >= match) {
                here = entry(extra[work[sym] - match], len - drop, base[work[sym] - match]);
            } else {
                here = entry(32 + 64, len - drop, 0); // end of block
            }

            // replicate for the indices whose low len bits equal huff
            int incr = 1 << (len - drop);
            int fill = 1 << curr;
            min = fill;              // offset to the next table
            do {
                fill -= incr;
                table[next + (huff >> drop) + fill] = here;
            } while (fill != 0);

            // backwards increment the len-bit code huff
            incr = 1 << (len - 1);
            while ((huff & incr) != 0) {
                incr >>= 1;
            }
            if (incr != 0) {
                huff &= incr - 1;
                huff += incr;
            } else {
                huff = 0;
            }

            // go to the next symbol, update count and len
            sym++;
            if (--count[len] == 0) {
                if (len == max) {
                    break;
                }
                len = lens[first + work[sym]];
            }

            // create a new sub-table if needed
            if (len > root && (huff & mask) != low) {
                if (drop == 0) {
                    drop = root;
                }

                // increment past the last table
                next += min;

                // determine the length of the next table
                curr = len - drop;
                left = 1 << curr;
                while (curr + drop < max) {
                    left -= count[curr + drop];
                    if (left <= 0) {
                        break;
                    }
                    curr++;
                    left <<= 1;
                }

                used += 1 << curr;
                checkSpace(type, used);

                // point the root table entry to the sub-table
                low = huff & mask;
                table[start + low] = entry(curr, root, next - start);
            }
        }

        // An incomplete code is one code of one bit, which leaves one entry to fill.
        if (huff != 0) {
            table[next + huff] = entry(64, len - drop, 0);
        }

        return used << 8 | root;
    }

    private static void checkSpace(int type, int used) {
        if ((type == LENS && used > ENOUGH_LENS) || (type == DISTS && used > ENOUGH_DISTS)) {
            throw new IllegalStateException("decoding table overflow");
        }
    }
}
