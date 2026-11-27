package io.github.mrehder.reglet.internal;

import java.util.concurrent.CancellationException;

/** Cooperative cancellation through thread interruption (the C# {@code CancellationToken}). Internal API. */
public final class Cancellation {
    private Cancellation() {}

    /** Throws when the current thread was interrupted; the interrupt flag stays set for the caller. */
    public static void check() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("The operation was cancelled.");
        }
    }
}
