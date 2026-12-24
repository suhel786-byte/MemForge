package dev.memforge.command;

import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;

/**
 * State that belongs to one client connection.
 *
 * <p>A session belongs to one connection. Commands modify it on the command thread, and the
 * connection thread reads it after receiving the reply. {@code CommandExecutor} hands it over
 * safely, so the session itself needs no synchronization. Later milestones add per-connection state here, such as a queued transaction.
 */
public final class ClientSession {

    private boolean closeRequested;
    /** What to log instead of the request as received. Null means: log the request itself. */
    private List<List<BulkString>> propagation;

    /** Asks the server to close the connection after the current reply has been sent. */
    public void requestClose() {
        closeRequested = true;
    }

    public boolean isCloseRequested() {
        return closeRequested;
    }

    /**
     * Called by a write command whose effect must be logged differently from the request, for
     * example {@code EXPIRE k 10} is logged as {@code PEXPIREAT k <absolute time>}, because replaying
     * "10 seconds" after a restart would give the wrong deadline.
     */
    public void propagateAs(List<List<BulkString>> commands) {
        propagation = List.copyOf(commands);
    }

    /** Called by a write command that turned out to change nothing, so nothing needs logging. */
    public void propagateNothing() {
        propagation = List.of();
    }

    /** Dispatcher use: forget any override left by an earlier request. */
    void resetPropagation() {
        propagation = null;
    }

    /** Dispatcher use: the override set by the command that just ran, or null if there is none. */
    List<List<BulkString>> takePropagation() {
        List<List<BulkString>> result = propagation;
        propagation = null;
        return result;
    }
}
