package java.util.stream;

/** The receiving end of one stage of a long pipeline, built when the terminal operation starts. */
interface LongReceiver {
    /** Takes the next value. False means this stage and everything after it want no more. */
    boolean take(long item);

    /** See Receiver.offer. */
    default boolean offer(long item) {
        return take(item);
    }

    /** Called once when no value will follow, whether the source ran out or a take said stop. */
    void done();
}
