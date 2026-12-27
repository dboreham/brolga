package relay;

/** A message that cannot be accepted, and the status that answers it. */
final class HttpError extends Exception {
    final int status;

    HttpError(int status) {
        this.status = status;
    }
}
