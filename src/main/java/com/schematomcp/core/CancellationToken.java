package com.schematomcp.core;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cooperative cancellation signal shared between pipeline stages and their workers.
 *
 * <p>The token wraps an {@link AtomicBoolean} so it can be cancelled from any thread and observed
 * cheaply by workers between units of work.
 */
public final class CancellationToken {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    /**
     * Requests cancellation. Calling this method more than once has no additional effect.
     */
    public void cancel() {
        cancelled.set(true);
    }

    /**
     * Reports whether cancellation has been requested.
     *
     * @return {@code true} once {@link #cancel()} has been called
     */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * Throws if cancellation has been requested.
     *
     * @throws CancellationException if {@link #cancel()} has been called
     */
    public void throwIfCancelled() throws CancellationException {
        if (cancelled.get()) {
            throw new CancellationException("Operation cancelled");
        }
    }
}
