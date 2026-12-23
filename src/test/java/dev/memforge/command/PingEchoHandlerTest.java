package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.SimpleString;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PingEchoHandlerTest {

    private final PingEchoHandler handler = new PingEchoHandler();

    private RespValue run(String... parts) {
        List<RespValue> elements = new ArrayList<>();
        for (String part : parts) {
            elements.add(BulkString.of(part));
        }
        return handler.handle(new ArrayValue(elements));
    }

    private static String errorText(RespValue value) {
        return assertInstanceOf(ErrorMessage.class, value).message();
    }

    @Test
    void ping() {
        assertEquals(new SimpleString("PONG"), run("PING"));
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
    void echoArity() {
        assertEquals("ERR wrong number of arguments for 'echo' command", errorText(run("ECHO")));
        assertEquals("ERR wrong number of arguments for 'echo' command", errorText(run("ECHO", "a", "b")));
    }

    @Test
    void unknownCommand() {
        assertEquals("ERR unknown command 'FOO'", errorText(run("FOO")));
    }

    @Test
    void unknownCommandNameIsSanitizedAndTruncated() {
        String text = errorText(run("a\r\nb"));
        assertTrue(!text.contains("\r") && !text.contains("\n"));

        String longName = "x".repeat(1000);
        assertTrue(errorText(run(longName)).length() < 200);
    }

    @Test
    void rejectsRequestsThatAreNotNonEmptyArraysOfBulkStrings() {
        assertTrue(errorText(handler.handle(new IntegerValue(1))).contains("Protocol error"));
        assertTrue(errorText(handler.handle(new ArrayValue(List.of()))).contains("Protocol error"));
        assertTrue(errorText(handler.handle(new ArrayValue(List.of(new IntegerValue(1))))).contains("Protocol error"));
    }
}
