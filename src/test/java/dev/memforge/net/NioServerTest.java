package dev.memforge.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandRegistry;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.server.ExpirySweeper;
import dev.memforge.store.Database;
import dev.memforge.testutil.MutableClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Behavior specific to the event loop: partial writes, backpressure, and its task queue. */
@Timeout(60)
class NioServerTest {

    private NioServer server;

    private NioServer start(dev.memforge.command.RequestHandler handler) throws IOException {
        server = new NioServer(0, handler);
        server.start();
        return server;
    }

    private NioServer startWithCommands() throws IOException {
        return start(new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database())));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
    }

    // ---- threading ----

    @Test
    void handlerRunsOnTheEventLoopThread() throws IOException {
        AtomicReference<String> threadName = new AtomicReference<>();
        start((session, request) -> {
            threadName.set(Thread.currentThread().getName());
            return new SimpleString("ok");
        });
        try (RespTestClient client = new RespTestClient(server.port())) {
            assertEquals(new SimpleString("ok"), client.call("ANYTHING"));
        }
        assertEquals("memforge-event-loop", threadName.get());
    }

    @Test
    void queuedTasksRunOnTheLoopThreadWithoutAnyClientConnected() throws Exception {
        startWithCommands();
        CompletableFuture<String> ran = new CompletableFuture<>();
        server.execute(() -> ran.complete(Thread.currentThread().getName()));
        assertEquals("memforge-event-loop", ran.get(5, TimeUnit.SECONDS));
    }

    @Test
    void queuedTasksRunInOrder() throws Exception {
        startWithCommands();
        List<Integer> order = new ArrayList<>(); // only touched on the loop thread, then read after get()
        CompletableFuture<Void> done = new CompletableFuture<>();
        for (int i = 0; i < 100; i++) {
            int n = i;
            server.execute(() -> order.add(n));
        }
        server.execute(() -> done.complete(null));
        done.get(5, TimeUnit.SECONDS);
        for (int i = 0; i < 100; i++) {
            assertEquals(i, order.get(i));
        }
    }

    @Test
    void aFailingTaskDoesNotStopTheLoop() throws Exception {
        startWithCommands();
        server.execute(() -> {
            throw new IllegalStateException("simulated task bug");
        });
        try (RespTestClient client = new RespTestClient(server.port())) {
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void tasksAreRejectedBeforeStartAndAfterClose() throws Exception {
        NioServer notStarted = new NioServer(0, (s, r) -> new SimpleString("ok"));
        assertThrows(RejectedExecutionException.class, () -> notStarted.execute(() -> {}));

        startWithCommands();
        server.close();
        assertThrows(RejectedExecutionException.class, () -> server.execute(() -> {}));
    }

    @Test
    void activeExpiryRunsOnTheLoopThread() throws Exception {
        MutableClock clock = new MutableClock(1_000_000);
        Database database = new Database(clock);
        start(new CommandDispatcher(CommandRegistry.withDefaultCommands(database)));

        try (ExpirySweeper sweeper = new ExpirySweeper(server, database, 10, 1000);
                RespTestClient client = new RespTestClient(server.port())) {
            sweeper.start();
            for (int i = 0; i < 5; i++) {
                assertEquals(new SimpleString("OK"), client.call("SET", "k" + i, "v", "PX", "100"));
            }
            assertEquals(5, storedKeys(database));

            clock.advance(100);
            long deadline = System.nanoTime() + 10_000_000_000L;
            while (storedKeys(database) != 0) {
                assertTrue(System.nanoTime() < deadline, "sweeper never removed the keys");
                Thread.sleep(10);
            }
        }
    }

    /** Reads the key count on the loop thread, the only thread allowed to touch the database. */
    private int storedKeys(Database database) throws Exception {
        CompletableFuture<Integer> count = new CompletableFuture<>();
        server.execute(() -> count.complete(database.rawSize()));
        return count.get(5, TimeUnit.SECONDS);
    }

    // ---- partial writes and backpressure ----

    @Test
    void replyMuchLargerThanTheSocketBufferIsDeliveredCompletely() throws IOException {
        startWithCommands();
        String big = "x".repeat(16 * 1024 * 1024);
        try (RespTestClient client = new RespTestClient(server.port())) {
            assertEquals(BulkString.of(big), client.call("ECHO", big));
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void aClientThatDoesNotReadCannotBlockOthersAndLosesNothing() throws Exception {
        startWithCommands();
        int requests = 400;
        String padding = "y".repeat(100_000); // 40 MB of requests and 40 MB of replies in total

        try (RespTestClient slow = new RespTestClient(server.port());
                RespTestClient other = new RespTestClient(server.port())) {
            // The slow client sends everything but reads nothing. Its writes will stall once the
            // server stops reading from it (backpressure), so they must happen on another thread.
            Thread sender = Thread.ofPlatform().start(() -> {
                try {
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    for (int i = 0; i < requests; i++) {
                        all.writeBytes(RespTestClient.commandBytes("ECHO", i + ":" + padding));
                    }
                    slow.sendRaw(all.toByteArray());
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });

            // Backpressure: once about 1 MB of replies is waiting, the server stops reading from this
            // client, so its 40 MB write cannot complete. Without backpressure the server would
            // swallow all of it into memory and the sender would finish within moments.
            sender.join(2_000);
            assertTrue(sender.isAlive(), "the server kept reading from a client that does not read");

            long start = System.nanoTime();
            assertEquals(new SimpleString("PONG"), other.call("PING"));
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(millis < 2_000, "another client waited " + millis + " ms behind a slow reader");

            for (int i = 0; i < requests; i++) { // now the slow client catches up
                BulkString reply = assertInstanceOf(BulkString.class, slow.readReply());
                assertTrue(reply.asString().startsWith(i + ":"), "reply " + i + " is out of order");
                assertEquals(padding.length() + (i + ":").length(), reply.value().length);
            }
            sender.join(10_000);
            assertFalse(sender.isAlive());
        }
    }

    @Test
    void pendingRepliesAreStillSentWhenTheClientHalfCloses() throws Exception {
        startWithCommands();
        String padding = "z".repeat(100_000);
        try (RespTestClient client = new RespTestClient(server.port())) {
            Thread sender = Thread.ofPlatform().start(() -> {
                try {
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    for (int i = 0; i < 50; i++) {
                        all.writeBytes(RespTestClient.commandBytes("ECHO", i + padding));
                    }
                    client.sendRaw(all.toByteArray());
                    client.shutdownOutput(); // done sending, while 5 MB of replies are still queued
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
            for (int i = 0; i < 50; i++) {
                assertEquals(BulkString.of(i + padding), client.readReply());
            }
            assertTrue(client.isClosedByServer());
            sender.join(10_000);
        }
    }

    @Test
    void closingTheServerDoesNotHangOnAClientThatNeverReads() throws Exception {
        startWithCommands();
        String padding = "w".repeat(100_000);
        RespTestClient stuck = new RespTestClient(server.port());
        Thread sender = Thread.ofPlatform().daemon(true).start(() -> {
            try {
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                for (int i = 0; i < 100; i++) {
                    all.writeBytes(RespTestClient.commandBytes("ECHO", padding));
                }
                stuck.sendRaw(all.toByteArray());
            } catch (IOException expectedWhenServerCloses) {
                // The server disconnects us while we are still writing.
            }
        });
        Thread.sleep(300);

        long start = System.nanoTime();
        server.close();
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 3_000, "close() took " + millis + " ms");
        sender.join(5_000);
        stuck.close();
    }

    // ---- many connections ----

    @Test
    void holdsManyIdleConnectionsOnOneThread() throws Exception {
        startWithCommands();
        int count = 300;
        List<RespTestClient> clients = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                clients.add(new RespTestClient(server.port()));
            }
            for (int i = 0; i < count; i++) {
                clients.get(i).sendCommand("ECHO", "client-" + i);
            }
            for (int i = 0; i < count; i++) {
                RespValue reply = clients.get(i).readReply();
                assertEquals(BulkString.of("client-" + i), reply);
            }
        } finally {
            for (RespTestClient client : clients) {
                client.close();
            }
        }
    }
}
