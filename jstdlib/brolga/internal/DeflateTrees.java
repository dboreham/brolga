/*
 * Altered: translated to Java.
 *
 * trees.c, deflate.h -- output deflated data using Huffman coding, version 1.3.1
 * Copyright (C) 1995-2024 Jean-loup Gailly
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
 * zlib's trees.c, with the part of deflate.h's state that it works on: the pending output, the
 * buffer of symbols laid over it, the bit buffer and the Huffman trees. The data type detection,
 * the fixed strategy and the empty block of a partial flush, which no caller here reaches, are
 * left out.
 */
abstract class DeflateTrees {
    static final int MIN_MATCH = 3;
    static final int MAX_MATCH = 258;

    private static final int LENGTH_CODES = 29;
    private static final int LITERALS = 256;
    private static final int L_CODES = LITERALS + 1 + LENGTH_CODES;
    private static final int D_CODES = 30;
    private static final int BL_CODES = 19;
    private static final int HEAP_SIZE = 2 * L_CODES + 1;
    private static final int MAX_BITS = 15;
    private static final int MAX_BL_BITS = 7;
    private static final int BUF_SIZE = 16;

    private static final int END_BLOCK = 256;
    private static final int REP_3_6 = 16;
    private static final int REPZ_3_10 = 17;
    private static final int REPZ_11_138 = 18;

    private static final int STORED_BLOCK = 0;
    private static final int STATIC_TREES = 1;
    private static final int DYN_TREES = 2;

    private static final int SMALLEST = 1;

    /** The default memLevel of 8 gives 16K symbols. */
    static final int LIT_BUFSIZE = 1 << 14;
    static final int PENDING_BUF_SIZE = LIT_BUFSIZE * 4;
    private static final int SYM_END = (LIT_BUFSIZE - 1) * 3;

    private static final byte[] extra_lbits = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3,
        4, 4, 4, 4, 5, 5, 5, 5, 0};
    private static final byte[] extra_dbits = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8,
        9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
    private static final byte[] extra_blbits = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 3, 7};
    private static final byte[] bl_order = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    // The tables of trees.h, made as tr_static_init makes them.
    private static final char[] static_lcode = new char[L_CODES + 2];
    private static final char[] static_llen = new char[L_CODES + 2];
    private static final char[] static_dcode = new char[D_CODES];
    private static final char[] static_dlen = new char[D_CODES];
    private static final byte[] dist_code = new byte[512];
    private static final byte[] length_code = new byte[MAX_MATCH - MIN_MATCH + 1];
    private static final int[] base_length = new int[LENGTH_CODES];
    private static final int[] base_dist = new int[D_CODES];

    static {
        int length = 0;
        int code;
        for (code = 0; code < LENGTH_CODES - 1; code++) {
            base_length[code] = length;
            for (int n = 0; n < 1 << extra_lbits[code]; n++) {
                length_code[length++] = (byte) code;
            }
        }
        // length 258 has its own code, which is shorter than code 284 with 5 extra bits
        length_code[length - 1] = (byte) code;

        int dist = 0;
        for (code = 0; code < 16; code++) {
            base_dist[code] = dist;
            for (int n = 0; n < 1 << extra_dbits[code]; n++) {
                dist_code[dist++] = (byte) code;
            }
        }
        dist >>= 7;     // from now on, all distances are divided by 128
        for (; code < D_CODES; code++) {
            base_dist[code] = dist << 7;
            for (int n = 0; n < 1 << (extra_dbits[code] - 7); n++) {
                dist_code[256 + dist++] = (byte) code;
            }
        }

        var count = new char[MAX_BITS + 1];
        int n = 0;
        while (n <= 143) {
            static_llen[n++] = 8;
            count[8]++;
        }
        while (n <= 255) {
            static_llen[n++] = 9;
            count[9]++;
        }
        while (n <= 279) {
            static_llen[n++] = 7;
            count[7]++;
        }
        while (n <= 287) {
            static_llen[n++] = 8;
            count[8]++;
        }
        // Codes 286 and 287 do not exist, but the canonical tree needs them.
        gen_codes(static_lcode, static_llen, L_CODES + 1, count);
        for (n = 0; n < D_CODES; n++) {
            static_dlen[n] = 5;
            static_dcode[n] = (char) bi_reverse(n, 5);
        }
    }

    /** A tree_desc with its static_tree_desc. fc holds ct_data's freq or code, dl its dad or len. */
    private static final class Tree {
        final char[] fc;
        final char[] dl;
        final char[] static_len_of;     // null for the bit length tree
        final byte[] extra_bits;
        final int extra_base;
        final int elems;
        final int max_length;
        int max_code;

        Tree(int size, char[] staticLengths, byte[] extraBits, int extraBase, int elems, int maxLength) {
            fc = new char[size];
            dl = new char[size];
            static_len_of = staticLengths;
            extra_bits = extraBits;
            extra_base = extraBase;
            this.elems = elems;
            max_length = maxLength;
        }
    }

    final byte[] pending_buf = new byte[PENDING_BUF_SIZE];
    int pending;        // bytes in pending_buf that are still to be written out
    int pending_out;    // where they start
    int sym_next;       // running index in the symbol buffer, which starts at LIT_BUFSIZE

    private int bi_buf;     // 16 bits
    int bi_valid;

    private final Tree l_desc = new Tree(HEAP_SIZE, static_llen, extra_lbits, LITERALS + 1, L_CODES, MAX_BITS);
    private final Tree d_desc = new Tree(2 * D_CODES + 1, static_dlen, extra_dbits, 0, D_CODES, MAX_BITS);
    private final Tree bl_desc = new Tree(2 * BL_CODES + 1, null, extra_blbits, 0, BL_CODES, MAX_BL_BITS);

    private final char[] bl_count = new char[MAX_BITS + 1];
    private final int[] heap = new int[2 * L_CODES + 1];
    private int heap_len;
    private int heap_max;
    private final byte[] depth = new byte[2 * L_CODES + 1];     // tie breaker for equal frequencies

    private int opt_len;        // bit length of the current block with optimal trees
    private int static_len;     // bit length of the current block with static trees

    final void put_byte(int c) {
        pending_buf[pending++] = (byte) c;
    }

    private void put_short(int w) {
        put_byte(w);
        put_byte(w >>> 8);
    }

    private static int bi_reverse(int code, int len) {
        int res = 0;
        do {
            res |= code & 1;
            code >>>= 1;
            res <<= 1;
        } while (--len > 0);
        return res >>> 1;
    }

    private void bi_flush() {
        if (bi_valid == 16) {
            put_short(bi_buf);
            bi_buf = 0;
            bi_valid = 0;
        } else if (bi_valid >= 8) {
            put_byte(bi_buf);
            bi_buf >>>= 8;
            bi_valid -= 8;
        }
    }

    private void bi_windup() {
        if (bi_valid > 8) {
            put_short(bi_buf);
        } else if (bi_valid > 0) {
            put_byte(bi_buf);
        }
        bi_buf = 0;
        bi_valid = 0;
    }

    private static void gen_codes(char[] code, char[] len, int max_code, char[] count) {
        var next_code = new int[MAX_BITS + 1];
        int running = 0;
        for (int bits = 1; bits <= MAX_BITS; bits++) {
            running = (running + count[bits - 1]) << 1;
            next_code[bits] = running;
        }
        for (int n = 0; n <= max_code; n++) {
            int length = len[n];
            if (length == 0) {
                continue;
            }
            code[n] = (char) bi_reverse(next_code[length]++, length);
        }
    }

    private void send_bits(int value, int length) {
        if (bi_valid > BUF_SIZE - length) {
            bi_buf = (bi_buf | value << bi_valid) & 0xffff;
            put_short(bi_buf);
            bi_buf = (value & 0xffff) >>> (BUF_SIZE - bi_valid);
            bi_valid += length - BUF_SIZE;
        } else {
            bi_buf = (bi_buf | value << bi_valid) & 0xffff;
            bi_valid += length;
        }
    }

    private void send_code(int c, Tree tree) {
        send_bits(tree.fc[c], tree.dl[c]);
    }

    private void init_block() {
        java.util.Arrays.fill(l_desc.fc, 0, L_CODES, (char) 0);
        java.util.Arrays.fill(d_desc.fc, 0, D_CODES, (char) 0);
        java.util.Arrays.fill(bl_desc.fc, 0, BL_CODES, (char) 0);
        l_desc.fc[END_BLOCK] = 1;
        opt_len = static_len = 0;
        sym_next = 0;
        on_new_block();
    }

    /** init_block also clears deflate.c's count of matches. */
    abstract void on_new_block();

    final void _tr_init() {
        bi_buf = 0;
        bi_valid = 0;
        init_block();
    }

    private boolean smaller(char[] freq, int n, int m) {
        return freq[n] < freq[m] || freq[n] == freq[m] && (depth[n] & 0xff) <= (depth[m] & 0xff);
    }

    private void pqdownheap(char[] freq, int k) {
        int v = heap[k];
        int j = k << 1;
        while (j <= heap_len) {
            if (j < heap_len && smaller(freq, heap[j + 1], heap[j])) {
                j++;
            }
            if (smaller(freq, v, heap[j])) {
                break;
            }
            heap[k] = heap[j];
            k = j;
            j <<= 1;
        }
        heap[k] = v;
    }

    private void gen_bitlen(Tree desc) {
        char[] freq = desc.fc;
        char[] dl = desc.dl;
        int max_code = desc.max_code;
        char[] stree = desc.static_len_of;
        int base = desc.extra_base;
        int max_length = desc.max_length;
        int h;
        int n;
        int bits;
        int overflow = 0;

        for (bits = 0; bits <= MAX_BITS; bits++) {
            bl_count[bits] = 0;
        }
        dl[heap[heap_max]] = 0;     // root of the heap
        for (h = heap_max + 1; h < HEAP_SIZE; h++) {
            n = heap[h];
            bits = dl[dl[n]] + 1;
            if (bits > max_length) {
                bits = max_length;
                overflow++;
            }
            dl[n] = (char) bits;    // overwrites the parent, which is no longer needed
            if (n > max_code) {
                continue;           // not a leaf node
            }
            bl_count[bits]++;
            int xbits = 0;
            if (n >= base) {
                xbits = desc.extra_bits[n - base];
            }
            int f = freq[n];
            opt_len += f * (bits + xbits);
            if (stree != null) {
                static_len += f * (stree[n] + xbits);
            }
        }
        if (overflow == 0) {
            return;
        }

        do {
            bits = max_length - 1;
            while (bl_count[bits] == 0) {
                bits--;
            }
            bl_count[bits]--;               // move one leaf down the tree
            bl_count[bits + 1] += 2;        // move one overflow item as its brother
            bl_count[max_length]--;
            overflow -= 2;
        } while (overflow > 0);

        for (bits = max_length; bits != 0; bits--) {
            n = bl_count[bits];
            while (n != 0) {
                int m = heap[--h];
                if (m > max_code) {
                    continue;
                }
                if (dl[m] != bits) {
                    opt_len += (bits - dl[m]) * freq[m];
                    dl[m] = (char) bits;
                }
                n--;
            }
        }
    }

    private void build_tree(Tree desc) {
        char[] freq = desc.fc;
        char[] dl = desc.dl;
        char[] stree = desc.static_len_of;
        int elems = desc.elems;
        int n;
        int m;
        int max_code = -1;
        int node;

        heap_len = 0;
        heap_max = HEAP_SIZE;
        for (n = 0; n < elems; n++) {
            if (freq[n] != 0) {
                heap[++heap_len] = max_code = n;
                depth[n] = 0;
            } else {
                dl[n] = 0;
            }
        }
        // The format wants at least two codes of non zero frequency.
        while (heap_len < 2) {
            node = heap[++heap_len] = max_code < 2 ? ++max_code : 0;
            freq[node] = 1;
            depth[node] = 0;
            opt_len--;
            if (stree != null) {
                static_len -= stree[node];
            }
        }
        desc.max_code = max_code;

        for (n = heap_len / 2; n >= 1; n--) {
            pqdownheap(freq, n);
        }
        node = elems;
        do {
            n = heap[SMALLEST];
            heap[SMALLEST] = heap[heap_len--];
            pqdownheap(freq, SMALLEST);
            m = heap[SMALLEST];

            heap[--heap_max] = n;       // keep the nodes sorted by frequency
            heap[--heap_max] = m;

            freq[node] = (char) (freq[n] + freq[m]);
            depth[node] = (byte) (Math.max(depth[n] & 0xff, depth[m] & 0xff) + 1);
            dl[n] = dl[m] = (char) node;
            heap[SMALLEST] = node++;
            pqdownheap(freq, SMALLEST);
        } while (heap_len >= 2);

        heap[--heap_max] = heap[SMALLEST];

        gen_bitlen(desc);
        gen_codes(freq, dl, max_code, bl_count);    // the codes replace the frequencies
    }

    private void scan_tree(Tree tree, int max_code) {
        char[] len = tree.dl;
        char[] bl = bl_desc.fc;
        int prevlen = -1;
        int curlen;
        int nextlen = len[0];
        int count = 0;
        int max_count = 7;
        int min_count = 4;

        if (nextlen == 0) {
            max_count = 138;
            min_count = 3;
        }
        len[max_code + 1] = (char) 0xffff;      // guard

        for (int n = 0; n <= max_code; n++) {
            curlen = nextlen;
            nextlen = len[n + 1];
            if (++count < max_count && curlen == nextlen) {
                continue;
            } else if (count < min_count) {
                bl[curlen] += (char) count;
            } else if (curlen != 0) {
                if (curlen != prevlen) {
                    bl[curlen]++;
                }
                bl[REP_3_6]++;
            } else if (count <= 10) {
                bl[REPZ_3_10]++;
            } else {
                bl[REPZ_11_138]++;
            }
            count = 0;
            prevlen = curlen;
            if (nextlen == 0) {
                max_count = 138;
                min_count = 3;
            } else if (curlen == nextlen) {
                max_count = 6;
                min_count = 3;
            } else {
                max_count = 7;
                min_count = 4;
            }
        }
    }

    private void send_tree(Tree tree, int max_code) {
        char[] len = tree.dl;
        int prevlen = -1;
        int curlen;
        int nextlen = len[0];
        int count = 0;
        int max_count = 7;
        int min_count = 4;

        if (nextlen == 0) {
            max_count = 138;
            min_count = 3;
        }

        for (int n = 0; n <= max_code; n++) {
            curlen = nextlen;
            nextlen = len[n + 1];
            if (++count < max_count && curlen == nextlen) {
                continue;
            } else if (count < min_count) {
                do {
                    send_code(curlen, bl_desc);
                } while (--count != 0);
            } else if (curlen != 0) {
                if (curlen != prevlen) {
                    send_code(curlen, bl_desc);
                    count--;
                }
                send_code(REP_3_6, bl_desc);
                send_bits(count - 3, 2);
            } else if (count <= 10) {
                send_code(REPZ_3_10, bl_desc);
                send_bits(count - 3, 3);
            } else {
                send_code(REPZ_11_138, bl_desc);
                send_bits(count - 11, 7);
            }
            count = 0;
            prevlen = curlen;
            if (nextlen == 0) {
                max_count = 138;
                min_count = 3;
            } else if (curlen == nextlen) {
                max_count = 6;
                min_count = 3;
            } else {
                max_count = 7;
                min_count = 4;
            }
        }
    }

    private int build_bl_tree() {
        scan_tree(l_desc, l_desc.max_code);
        scan_tree(d_desc, d_desc.max_code);
        build_tree(bl_desc);
        int max_blindex;
        for (max_blindex = BL_CODES - 1; max_blindex >= 3; max_blindex--) {
            if (bl_desc.dl[bl_order[max_blindex]] != 0) {
                break;
            }
        }
        opt_len += 3 * (max_blindex + 1) + 5 + 5 + 4;
        return max_blindex;
    }

    private void send_all_trees(int lcodes, int dcodes, int blcodes) {
        send_bits(lcodes - 257, 5);
        send_bits(dcodes - 1, 5);
        send_bits(blcodes - 4, 4);
        for (int rank = 0; rank < blcodes; rank++) {
            send_bits(bl_desc.dl[bl_order[rank]], 3);
        }
        send_tree(l_desc, lcodes - 1);
        send_tree(d_desc, dcodes - 1);
    }

    /** {@code buf} may be null when {@code stored_len} is zero. */
    final void _tr_stored_block(byte[] buf, int off, int stored_len, int last) {
        send_bits((STORED_BLOCK << 1) + last, 3);
        bi_windup();
        put_short(stored_len);
        put_short(~stored_len);
        if (stored_len != 0) {
            System.arraycopy(buf, off, pending_buf, pending, stored_len);
        }
        pending += stored_len;
    }

    final void _tr_flush_bits() {
        bi_flush();
    }

    private void compress_block(char[] lcode, char[] llen, char[] dcode, char[] dlen) {
        int sx = 0;
        if (sym_next != 0) {
            do {
                int dist = pending_buf[LIT_BUFSIZE + sx++] & 0xff;
                dist += (pending_buf[LIT_BUFSIZE + sx++] & 0xff) << 8;
                int lc = pending_buf[LIT_BUFSIZE + sx++] & 0xff;
                if (dist == 0) {
                    send_bits(lcode[lc], llen[lc]);
                } else {
                    // lc is the match length - MIN_MATCH
                    int code = length_code[lc];
                    send_bits(lcode[code + LITERALS + 1], llen[code + LITERALS + 1]);
                    int extra = extra_lbits[code];
                    if (extra != 0) {
                        send_bits(lc - base_length[code], extra);
                    }
                    dist--;
                    code = d_code(dist);
                    send_bits(dcode[code], dlen[code]);
                    extra = extra_dbits[code];
                    if (extra != 0) {
                        send_bits(dist - base_dist[code], extra);
                    }
                }
                if (pending >= LIT_BUFSIZE + sx) {
                    throw new IllegalStateException("pending output ran into the symbols");
                }
            } while (sx < sym_next);
        }
        send_bits(lcode[END_BLOCK], llen[END_BLOCK]);
    }

    /** Ends the block with whichever of the three kinds is shortest. {@code buf_off} is -1 if the
     * block's data has left the window. */
    final void _tr_flush_block(byte[] window, int buf_off, int stored_len, int last) {
        build_tree(l_desc);
        build_tree(d_desc);
        int max_blindex = build_bl_tree();

        int opt_lenb = (opt_len + 3 + 7) >>> 3;
        int static_lenb = (static_len + 3 + 7) >>> 3;
        if (static_lenb <= opt_lenb) {
            opt_lenb = static_lenb;
        }

        if (stored_len + 4 <= opt_lenb && buf_off >= 0) {
            _tr_stored_block(window, buf_off, stored_len, last);
        } else if (static_lenb == opt_lenb) {
            send_bits((STATIC_TREES << 1) + last, 3);
            compress_block(static_lcode, static_llen, static_dcode, static_dlen);
        } else {
            send_bits((DYN_TREES << 1) + last, 3);
            send_all_trees(l_desc.max_code + 1, d_desc.max_code + 1, max_blindex + 1);
            compress_block(l_desc.fc, l_desc.dl, d_desc.fc, d_desc.dl);
        }
        init_block();
        if (last != 0) {
            bi_windup();
        }
    }

    private static int d_code(int dist) {
        return dist < 256 ? dist_code[dist] : dist_code[256 + (dist >>> 7)];
    }

    /** _tr_tally_lit. True if the block must be flushed. */
    final boolean _tr_tally_lit(int c) {
        pending_buf[LIT_BUFSIZE + sym_next++] = 0;
        pending_buf[LIT_BUFSIZE + sym_next++] = 0;
        pending_buf[LIT_BUFSIZE + sym_next++] = (byte) c;
        l_desc.fc[c & 0xff]++;
        return sym_next == SYM_END;
    }

    /** _tr_tally_dist. {@code len} is the match length - MIN_MATCH. */
    final boolean _tr_tally_dist(int distance, int len) {
        pending_buf[LIT_BUFSIZE + sym_next++] = (byte) distance;
        pending_buf[LIT_BUFSIZE + sym_next++] = (byte) (distance >>> 8);
        pending_buf[LIT_BUFSIZE + sym_next++] = (byte) len;
        l_desc.fc[length_code[len] + LITERALS + 1]++;
        d_desc.fc[d_code(distance - 1)]++;
        return sym_next == SYM_END;
    }
}
