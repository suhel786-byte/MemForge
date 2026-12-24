package dev.memforge.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.RequestHandler;
import dev.memforge.command.CommandRegistry;
import dev.memforge.protocol.RespValue;
import dev.memforge.store.Database;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.SimpleString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Behavior every server implementation must have. Subclasses choose the implementation, so the
 * blocking server and the event-loop server run exactly the same tests.
 */
@Timeout(30)
abstract class ServerIntegrationTest {

    private Server server;

    /**
     * Creates an unstarted server on port 0 (the OS picks a free port) that serves the given
     * dispatcher the same way {@code Main} does for this implementation.
     */
    protected abstract Server createServer(RequestHandler dispatcher);

    /** Releases anything {@link #createServer} allocated besides the server itself. */
    protected void cleanup() {}

    @BeforeEach
    void startServer() throws IOException {
        server = createServer(new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database())));
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.close();
        cleanup();
    }

    private RespTestClient connect() throws IOException {
        return new RespTestClient(server.port());
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    // ---- basic commands ----

    @Test
    void answersPing() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void commandNamesAreCaseInsensitive() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(new SimpleString("PONG"), client.call("ping"));
            assertEquals(new SimpleString("PONG"), client.call("PiNg"));
        }
    }

    @Test
    void pingWithMessageReturnsTheMessage() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(BulkString.of("hi"), client.call("PING", "hi"));
        }
    }

    @Test
    void answersEcho() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(BulkString.of("hello memforge"), client.call("ECHO", "hello memforge"));
        }
    }

    @Test
    void echoIsBinarySafe() throws IOException {
        try (RespTestClient client = connect()) {
            String tricky = "line1\r\nline2\r\n$3\r\n+OK";
            assertEquals(BulkString.of(tricky), client.call("ECHO", tricky));
        }
    }

    // ---- command errors keep the connection open ----

    @Test
    void unknownCommandGetsErrorAndConnectionStaysOpen() throws IOException {
        try (RespTestClient client = connect()) {
            ErrorMessage error = assertInstanceOf(ErrorMessage.class, client.call("NOPE", "x"));
            assertTrue(error.message().startsWith("ERR unknown command 'NOPE'"), error.message());
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void wrongArityGetsErrorAndConnectionStaysOpen() throws IOException {
        try (RespTestClient client = connect()) {
            ErrorMessage error = assertInstanceOf(ErrorMessage.class, client.call("ECHO"));
            assertTrue(error.message().contains("wrong number of arguments"), error.message());
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void errorRepliesCannotBeInjectedThroughCommandName() throws IOException {
        try (RespTestClient client = connect()) {
            // The command name contains CRLF and a fake reply line. It must stay inside one error reply.
            ErrorMessage error = assertInstanceOf(
                    ErrorMessage.class, client.call("bad\r\n+INJECTED"));
            assertTrue(error.message().contains("+INJECTED"));
            assertEquals(new SimpleString("PONG"), client.call("PING")); // stream still in sync
        }
    }

    @Test
    void nonArrayRequestGetsErrorAndConnectionStaysOpen() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw(":1\r\n".getBytes(StandardCharsets.US_ASCII));
            assertInstanceOf(ErrorMessage.class, client.readReply());
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    // ---- TCP framing: the reason the decoder is incremental ----

    @Test
    void commandSplitAcrossTwoWrites() throws Exception {
        try (RespTestClient client = connect()) {
            byte[] command = RespTestClient.commandBytes("ECHO", "split me");
            int middle = command.length / 2;
            client.sendRaw(java.util.Arrays.copyOfRange(command, 0, middle));
            Thread.sleep(100); // let the server see the first half on its own
            client.sendRaw(java.util.Arrays.copyOfRange(command, middle, command.length));

            assertEquals(BulkString.of("split me"), client.readReply());
        }
    }

    @Test
    void commandSentOneByteAtATime() throws Exception {
        try (RespTestClient client = connect()) {
            byte[] command = RespTestClient.commandBytes("ECHO", "slow");
            for (byte b : command) {
                client.sendRaw(new byte[] {b});
            }
            assertEquals(BulkString.of("slow"), client.readReply());
        }
    }

    @Test
    void pipelinedCommandsAreAnsweredInOrder() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw(concat(
                    RespTestClient.commandBytes("PING"),
                    RespTestClient.commandBytes("ECHO", "two"),
                    RespTestClient.commandBytes("PING", "three")));

            assertEquals(new SimpleString("PONG"), client.readReply());
            assertEquals(BulkString.of("two"), client.readReply());
            assertEquals(BulkString.of("three"), client.readReply());
        }
    }

    @Test
    void pipelinedCommandFollowedByPartialCommand() throws Exception {
        try (RespTestClient client = connect()) {
            byte[] second = RespTestClient.commandBytes("ECHO", "later");
            client.sendRaw(concat(
                    RespTestClient.commandBytes("PING"), java.util.Arrays.copyOf(second, 5)));
            assertEquals(new SimpleString("PONG"), client.readReply());

            client.sendRaw(java.util.Arrays.copyOfRange(second, 5, second.length));
            assertEquals(BulkString.of("later"), client.readReply());
        }
    }

    @Test
    void largeValueGrowsTheBufferAndShrinksAfterwards() throws IOException {
        try (RespTestClient client = connect()) {
            String big = "x".repeat(3 * 1024 * 1024);
            assertEquals(BulkString.of(big), client.call("ECHO", big));
            // The connection keeps working normally after a large request.
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    // ---- protocol violations close the connection ----

    @Test
    void malformedInputGetsProtocolErrorAndClose() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw("?garbage\r\n".getBytes(StandardCharsets.US_ASCII));
            ErrorMessage error = assertInstanceOf(ErrorMessage.class, client.readReply());
            assertTrue(error.message().startsWith("ERR Protocol error"), error.message());
            assertTrue(client.isClosedByServer());
        }
    }

    @Test
    void repliesBeforeAProtocolErrorAreStillDelivered() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw(concat(
                    RespTestClient.commandBytes("PING"),
                    "?garbage\r\n".getBytes(StandardCharsets.US_ASCII)));
            assertEquals(new SimpleString("PONG"), client.readReply());
            assertInstanceOf(ErrorMessage.class, client.readReply());
            assertTrue(client.isClosedByServer());
        }
    }

    // ---- data commands over a real socket ----

    @Test
    void setThenGetAcrossConnections() throws IOException {
        try (RespTestClient writer = connect(); RespTestClient reader = connect()) {
            assertEquals(new SimpleString("OK"), writer.call("SET", "name", "suhel"));
            assertEquals(BulkString.of("suhel"), reader.call("GET", "name"));
            assertEquals(dev.memforge.protocol.RespValue.Null.INSTANCE, reader.call("GET", "missing"));
        }
    }

    @Test
    void manyClientsIncrementOneCounterWithoutLostUpdates() throws Exception {
        int clients = 20;
        int incrementsEach = 100;
        try (ExecutorService pool = Executors.newFixedThreadPool(clients)) {
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                done.add(pool.submit(() -> {
                    try (RespTestClient client = connect()) {
                        for (int n = 0; n < incrementsEach; n++) {
                            assertInstanceOf(
                                    dev.memforge.protocol.RespValue.IntegerValue.class, client.call("INCR", "counter"));
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> f : done) {
                f.get(15, TimeUnit.SECONDS);
            }
        }
        try (RespTestClient client = connect()) {
            assertEquals(BulkString.of(String.valueOf(clients * incrementsEach)), client.call("GET", "counter"));
        }
    }

    @Test
    void collectionsOverTheWire() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(new dev.memforge.protocol.RespValue.IntegerValue(3), client.call("RPUSH", "l", "a", "b", "c"));
            assertEquals(
                    new dev.memforge.protocol.RespValue.ArrayValue(List.of(BulkString.of("b"), BulkString.of("c"))),
                    client.call("LRANGE", "l", "1", "-1"));
            assertEquals(new SimpleString("list"), client.call("TYPE", "l"));

            ErrorMessage error = assertInstanceOf(ErrorMessage.class, client.call("GET", "l"));
            assertTrue(error.message().startsWith("WRONGTYPE"), error.message());
            assertEquals(new SimpleString("PONG"), client.call("PING")); // connection survives
        }
    }

    @Test
    void keyWithPxExpiresInRealTime() throws Exception {
        try (RespTestClient client = connect()) {
            assertEquals(new SimpleString("OK"), client.call("SET", "temp", "v", "PX", "150"));
            assertEquals(BulkString.of("v"), client.call("GET", "temp"));

            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!client.call("GET", "temp").equals(dev.memforge.protocol.RespValue.Null.INSTANCE)) {
                assertTrue(System.nanoTime() < deadline, "key never expired");
                Thread.sleep(20);
            }
            assertEquals(new dev.memforge.protocol.RespValue.IntegerValue(-2), client.call("TTL", "temp"));
        }
    }

    // ---- QUIT and the session ----

    @Test
    void quitRepliesOkAndClosesTheConnection() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(new SimpleString("OK"), client.call("QUIT"));
            assertTrue(client.isClosedByServer());
        }
    }

    @Test
    void requestsPipelinedAfterQuitAreNotExecuted() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw(concat(
                    RespTestClient.commandBytes("PING"),
                    RespTestClient.commandBytes("QUIT"),
                    RespTestClient.commandBytes("PING", "never")));

            assertEquals(new SimpleString("PONG"), client.readReply());
            assertEquals(new SimpleString("OK"), client.readReply());
            assertTrue(client.isClosedByServer()); // no third reply, just end of stream
        }
    }

    @Test
    void quitOnOneConnectionDoesNotAffectAnother() throws IOException {
        try (RespTestClient quitter = connect(); RespTestClient other = connect()) {
            assertEquals(new SimpleString("OK"), quitter.call("QUIT"));
            assertTrue(quitter.isClosedByServer());
            assertEquals(new SimpleString("PONG"), other.call("PING"));
        }
    }

    @Test
    void commandReplyIsAnEmptyArrayForRealClientsStartupProbe() throws IOException {
        try (RespTestClient client = connect()) {
            assertEquals(
                    new dev.memforge.protocol.RespValue.ArrayValue(java.util.List.of()),
                    client.call("COMMAND", "DOCS"));
        }
    }

    @Test
    void repliesAreDeliveredEvenIfTheClientClosesItsSendingSideRightAway() throws IOException {
        try (RespTestClient client = connect()) {
            client.sendRaw(concat(
                    RespTestClient.commandBytes("PING"),
                    RespTestClient.commandBytes("ECHO", "last words")));
            client.shutdownOutput(); // like `printf ... | nc`: end of input, still waiting for replies

            assertEquals(new SimpleString("PONG"), client.readReply());
            assertEquals(BulkString.of("last words"), client.readReply());
            assertTrue(client.isClosedByServer());
        }
    }

    // ---- connection lifecycle (from M1) ----

    @Test
    void servesManyClientsConcurrently() throws Exception {
        int clientCount = 50;
        try (ExecutorService pool = Executors.newFixedThreadPool(clientCount)) {
            List<Future<RespValue>> results = new ArrayList<>();
            for (int i = 0; i < clientCount; i++) {
                String message = "client-" + i;
                results.add(pool.submit(() -> {
                    try (RespTestClient client = connect()) {
                        return client.call("ECHO", message);
                    }
                }));
            }
            for (int i = 0; i < clientCount; i++) {
                assertEquals(BulkString.of("client-" + i), results.get(i).get(10, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void survivesClientDisconnectAndKeepsServing() throws IOException {
        connect().close(); // connects and leaves immediately

        // Disconnect in the middle of a request.
        try (RespTestClient half = connect()) {
            half.sendRaw(java.util.Arrays.copyOf(RespTestClient.commandBytes("ECHO", "x"), 6));
        }

        try (RespTestClient client = connect()) {
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
    }

    @Test
    void closingServerDisconnectsClients() throws IOException {
        RespTestClient client = connect();
        assertEquals(new SimpleString("PONG"), client.call("PING"));
        server.close();
        assertTrue(client.isClosedByServer());
        client.close();
    }

    @Test
    void handlerExceptionDoesNotKillTheConnection() throws IOException {
        server.close();
        server = createServer((session, request) -> {
            if (request instanceof dev.memforge.protocol.RespValue.ArrayValue) {
                throw new IllegalStateException("simulated bug");
            }
            return new SimpleString("OK");
        });
        server.start();

        try (RespTestClient client = connect()) {
            ErrorMessage error = assertInstanceOf(ErrorMessage.class, client.call("ANYTHING"));
            assertEquals("ERR internal error", error.message());
            // Still connected: a second request gets a reply (an error again, not a closed socket).
            assertInstanceOf(ErrorMessage.class, client.call("AGAIN"));
        }
    }
}
