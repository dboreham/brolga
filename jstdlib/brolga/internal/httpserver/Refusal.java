package brolga.internal.httpserver;

import java.io.IOException;

/** A request the server answers itself, with a status and a sentence, before closing. */
final class Refusal extends IOException {
    final int status;

    Refusal(int status, String detail) {
        super(detail);
        this.status = status;
    }
}
