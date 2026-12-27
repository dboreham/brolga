/*
 * Altered: translated to Java.
 *
 * deflate.c, deflate.h -- compress data using the deflation algorithm, version 1.3.1
 * Copyright (C) 1995-2024 Jean-loup Gailly and Mark Adler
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

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.Adler32;

/**
 * zlib's compressor for the zlib and raw deflate formats, with the default window of 32 KiB and
 * memory level of 8. It compresses as zlib's release build does.
 *
 * <p>Left out, as no caller here can ask for it: the gzip wrapper and header, other window and
 * memory sizes, the Z_RLE and Z_FIXED strategies, Z_PARTIAL_FLUSH, the data type, and
 * deflateCopy, deflatePrime, deflatePending, deflateTune, deflateBound, deflateGetDictionary and
 * deflateResetKeep on its own.
 *
 * <p>The public fields are those of zlib's z_stream. Input is in {@link #input}, or in
 * {@link #inputBuffer} when that is null, and {@link #nextIn} is an index into whichever it is.
 * Output is likewise. No array or buffer is kept for a later call.
 *
 * <p>An instance holds a 64 KiB window, two tables of 32,768 chars and 64 KiB of pending output,
 * 256 KiB as in zconf.h's formula, and about 6 KiB of trees. It allocates nothing that grows
 * with the data.
 */
public final class Deflate extends DeflateTrees {
    public static final int Z_NO_FLUSH = 0;
    public static final int Z_SYNC_FLUSH = 2;
    public static final int Z_FULL_FLUSH = 3;
    public static final int Z_FINISH = 4;
    private static final int Z_BLOCK = 5;

    public static final int Z_OK = 0;
    public static final int Z_STREAM_END = 1;
    public static final int Z_STREAM_ERROR = -2;
    public static final int Z_BUF_ERROR = -5;

    private static final int Z_FILTERED = 1;
    private static final int Z_HUFFMAN_ONLY = 2;

    // block_state
    private static final int need_more = 0;
    private static final int block_done = 1;
    private static final int finish_started = 2;
    private static final int finish_done = 3;

    // status
    private static final int INIT_STATE = 0;
    private static final int BUSY_STATE = 1;
    private static final int FINISH_STATE = 2;

    private static final int W_BITS = 15;
    private static final int w_size = 1 << W_BITS;
    private static final int w_mask = w_size - 1;
    private static final int window_size = 2 * w_size;
    private static final int hash_bits = 15;
    private static final int hash_size = 1 << hash_bits;
    private static final int hash_mask = hash_size - 1;
    private static final int hash_shift = (hash_bits + MIN_MATCH - 1) / MIN_MATCH;

    private static final int MIN_LOOKAHEAD = MAX_MATCH + MIN_MATCH + 1;
    private static final int MAX_DIST = w_size - MIN_LOOKAHEAD;
    private static final int WIN_INIT = MAX_MATCH;
    private static final int TOO_FAR = 4096;
    private static final int MAX_STORED = 65535;
    private static final int PRESET_DICT = 0x20;
    private static final int Z_DEFLATED = 8;

    // configuration_table, by level. Level 0 stores, 1 to 3 are deflate_fast, the rest deflate_slow.
    private static final int[] good_length = {0, 4, 4, 4, 4, 8, 8, 8, 32, 32};
    private static final int[] max_lazy = {0, 4, 5, 6, 4, 16, 16, 32, 128, 258};
    private static final int[] nice_length = {0, 8, 16, 32, 16, 32, 128, 128, 258, 258};
    private static final int[] max_chain = {0, 4, 8, 32, 16, 32, 128, 256, 1024, 4096};

    // z_stream

    public byte[] input;
    public ByteBuffer inputBuffer;
    public int nextIn;
    public int availIn;
    public byte[] output;
    public ByteBuffer outputBuffer;
    public int nextOut;
    public int availOut;
    public long totalIn;
    public long totalOut;
    public String msg;
    public int adler;

    // deflate_state

    private int status;
    private int wrap;               // 1 for a zlib wrapper, -1 once its trailer is written
    private int last_flush;
    private final byte[] window = new byte[window_size];
    private final char[] prev = new char[w_size];
    private final char[] head = new char[hash_size];
    private int ins_h;
    private int block_start;        // negative once the block's start has left the window
    private int match_length;
    private int prev_match;
    private boolean match_available;
    private int strstart;
    private int match_start;
    private int lookahead;
    private int prev_length;
    private int max_chain_length;
    private int max_lazy_match;     // max_insert_length for deflate_fast
    private int level;
    private int strategy;
    private int good_match;
    private int nice_match;
    private int matches;            // the number of window slides deflate_stored owes the hash
    private int insert;             // bytes at end of window left to insert
    private int high_water;         // the window is initialized up to here
    private final Adler32 sum = new Adler32();

    /** deflateInit2. The level is 0 to 9 or -1, the strategy 0 to 2. */
    public Deflate(int level, int strategy, boolean nowrap) {
        if (level == -1) {
            level = 6;
        }
        if (level < 0 || level > 9 || strategy < 0 || strategy > Z_HUFFMAN_ONLY) {
            throw new IllegalStateException("level " + level + ", strategy " + strategy);
        }
        this.level = level;
        this.strategy = strategy;
        wrap = nowrap ? 0 : 1;
        deflateResetKeep();
        // zlib's lm_init clears the hash table here too; a new Java array is already clear
        lm_init();
    }

    /** deflateReset. */
    public void reset() {
        deflateResetKeep();
        CLEAR_HASH();
        lm_init();
    }

    private void deflateResetKeep() {
        totalIn = totalOut = 0;
        msg = null;
        pending = 0;
        pending_out = 0;
        if (wrap < 0) {
            wrap = -wrap;
        }
        status = INIT_STATE;
        sum.reset();
        adler = 1;
        last_flush = -2;
        _tr_init();
    }

    @Override
    void on_new_block() {
        matches = 0;
    }

    /** zlib's lm_init, without the clearing of the hash table. */
    private void lm_init() {
        configure();
        strstart = 0;
        block_start = 0;
        lookahead = 0;
        insert = 0;
        match_length = prev_length = MIN_MATCH - 1;
        match_available = false;
        ins_h = 0;
    }

    private void configure() {
        max_lazy_match = max_lazy[level];
        good_match = good_length[level];
        nice_match = nice_length[level];
        max_chain_length = max_chain[level];
    }

    private static int func(int level) {
        return level == 0 ? 0 : level <= 3 ? 1 : 2;
    }

    private void CLEAR_HASH() {
        Arrays.fill(head, (char) 0);
    }

    private int UPDATE_HASH(int h, byte c) {
        return (h << hash_shift ^ (c & 0xff)) & hash_mask;
    }

    /** Inserts the string at str and returns the previous head of its hash chain. */
    private int INSERT_STRING(int str) {
        ins_h = UPDATE_HASH(ins_h, window[str + (MIN_MATCH - 1)]);
        int match_head = prev[str & w_mask] = head[ins_h];
        head[ins_h] = (char) str;
        return match_head;
    }

    private void slide_hash() {
        for (int n = 0; n < hash_size; n++) {
            int m = head[n];
            head[n] = (char) (m >= w_size ? m - w_size : 0);
        }
        for (int n = 0; n < w_size; n++) {
            int m = prev[n];
            prev[n] = (char) (m >= w_size ? m - w_size : 0);
        }
    }

    private void fromInput(int from, byte[] to, int off, int len) {
        if (input != null) {
            System.arraycopy(input, from, to, off, len);
        } else {
            inputBuffer.get(from, to, off, len);
        }
    }

    private void toOutput(byte[] from, int off, int len) {
        if (output != null) {
            System.arraycopy(from, off, output, nextOut, len);
        } else {
            outputBuffer.put(nextOut, from, off, len);
        }
        nextOut += len;
        availOut -= len;
        totalOut += len;
    }

    /** Takes bytes into the check value. {@code sum} holds the same value as {@code adler}. */
    private void checksum(byte[] buf, int off, int len) {
        sum.update(buf, off, len);
        adler = (int) sum.getValue();
    }

    /** read_buf, into an array. */
    private int read_buf(byte[] buf, int off, int size) {
        int len = Math.min(availIn, size);
        if (len == 0) {
            return 0;
        }
        availIn -= len;
        fromInput(nextIn, buf, off, len);
        if (wrap == 1) {
            checksum(buf, off, len);
        }
        nextIn += len;
        totalIn += len;
        return len;
    }

    private void fill_window() {
        int n;
        int more;
        do {
            more = window_size - lookahead - strstart;

            // If the window is almost full, move the upper half down.
            if (strstart >= w_size + MAX_DIST) {
                System.arraycopy(window, w_size, window, 0, w_size - more);
                match_start -= w_size;
                strstart -= w_size;
                block_start -= w_size;
                if (insert > strstart) {
                    insert = strstart;
                }
                slide_hash();
                more += w_size;
            }
            if (availIn == 0) {
                break;
            }
            n = read_buf(window, strstart + lookahead, more);
            lookahead += n;

            if (lookahead + insert >= MIN_MATCH) {
                int str = strstart - insert;
                ins_h = window[str] & 0xff;
                ins_h = UPDATE_HASH(ins_h, window[str + 1]);
                while (insert != 0) {
                    ins_h = UPDATE_HASH(ins_h, window[str + MIN_MATCH - 1]);
                    prev[str & w_mask] = head[ins_h];
                    head[ins_h] = (char) str;
                    str++;
                    insert--;
                    if (lookahead + insert < MIN_MATCH) {
                        break;
                    }
                }
            }
        } while (lookahead < MIN_LOOKAHEAD && availIn != 0);

        // The matching reads past the data, so what it can reach is cleared once.
        if (high_water < window_size) {
            int curr = strstart + lookahead;
            int init;
            if (high_water < curr) {
                init = window_size - curr;
                if (init > WIN_INIT) {
                    init = WIN_INIT;
                }
                Arrays.fill(window, curr, curr + init, (byte) 0);
                high_water = curr + init;
            } else if (high_water < curr + WIN_INIT) {
                init = curr + WIN_INIT - high_water;
                if (init > window_size - high_water) {
                    init = window_size - high_water;
                }
                Arrays.fill(window, high_water, high_water + init, (byte) 0);
                high_water += init;
            }
        }
    }

    /** deflateSetDictionary, from an array or, when that is null, from a buffer. */
    public int setDictionary(byte[] dictionary, ByteBuffer buffer, int start, int dictLength) {
        if (wrap == 1 && status != INIT_STATE || lookahead != 0) {
            return Z_STREAM_ERROR;
        }
        int wrapped = wrap;
        byte[] savedInput = input;
        ByteBuffer savedBuffer = inputBuffer;
        int savedNext = nextIn;
        int savedAvail = availIn;
        long savedTotal = totalIn;
        input = dictionary;
        inputBuffer = buffer;

        // the check value of the whole dictionary, also of what will not fit the window
        if (wrapped == 1) {
            int done = 0;
            while (done < dictLength) {
                // the window is overwritten below, so a buffer's bytes pass through pending_buf
                int len = Math.min(dictLength - done, pending_buf.length - pending);
                fromInput(start + done, pending_buf, pending, len);
                checksum(pending_buf, pending, len);
                done += len;
            }
        }
        wrap = 0;                   // no check value in read_buf

        // a dictionary that fills the window replaces the history
        if (dictLength >= w_size) {
            if (wrapped == 0) {
                CLEAR_HASH();
                strstart = 0;
                block_start = 0;
                insert = 0;
            }
            start += dictLength - w_size;
            dictLength = w_size;
        }

        availIn = dictLength;
        nextIn = start;
        fill_window();
        while (lookahead >= MIN_MATCH) {
            int str = strstart;
            int n = lookahead - (MIN_MATCH - 1);
            do {
                ins_h = UPDATE_HASH(ins_h, window[str + MIN_MATCH - 1]);
                prev[str & w_mask] = head[ins_h];
                head[ins_h] = (char) str;
                str++;
            } while (--n != 0);
            strstart = str;
            lookahead = MIN_MATCH - 1;
            fill_window();
        }
        strstart += lookahead;
        block_start = strstart;
        insert = lookahead;
        lookahead = 0;
        match_length = prev_length = MIN_MATCH - 1;
        match_available = false;
        input = savedInput;
        inputBuffer = savedBuffer;
        nextIn = savedNext;
        availIn = savedAvail;
        totalIn = savedTotal;
        wrap = wrapped;
        return Z_OK;
    }

    /** deflateParams. The level is 0 to 9 or -1, the strategy 0 to 2. */
    public int params(int newLevel, int newStrategy) {
        if (newLevel == -1) {
            newLevel = 6;
        }
        if (newLevel < 0 || newLevel > 9 || newStrategy < 0 || newStrategy > Z_HUFFMAN_ONLY) {
            return Z_STREAM_ERROR;
        }
        if ((newStrategy != strategy || func(level) != func(newLevel)) && last_flush != -2) {
            // flush what was taken in with the old settings
            int err = deflate(Z_BLOCK);
            if (err == Z_STREAM_ERROR) {
                return err;
            }
            if (availIn != 0 || strstart - block_start + lookahead != 0) {
                return Z_BUF_ERROR;
            }
        }
        if (level != newLevel) {
            if (level == 0 && matches != 0) {
                if (matches == 1) {
                    slide_hash();
                } else {
                    CLEAR_HASH();
                }
                matches = 0;
            }
            level = newLevel;
            configure();
        }
        strategy = newStrategy;
        return Z_OK;
    }

    private void putShortMSB(int b) {
        put_byte(b >>> 8);
        put_byte(b);
    }

    private void flush_pending() {
        _tr_flush_bits();
        int len = Math.min(pending, availOut);
        if (len == 0) {
            return;
        }
        toOutput(pending_buf, pending_out, len);
        pending_out += len;
        pending -= len;
        if (pending == 0) {
            pending_out = 0;
        }
    }

    private static int RANK(int f) {
        return f * 2 - (f > 4 ? 9 : 0);
    }

    private int ERR_RETURN(int err) {
        msg = err == Z_STREAM_ERROR ? "stream error" : "buffer error";
        return err;
    }

    /** Whether the last block is started or written, after which no input is taken. */
    public boolean pastLastBlock() {
        return status == FINISH_STATE;
    }

    public int deflate(int flush) {
        if (flush != Z_NO_FLUSH && flush != Z_SYNC_FLUSH && flush != Z_FULL_FLUSH && flush != Z_FINISH
                && flush != Z_BLOCK) {
            throw new IllegalStateException("flush " + flush);
        }
        if (status == FINISH_STATE && flush != Z_FINISH) {
            return ERR_RETURN(Z_STREAM_ERROR);
        }
        if (availOut == 0) {
            return ERR_RETURN(Z_BUF_ERROR);
        }

        int old_flush = last_flush;
        last_flush = flush;

        if (pending != 0) {
            flush_pending();
            if (availOut == 0) {
                // the next call may find nothing to do, which is then no error
                last_flush = -1;
                return Z_OK;
            }
        } else if (availIn == 0 && RANK(flush) <= RANK(old_flush) && flush != Z_FINISH) {
            return ERR_RETURN(Z_BUF_ERROR);
        }

        // no more input after the first finish
        if (status == FINISH_STATE && availIn != 0) {
            return ERR_RETURN(Z_BUF_ERROR);
        }

        if (status == INIT_STATE && wrap == 0) {
            status = BUSY_STATE;
        }
        if (status == INIT_STATE) {
            int header = (Z_DEFLATED + ((W_BITS - 8) << 4)) << 8;
            int level_flags;
            if (strategy >= Z_HUFFMAN_ONLY || level < 2) {
                level_flags = 0;
            } else if (level < 6) {
                level_flags = 1;
            } else if (level == 6) {
                level_flags = 2;
            } else {
                level_flags = 3;
            }
            header |= level_flags << 6;
            if (strstart != 0) {
                header |= PRESET_DICT;
            }
            header += 31 - header % 31;

            putShortMSB(header);
            if (strstart != 0) {
                putShortMSB(adler >>> 16);
                putShortMSB(adler & 0xffff);
            }
            sum.reset();
            adler = 1;
            status = BUSY_STATE;

            // compression must start with an empty pending buffer
            flush_pending();
            if (pending != 0) {
                last_flush = -1;
                return Z_OK;
            }
        }

        if (availIn != 0 || lookahead != 0 || flush != Z_NO_FLUSH && status != FINISH_STATE) {
            int bstate = level == 0 ? deflate_stored(flush)
                    : strategy == Z_HUFFMAN_ONLY ? deflate_huff(flush)
                    : level <= 3 ? deflate_fast(flush)
                    : deflate_slow(flush);

            if (bstate == finish_started || bstate == finish_done) {
                status = FINISH_STATE;
            }
            if (bstate == need_more || bstate == finish_started) {
                if (availOut == 0) {
                    last_flush = -1;
                }
                return Z_OK;
            }
            if (bstate == block_done) {
                if (flush != Z_BLOCK) {     // Z_SYNC_FLUSH or Z_FULL_FLUSH
                    _tr_stored_block(null, 0, 0, 0);
                    if (flush == Z_FULL_FLUSH) {
                        CLEAR_HASH();       // forget history
                        if (lookahead == 0) {
                            strstart = 0;
                            block_start = 0;
                            insert = 0;
                        }
                    }
                }
                flush_pending();
                if (availOut == 0) {
                    last_flush = -1;
                    return Z_OK;
                }
            }
        }

        if (flush != Z_FINISH) {
            return Z_OK;
        }
        if (wrap <= 0) {
            return Z_STREAM_END;
        }
        putShortMSB(adler >>> 16);
        putShortMSB(adler & 0xffff);
        flush_pending();
        if (wrap > 0) {
            wrap = -wrap;       // write the trailer only once
        }
        return pending != 0 ? Z_OK : Z_STREAM_END;
    }

    private int longest_match(int cur_match) {
        byte[] w = window;
        int chain_length = max_chain_length;
        int scan = strstart;
        int match;
        int len;
        int best_len = prev_length;
        int nice = nice_match;
        int limit = strstart > MAX_DIST ? strstart - MAX_DIST : 0;
        int strend = strstart + MAX_MATCH;
        byte scan_end1 = w[scan + best_len - 1];
        byte scan_end = w[scan + best_len];

        if (prev_length >= good_match) {
            chain_length >>= 2;
        }
        // not beyond the end of the input, which makes the result deterministic
        if (nice > lookahead) {
            nice = lookahead;
        }

        do {
            match = cur_match;
            if (w[match + best_len] != scan_end || w[match + best_len - 1] != scan_end1
                    || w[match] != w[scan] || w[++match] != w[scan + 1]) {
                continue;
            }
            scan += 2;
            match++;
            do {
            } while (w[++scan] == w[++match] && w[++scan] == w[++match]
                    && w[++scan] == w[++match] && w[++scan] == w[++match]
                    && w[++scan] == w[++match] && w[++scan] == w[++match]
                    && w[++scan] == w[++match] && w[++scan] == w[++match]
                    && scan < strend);

            len = MAX_MATCH - (strend - scan);
            scan = strend - MAX_MATCH;

            if (len > best_len) {
                match_start = cur_match;
                best_len = len;
                if (len >= nice) {
                    break;
                }
                scan_end1 = w[scan + best_len - 1];
                scan_end = w[scan + best_len];
            }
        } while ((cur_match = prev[cur_match & w_mask]) > limit && --chain_length != 0);

        return Math.min(best_len, lookahead);
    }

    /** FLUSH_BLOCK_ONLY. */
    private void flush_block(int last) {
        _tr_flush_block(window, block_start >= 0 ? block_start : -1, strstart - block_start, last);
        block_start = strstart;
        flush_pending();
    }

    private int deflate_stored(int flush) {
        // the smallest block worth writing when not flushing or finishing
        int min_block = Math.min(PENDING_BUF_SIZE - 5, w_size);

        // copy whole blocks directly to the output as far as possible
        int len;
        int left;
        int have;
        int last = 0;
        int used = availIn;
        do {
            len = MAX_STORED;
            have = (bi_valid + 42) >> 3;        // header bytes
            if (availOut < have) {
                break;
            }
            have = availOut - have;
            left = strstart - block_start;      // bytes left in the window
            if (len > (long) left + availIn) {
                len = left + availIn;
            }
            if (len > have) {
                len = have;
            }
            if (len < min_block && (len == 0 && flush != Z_FINISH || flush == Z_NO_FLUSH
                    || len != left + availIn)) {
                break;
            }
            last = flush == Z_FINISH && len == left + availIn ? 1 : 0;
            _tr_stored_block(null, 0, 0, last);
            pending_buf[pending - 4] = (byte) len;
            pending_buf[pending - 3] = (byte) (len >> 8);
            pending_buf[pending - 2] = (byte) ~len;
            pending_buf[pending - 1] = (byte) (~len >> 8);
            flush_pending();

            if (left != 0) {
                if (left > len) {
                    left = len;
                }
                toOutput(window, block_start, left);
                block_start += left;
                len -= left;
            }
            if (len != 0) {
                copy_through(len);
            }
        } while (last == 0);

        // keep the last w_size bytes of what was copied in the window
        used -= availIn;
        if (used != 0) {
            if (used >= w_size) {
                matches = 2;            // clear hash
                fromInput(nextIn - w_size, window, 0, w_size);
                strstart = w_size;
                insert = strstart;
            } else {
                if (window_size - strstart <= used) {
                    strstart -= w_size;
                    System.arraycopy(window, w_size, window, 0, strstart);
                    if (matches < 2) {
                        matches++;      // a pending slide_hash
                    }
                    if (insert > strstart) {
                        insert = strstart;
                    }
                }
                fromInput(nextIn - used, window, strstart, used);
                strstart += used;
                insert += Math.min(used, w_size - insert);
            }
            block_start = strstart;
        }
        if (high_water < strstart) {
            high_water = strstart;
        }

        if (last != 0) {
            return finish_done;
        }
        if (flush != Z_NO_FLUSH && flush != Z_FINISH && availIn == 0 && strstart == block_start) {
            return block_done;
        }

        // fill the window with any remaining input
        have = window_size - strstart;
        if (availIn > have && block_start >= w_size) {
            block_start -= w_size;
            strstart -= w_size;
            System.arraycopy(window, w_size, window, 0, strstart);
            if (matches < 2) {
                matches++;
            }
            have += w_size;
            if (insert > strstart) {
                insert = strstart;
            }
        }
        if (have > availIn) {
            have = availIn;
        }
        if (have != 0) {
            read_buf(window, strstart, have);
            strstart += have;
            insert += Math.min(have, w_size - insert);
        }
        if (high_water < strstart) {
            high_water = strstart;
        }

        // write a stored block to pending if it is worthy, or flushed and it fits
        have = (bi_valid + 42) >> 3;
        have = Math.min(PENDING_BUF_SIZE - have, MAX_STORED);
        min_block = Math.min(have, w_size);
        left = strstart - block_start;
        if (left >= min_block
                || (left != 0 || flush == Z_FINISH) && flush != Z_NO_FLUSH && availIn == 0 && left <= have) {
            len = Math.min(left, have);
            last = flush == Z_FINISH && availIn == 0 && len == left ? 1 : 0;
            _tr_stored_block(window, block_start, len, last);
            block_start += len;
            flush_pending();
        }
        return last != 0 ? finish_started : need_more;
    }

    /** read_buf straight into the output, for deflate_stored. */
    private void copy_through(int len) {
        if (output != null) {
            read_buf(output, nextOut, len);
            nextOut += len;
            availOut -= len;
            totalOut += len;
            return;
        }
        // Into a buffer the bytes pass through pending_buf, which is empty here.
        if (pending != 0 || sym_next != 0) {
            throw new IllegalStateException("pending output during a direct copy");
        }
        while (len != 0) {
            int n = read_buf(pending_buf, 0, Math.min(len, pending_buf.length));
            toOutput(pending_buf, 0, n);
            len -= n;
        }
    }

    private int deflate_fast(int flush) {
        int hash_head;
        boolean bflush;
        for (;;) {
            if (lookahead < MIN_LOOKAHEAD) {
                fill_window();
                if (lookahead < MIN_LOOKAHEAD && flush == Z_NO_FLUSH) {
                    return need_more;
                }
                if (lookahead == 0) {
                    break;
                }
            }
            hash_head = 0;
            if (lookahead >= MIN_MATCH) {
                hash_head = INSERT_STRING(strstart);
            }
            if (hash_head != 0 && strstart - hash_head <= MAX_DIST) {
                match_length = longest_match(hash_head);
            }
            if (match_length >= MIN_MATCH) {
                bflush = _tr_tally_dist(strstart - match_start, match_length - MIN_MATCH);
                lookahead -= match_length;

                // strings inside a long match are not inserted
                if (match_length <= max_lazy_match && lookahead >= MIN_MATCH) {
                    match_length--;     // the string at strstart is already in the table
                    do {
                        strstart++;
                        INSERT_STRING(strstart);
                    } while (--match_length != 0);
                    strstart++;
                } else {
                    strstart += match_length;
                    match_length = 0;
                    ins_h = window[strstart] & 0xff;
                    ins_h = UPDATE_HASH(ins_h, window[strstart + 1]);
                }
            } else {
                bflush = _tr_tally_lit(window[strstart]);
                lookahead--;
                strstart++;
            }
            if (bflush) {
                flush_block(0);
                if (availOut == 0) {
                    return need_more;
                }
            }
        }
        insert = Math.min(strstart, MIN_MATCH - 1);
        return finish_block(flush);
    }

    /** The end of deflate_fast, deflate_slow and deflate_huff, once the input is used up. */
    private int finish_block(int flush) {
        if (flush == Z_FINISH) {
            flush_block(1);
            return availOut == 0 ? finish_started : finish_done;
        }
        if (sym_next != 0) {
            flush_block(0);
            if (availOut == 0) {
                return need_more;
            }
        }
        return block_done;
    }

    private int deflate_slow(int flush) {
        int hash_head;
        boolean bflush;
        for (;;) {
            if (lookahead < MIN_LOOKAHEAD) {
                fill_window();
                if (lookahead < MIN_LOOKAHEAD && flush == Z_NO_FLUSH) {
                    return need_more;
                }
                if (lookahead == 0) {
                    break;
                }
            }
            hash_head = 0;
            if (lookahead >= MIN_MATCH) {
                hash_head = INSERT_STRING(strstart);
            }

            prev_length = match_length;
            prev_match = match_start;
            match_length = MIN_MATCH - 1;

            if (hash_head != 0 && prev_length < max_lazy_match && strstart - hash_head <= MAX_DIST) {
                match_length = longest_match(hash_head);
                if (match_length <= 5 && (strategy == Z_FILTERED
                        || match_length == MIN_MATCH && strstart - match_start > TOO_FAR)) {
                    match_length = MIN_MATCH - 1;
                }
            }
            // the previous match stands unless this one is longer
            if (prev_length >= MIN_MATCH && match_length <= prev_length) {
                int max_insert = strstart + lookahead - MIN_MATCH;
                bflush = _tr_tally_dist(strstart - 1 - prev_match, prev_length - MIN_MATCH);

                lookahead -= prev_length - 1;
                prev_length -= 2;
                do {
                    if (++strstart <= max_insert) {
                        INSERT_STRING(strstart);
                    }
                } while (--prev_length != 0);
                match_available = false;
                match_length = MIN_MATCH - 1;
                strstart++;

                if (bflush) {
                    flush_block(0);
                    if (availOut == 0) {
                        return need_more;
                    }
                }
            } else if (match_available) {
                bflush = _tr_tally_lit(window[strstart - 1]);
                if (bflush) {
                    flush_block(0);
                }
                strstart++;
                lookahead--;
                if (availOut == 0) {
                    return need_more;
                }
            } else {
                // wait for the next step to decide
                match_available = true;
                strstart++;
                lookahead--;
            }
        }
        if (match_available) {
            _tr_tally_lit(window[strstart - 1]);
            match_available = false;
        }
        insert = Math.min(strstart, MIN_MATCH - 1);
        return finish_block(flush);
    }

    private int deflate_huff(int flush) {
        boolean bflush;
        for (;;) {
            if (lookahead == 0) {
                fill_window();
                if (lookahead == 0) {
                    if (flush == Z_NO_FLUSH) {
                        return need_more;
                    }
                    break;
                }
            }
            match_length = 0;
            bflush = _tr_tally_lit(window[strstart]);
            lookahead--;
            strstart++;
            if (bflush) {
                flush_block(0);
                if (availOut == 0) {
                    return need_more;
                }
            }
        }
        insert = 0;
        return finish_block(flush);
    }
}
