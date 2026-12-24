package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class CommandExecutorTest {

    private static final RespValue ANY_REQUEST = new ArrayValue(List.of(BulkString.of("X")));

    private static RespValue command(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return new ArrayValue(elements);
    }

    @Test
    void runsOnTheDedicatedCommandThread() {
        AtomicReference<String> threadName = new AtomicReference<>();
        try (CommandExecutor executor = new CommandExecutor((session, request) -> {
            threadName.set(Thread.currentThread().getName());
            return new SimpleString("ok");
        })) {
            assertEquals(new SimpleString("ok"), executor.handle(new ClientSession(), ANY_REQUEST));
        }
        assertEquals("memforge-commands", threadName.get());
        assertNotEquals(Thread.currentThread().getName(), threadName.get());
    }

    @Test
    void passesTheSessionAndRequestThrough() {
        ClientSession session = new ClientSession();
        AtomicReference<ClientSession> seenSession = new AtomicReference<>();
        AtomicReference<RespValue> seenRequest = new AtomicReference<>();
        try (CommandExecutor executor = new CommandExecutor((s, r) -> {
            seenSession.set(s);
            seenRequest.set(r);
            return new SimpleString("ok");
        })) {
            executor.handle(session, ANY_REQUEST);
        }
        assertSame(session, seenSession.get());
        assertSame(ANY_REQUEST, seenRequest.get());
    }

    @Test
    void sessionChangesMadeOnTheCommandThreadAreVisibleToTheCaller() {
        ClientSession session = new ClientSession();
        try (CommandExecutor executor = new CommandExecutor(
                new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database())))) {
            executor.handle(session, command("QUIT"));
        }
        assertTrue(session.isCloseRequested());
    }

    @Test
    void neverRunsTwoRequestsAtTheSameTime() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        try (CommandExecutor executor = new CommandExecutor((session, request) -> {
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            Thread.yield(); // give a second thread every chance to overlap if it could
            active.decrementAndGet();
            return new SimpleString("ok");
        })) {
            runConcurrently(16, 200, () -> executor.handle(new ClientSession(), ANY_REQUEST));
        }
        assertEquals(1, maxActive.get());
    }

    @Test
    void concurrentIncrementsLoseNoUpdates() throws Exception {
        Database database = new Database();
        int threads = 16;
        int perThread = 500;
        try (CommandExecutor executor = new CommandExecutor(
                new CommandDispatcher(CommandRegistry.withDefaultCommands(database)))) {
            runConcurrently(threads, perThread, () -> executor.handle(new ClientSession(), command("INCR", "n")));

            RespValue total = executor.handle(new ClientSession(), command("GET", "n"));
            assertEquals(BulkString.of(String.valueOf(threads * perThread)), total);
        }
    }

    @Test
    void propagatesExceptionsAndKeepsWorking() {
        try (CommandExecutor executor = new CommandExecutor((session, request) -> {
            if (request == ANY_REQUEST) {
                throw new IllegalStateException("simulated bug");
            }
            return new SimpleString("still alive");
        })) {
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> executor.handle(new ClientSession(), ANY_REQUEST));
            assertEquals("simulated bug", thrown.getMessage());

            assertEquals(new SimpleString("still alive"),
                    executor.handle(new ClientSession(), command("OTHER")));
        }
    }

    @Test
    void rejectsRequestsAfterClose() {
        CommandExecutor executor = new CommandExecutor((session, request) -> new SimpleString("ok"));
        executor.close();
        assertThrows(RuntimeException.class, () -> executor.handle(new ClientSession(), ANY_REQUEST));
    }

    @Test
    void internalTasksRunOnTheCommandThreadInOrderWithRequests() throws Exception {
        List<String> log = new ArrayList<>(); // only touched on the command thread
        try (CommandExecutor executor = new CommandExecutor((session, request) -> {
            log.add("request on " + Thread.currentThread().getName());
            return new SimpleString("ok");
        })) {
            executor.execute(() -> log.add("task on " + Thread.currentThread().getName()));
            executor.handle(new ClientSession(), ANY_REQUEST); // waits, so the task has run before it
        }
        assertEquals(
                List.of("task on memforge-commands", "request on memforge-commands"), log);
    }

    @Test
    void aFailingInternalTaskDoesNotStopTheCommandThread() {
        try (CommandExecutor executor = new CommandExecutor((session, request) -> new SimpleString("ok"))) {
            executor.execute(() -> {
                throw new IllegalStateException("simulated task bug");
            });
            assertEquals(new SimpleString("ok"), executor.handle(new ClientSession(), ANY_REQUEST));
        }
    }

    @Test
    void internalTasksAreRejectedAfterClose() {
        CommandExecutor executor = new CommandExecutor((session, request) -> new SimpleString("ok"));
        executor.close();
        assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> executor.execute(() -> {}));
    }

    private static void runConcurrently(int threads, int callsPerThread, Runnable call) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < callsPerThread; i++) {
                        call.run();
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        }
    }
}
