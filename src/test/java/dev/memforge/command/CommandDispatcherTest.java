package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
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

class CommandDispatcherTest {

    private final List<List<String>> seenArgs = new ArrayList<>();
    private final ClientSession session = new ClientSession();

    private final CommandDispatcher dispatcher = new CommandDispatcher(new CommandRegistry()
            // exactly 3 words: NAME a b
            .register(new StubCommand("EXACT", 3, (s, args) -> record(args)))
            // at least 2 words: NAME a [more...]
            .register(new StubCommand("ATLEAST", -2, (s, args) -> record(args)))
            .register(new StubCommand("Mixed", 1, (s, args) -> new SimpleString("mixed")))
            .register(new StubCommand("WRONG", 1, (s, args) -> {
                throw new dev.memforge.store.WrongTypeException();
            }))
            .register(new StubCommand("BOOM", 1, (s, args) -> {
                throw new IllegalStateException("bug");
            })));

    private RespValue record(List<BulkString> args) {
        seenArgs.add(args.stream().map(BulkString::asString).toList());
        return new SimpleString("ok");
    }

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

    // ---- request shape ----

    @Test
    void rejectsRequestsThatAreNotNonEmptyArraysOfBulkStrings() {
        String expected = "ERR Protocol error: expected a non-empty array of bulk strings";
        assertEquals(expected, errorText(dispatcher.handle(session, new IntegerValue(1))));
        assertEquals(expected, errorText(dispatcher.handle(session, new ArrayValue(List.of()))));
        assertEquals(expected, errorText(dispatcher.handle(
                session, new ArrayValue(List.of(BulkString.of("EXACT"), new IntegerValue(1), BulkString.of("x"))))));
        assertEquals(expected, errorText(dispatcher.handle(
                session, new ArrayValue(List.of(new SimpleString("EXACT"))))));
    }

    // ---- lookup ----

    @Test
    void routesToTheCommandIgnoringCase() {
        assertEquals(new SimpleString("mixed"), run("MIXED"));
        assertEquals(new SimpleString("mixed"), run("mixed"));
    }

    @Test
    void unknownCommand() {
        assertEquals("ERR unknown command 'NOPE'", errorText(run("NOPE", "a")));
    }

    @Test
    void unknownCommandNameIsSanitizedAndTruncated() {
        String text = errorText(run("a\r\nb"));
        assertFalse(text.contains("\r") || text.contains("\n"));
        assertTrue(errorText(run("x".repeat(1000))).length() < 200);
    }

    // ---- arity ----

    @Test
    void exactArity() {
        assertEquals(new SimpleString("ok"), run("EXACT", "a", "b"));
        String expected = "ERR wrong number of arguments for 'exact' command";
        assertEquals(expected, errorText(run("EXACT", "a")));
        assertEquals(expected, errorText(run("EXACT", "a", "b", "c")));
        assertEquals(expected, errorText(run("EXACT")));
    }

    @Test
    void minimumArity() {
        assertEquals(new SimpleString("ok"), run("ATLEAST", "a"));
        assertEquals(new SimpleString("ok"), run("ATLEAST", "a", "b", "c", "d"));
        assertEquals("ERR wrong number of arguments for 'atleast' command", errorText(run("ATLEAST")));
    }

    @Test
    void commandIsNotExecutedWhenArityIsWrong() {
        run("EXACT", "only-one");
        assertTrue(seenArgs.isEmpty());
    }

    // ---- arguments ----

    @Test
    void argsExcludeTheCommandNameAndKeepOrder() {
        run("exact", "first", "second");
        assertEquals(List.of(List.of("first", "second")), seenArgs);
    }

    @Test
    void passesTheSessionToTheCommand() {
        ClientSession[] captured = new ClientSession[1];
        CommandDispatcher custom = new CommandDispatcher(new CommandRegistry()
                .register(new StubCommand("WHO", 1, (s, args) -> {
                    captured[0] = s;
                    return new SimpleString("ok");
                })));
        custom.handle(session, new ArrayValue(List.of(BulkString.of("WHO"))));
        assertSame(session, captured[0]);
    }

    @Test
    void commandExceptionsPropagateToTheCaller() {
        // The server, not the dispatcher, converts them to "-ERR internal error".
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> run("BOOM"));
    }

    @Test
    void wrongTypeExceptionBecomesAWrongTypeReply() {
        assertEquals(
                "WRONGTYPE Operation against a key holding the wrong kind of value",
                errorText(run("WRONG")));
    }
}
