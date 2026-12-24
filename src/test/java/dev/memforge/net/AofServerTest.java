package dev.memforge.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandExecutor;
import dev.memforge.command.CommandRegistry;
import dev.memforge.persist.AofWriter;
import dev.memforge.persist.FsyncPolicy;
import dev.memforge.protocol.RespDecoder;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import dev.memforge.testutil.RecordingLog;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Persistence through a real server and a real file, for both server models. */
@Timeout(30)
class AofServerTest {

    /** Starts a server of the given model. Closing the returned handle stops everything it started. */
    private record Running(Server server, CommandExecutor executor) implements AutoCloseable {
        @Override
        public void close() {
            server.close();
            if (executor != null) {
                executor.close();
            }
        }
    }

    private static Running start(String model, CommandDispatcher dispatcher) throws IOException {
        if (model.equals("nio")) {
            Server server = new NioServer(0, dispatcher);
            server.start();
            return new Running(server, null);
        }
        CommandExecutor executor = new CommandExecutor(dispatcher);
        Server server = new TcpServer(0, executor);
        server.start();
        return new Running(server, executor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocking", "nio"})
    void writesAreInTheFileAndReadsAndFailuresAreNot(String model, @TempDir Path dir) throws Exception {
        Path file = dir.resolve("appendonly.aof");
        AofWriter aof = AofWriter.open(file, FsyncPolicy.ALWAYS);
        CommandDispatcher dispatcher =
                new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database()), aof);

        long before = System.currentTimeMillis();
        try (Running running = start(model, dispatcher);
                RespTestClient client = new RespTestClient(running.server().port())) {
            assertEquals(new SimpleString("OK"), client.call("SET", "a", "1"));
            assertEquals(BulkString.of("1"), client.call("GET", "a")); // read: not logged
            assertEquals(new IntegerValue(2), client.call("INCR", "a"));
            assertEquals(new IntegerValue(2), client.call("RPUSH", "l", "x", "y"));
            assertInstanceOf(ErrorMessage.class, client.call("LPUSH", "a", "z")); // WRONGTYPE: not logged
            assertEquals(new SimpleString("OK"), client.call("SET", "t", "v", "EX", "100"));
            assertEquals(BulkString.of("x"), client.call("LPOP", "l"));
            assertEquals(new SimpleString("PONG"), client.call("PING"));
        }
        long after = System.currentTimeMillis();
        aof.close();

        List<String> logged = readCommands(file);
        assertEquals(
                List.of("SET a 1", "INCR a", "RPUSH l x y", "SET t v", "LPOP l"),
                List.of(logged.get(0), logged.get(1), logged.get(2), logged.get(3), logged.get(5)));
        String[] expire = logged.get(4).split(" ");
        assertEquals("PEXPIREAT", expire[0]);
        assertEquals("t", expire[1]);
        long deadline = Long.parseLong(expire[2]);
        assertTrue(deadline >= before + 100_000 && deadline <= after + 100_000, "deadline " + deadline);
        assertEquals(6, logged.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocking", "nio"})
    void aBrokenLogRefusesWritesOverTheWireButStillServesReads(String model) throws Exception {
        RecordingLog log = new RecordingLog();
        CommandDispatcher dispatcher =
                new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database()), log);

        try (Running running = start(model, dispatcher);
                RespTestClient client = new RespTestClient(running.server().port())) {
            assertEquals(new SimpleString("OK"), client.call("SET", "k", "v"));

            log.markFailed();
            ErrorMessage refused = assertInstanceOf(ErrorMessage.class, client.call("SET", "k", "changed"));
            assertTrue(refused.message().startsWith("MISCONF"), refused.message());

            assertEquals(BulkString.of("v"), client.call("GET", "k")); // reads work, value unchanged
            assertEquals(new SimpleString("PONG"), client.call("PING")); // and the connection survives
        }
        assertEquals(List.of("SET k v"), log.logged());
    }

    private static List<String> readCommands(Path path) throws Exception {
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(path));
        RespDecoder decoder = new RespDecoder();
        List<String> result = new ArrayList<>();
        RespValue value;
        while ((value = decoder.decode(buffer)) != null) {
            List<String> parts = new ArrayList<>();
            for (RespValue element : ((ArrayValue) value).elements()) {
                parts.add(((BulkString) element).asString());
            }
            result.add(String.join(" ", parts));
        }
        assertEquals(0, buffer.remaining());
        return result;
    }
}
