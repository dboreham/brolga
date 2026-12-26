package java.util.stream;

/** The receiving end of one stage of a double pipeline, built when the terminal operation starts. */
interface DoubleReceiver {
    /** Takes the next value. False means this stage and everything after it want no more. */
    boolean take(double item);

    /** See Receiver.offer. */
    default boolean offer(double item) {
        return take(item);
    }

    /** Called once when no value will follow, whether the source ran out or a take said stop. */
    void done();
}
