package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests PING, ECHO, COMMAND and QUIT through the dispatcher, as a client would reach them. */
class BuiltinCommandsTest {

    private final CommandDispatcher dispatcher =
            new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database()));
    private final ClientSession session = new ClientSession();

    private RespValue run(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return dispatcher.handle(session, new ArrayValue(elements));
    }

    private static String errorText(RespValue value) {
        return assertInstanceOf(ErrorMessage.class, value).message();
    }

    @Test
    void ping() {
        assertEquals(new SimpleString("PONG"), run("PING"));
        assertEquals(new SimpleString("PONG"), run("ping"));
    }

    @Test
    void pingWithMessage() {
        assertEquals(BulkString.of("hey"), run("PING", "hey"));
    }

    @Test
    void pingWithTooManyArguments() {
        assertEquals("ERR wrong number of arguments for 'ping' command", errorText(run("PING", "a", "b")));
    }

    @Test
    void echo() {
        assertEquals(BulkString.of("abc"), run("echo", "abc"));
    }

    @Test
    void echoIsBinarySafe() {
        BulkString binary = new BulkString(new byte[] {0, '\r', '\n', (byte) 0xFF});
        assertEquals(binary, dispatcher.handle(
                session, new ArrayValue(List.of(BulkString.of("ECHO"), binary))));
    }

    @Test
    void echoArity() {
        assertEquals("ERR wrong number of arguments for 'echo' command", errorText(run("ECHO")));
        assertEquals("ERR wrong number of arguments for 'echo' command", errorText(run("ECHO", "a", "b")));
    }

    @Test
    void commandReturnsEmptyArray() {
        assertEquals(new ArrayValue(List.of()), run("COMMAND"));
        assertEquals(new ArrayValue(List.of()), run("COMMAND", "DOCS"));
    }

    @Test
    void quitRepliesOkAndMarksTheSessionForClosing() {
        assertFalse(session.isCloseRequested());
        assertEquals(new SimpleString("OK"), run("QUIT"));
        assertTrue(session.isCloseRequested());
    }

    @Test
    void otherCommandsDoNotCloseTheSession() {
        run("PING");
        run("ECHO", "x");
        run("NOPE");
        assertFalse(session.isCloseRequested());
    }
}
