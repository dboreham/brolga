package java.util.stream;

/** The receiving end of one stage of an int pipeline, built when the terminal operation starts. */
interface IntReceiver {
    /** Takes the next value. False means this stage and everything after it want no more. */
    boolean take(int item);

    /** See Receiver.offer. */
    default boolean offer(int item) {
        return take(item);
    }

    /** Called once when no value will follow, whether the source ran out or a take said stop. */
    void done();
}
