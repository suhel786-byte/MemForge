package dev.memforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.memforge.command.ClientSession;
import dev.memforge.command.CommandExecutor;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import dev.memforge.testutil.MutableClock;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
class ExpirySweeperTest {

    private static final long START = 1_000_000;

    private final MutableClock clock = new MutableClock(START);
    private final Database database = new Database(clock);
    private CommandExecutor executor;
    private ExpirySweeper sweeper;

    private static Bytes b(String text) {
        return Bytes.copyOf(text.getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void setUp() {
        // The only "request" is a probe that reports how many keys are physically stored.
        // It runs on the command thread, the only thread allowed to touch the Database.
        executor = new CommandExecutor(
                (session, request) -> new IntegerValue(database.rawSize()));
    }

    @AfterEach
    void tearDown() {
        if (sweeper != null) {
            sweeper.close();
        }
        executor.close();
    }

    private long storedKeys() {
        RespValue reply = executor.handle(new ClientSession(), new IntegerValue(0));
        return ((IntegerValue) reply).value();
    }

    /** Adds keys on the command thread, each with the given deadline. */
    private void addKeys(int count, long deadlineMillis) {
        executor.execute(() -> {
            for (int i = 0; i < count; i++) {
                Bytes key = b("k" + i);
                database.put(key, new StringValue(b("v")));
                database.setExpiry(key, deadlineMillis);
            }
        });
    }

    private void waitUntilStoredKeysEquals(long expected) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (storedKeys() == expected) {
                return;
            }
            Thread.sleep(10);
        }
        assertEquals(expected, storedKeys(), "sweeper did not reach the expected key count in time");
    }

    @Test
    void removesDueKeysNobodyReads() throws Exception {
        addKeys(5, START + 100);
        assertEquals(5, storedKeys());

        sweeper = new ExpirySweeper(executor, database, 10, 1000);
        sweeper.start();

        Thread.sleep(100); // several sweep intervals pass with the clock standing still
        assertEquals(5, storedKeys()); // nothing is due yet, so nothing may be removed

        clock.advance(100);
        waitUntilStoredKeysEquals(0);
    }

    @Test
    void leavesKeysThatAreNotDue() throws Exception {
        addKeys(3, START + 1_000);
        executor.execute(() -> {
            database.put(b("no-ttl"), new StringValue(b("v")));
        });

        sweeper = new ExpirySweeper(executor, database, 10, 1000);
        sweeper.start();
        clock.advance(999);
        Thread.sleep(150);
        assertEquals(4, storedKeys());

        clock.advance(1);
        waitUntilStoredKeysEquals(1); // only the key without a deadline remains
    }

    @Test
    void clearsABacklogLargerThanOneBatch() throws Exception {
        addKeys(95, START + 10); // batch size 10 means at least 10 batches
        sweeper = new ExpirySweeper(executor, database, 10, 10);
        sweeper.start();

        clock.advance(10);
        waitUntilStoredKeysEquals(0);
    }

    @Test
    void clientRequestsAreServedBetweenBatches() throws Exception {
        addKeys(2_000, START + 10);
        sweeper = new ExpirySweeper(executor, database, 5, 1);
        sweeper.start();
        clock.advance(10);

        // With a batch size of 1 the sweep needs 2000 batches. Requests must still get through promptly.
        long start = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            storedKeys();
        }
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(true, elapsedMillis < 5_000, "requests were starved: " + elapsedMillis + " ms");
        waitUntilStoredKeysEquals(0);
    }

    @Test
    void closingTheSweeperStopsSweeping() throws Exception {
        addKeys(3, START + 10);
        sweeper = new ExpirySweeper(executor, database, 10, 1000);
        sweeper.start();
        sweeper.close();

        clock.advance(10);
        Thread.sleep(150);
        assertEquals(3, storedKeys()); // nothing swept after close
    }

    @Test
    void survivesTheExecutorClosingFirst() throws Exception {
        sweeper = new ExpirySweeper(executor, database, 10, 1000);
        sweeper.start();
        executor.close(); // the timer keeps firing against a closed executor
        Thread.sleep(100); // must not throw or kill anything; the test would hang or fail otherwise
    }

    @Test
    void rejectsInvalidSettings() {
        assertThrows(IllegalArgumentException.class, () -> new ExpirySweeper(executor, database, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new ExpirySweeper(executor, database, 10, 0));
    }
}
