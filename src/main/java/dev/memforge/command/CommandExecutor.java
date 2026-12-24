package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Runs every request on one dedicated thread.
 *
 * <p>Connection threads call {@link #handle} and wait for the reply, while the real work happens
 * on the single {@code memforge-commands} thread. Because only that thread touches the data, no
 * command needs locks, each command is atomic, and all clients see one total order of commands.
 *
 * <p>Handing a {@link ClientSession} to the command thread and reading it back after the reply is
 * safe: {@link Future#get()} orders the two accesses.
 */
public final class CommandExecutor implements RequestHandler, Executor, AutoCloseable {

    private final RequestHandler delegate;
    private final ExecutorService commandThread = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("memforge-commands").daemon(true).factory());

    public CommandExecutor(RequestHandler delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    /**
     * Runs the request on the command thread and returns its reply.
     *
     * @throws RuntimeException the same exception the delegate threw. The command thread survives.
     */
    @Override
    public RespValue handle(ClientSession session, RespValue request) {
        Future<RespValue> reply = commandThread.submit(() -> delegate.handle(session, request));
        try {
            return reply.get();
        } catch (InterruptedException e) {
            // The request may still run later, but nobody will read its reply.
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a command", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        }
    }

    /**
     * Queues an internal task, such as an expiry sweep, to run on the command thread, and returns
     * without waiting. The task runs in order with client requests. An exception thrown by the task
     * is logged and does not stop the command thread.
     *
     * @throws java.util.concurrent.RejectedExecutionException if the executor has been closed
     */
    @Override
    public void execute(Runnable task) {
        Objects.requireNonNull(task, "task");
        commandThread.execute(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                System.err.println("Internal task failed: " + e);
            }
        });
    }

    /** Finishes the requests already queued, then stops the command thread. */
    @Override
    public void close() {
        commandThread.close();
    }
}
