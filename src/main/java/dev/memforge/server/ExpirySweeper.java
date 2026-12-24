package dev.memforge.server;

import dev.memforge.command.CommandExecutor;
import dev.memforge.store.Database;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Active expiry: periodically deletes keys whose deadline has passed, including keys nobody reads.
 *
 * <p>A timer thread only queues work. The deletion itself runs on the command thread, in order with
 * client requests, because only that thread may use the {@link Database}. Each batch deletes at
 * most {@code batchSize} keys. If a batch was full, another one is queued right behind any waiting
 * client requests, so a large backlog cannot block clients for long.
 */
public final class ExpirySweeper implements AutoCloseable {

    private final CommandExecutor executor;
    private final Database database;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("memforge-expiry").daemon(true).factory());

    public ExpirySweeper(CommandExecutor executor, Database database, long intervalMillis, int batchSize) {
        if (intervalMillis <= 0 || batchSize <= 0) {
            throw new IllegalArgumentException("interval and batch size must be positive");
        }
        this.executor = Objects.requireNonNull(executor);
        this.database = Objects.requireNonNull(database);
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
    }

    public void start() {
        timer.scheduleWithFixedDelay(this::queueBatch, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    private void queueBatch() {
        try {
            executor.execute(this::runBatch);
        } catch (RejectedExecutionException e) {
            // The command thread is shutting down. Nothing left to sweep.
        } catch (RuntimeException e) {
            System.err.println("Could not queue expiry sweep: " + e); // keep the timer alive
        }
    }

    /** Runs on the command thread. */
    private void runBatch() {
        if (database.removeExpired(batchSize) >= batchSize) {
            queueBatch(); // probably more due keys: continue after any waiting client requests
        }
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
