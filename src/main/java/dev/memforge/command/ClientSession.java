package dev.memforge.command;

/**
 * State that belongs to one client connection.
 *
 * <p>A session belongs to one connection. Commands modify it on the command thread, and the
 * connection thread reads it after receiving the reply. {@code CommandExecutor} hands it over
 * safely, so the session itself needs no synchronization. Later milestones add per-connection state here, such as a queued transaction.
 */
public final class ClientSession {

    private boolean closeRequested;

    /** Asks the server to close the connection after the current reply has been sent. */
    public void requestClose() {
        closeRequested = true;
    }

    public boolean isCloseRequested() {
        return closeRequested;
    }
}
