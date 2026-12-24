package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Shared helpers for tests that run commands through a real dispatcher and Database. */
abstract class CollectionTestSupport {

    protected final Database database;
    protected final java.time.Clock clock;
    private final CommandDispatcher dispatcher;
    private final ClientSession session = new ClientSession();

    protected CollectionTestSupport() {
        this(java.time.Clock.systemUTC());
    }

    protected CollectionTestSupport(java.time.Clock clock) {
        this.clock = clock;
        database = new Database(clock);
        dispatcher = new CommandDispatcher(CommandRegistry.withDefaultCommands(database));
    }

    protected RespValue run(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return dispatcher.handle(session, new ArrayValue(elements));
    }

    protected static IntegerValue integer(long value) {
        return new IntegerValue(value);
    }

    protected static ArrayValue array(String... items) {
        return new ArrayValue(Arrays.stream(items).<RespValue>map(BulkString::of).toList());
    }

    protected static SimpleString simple(String text) {
        return new SimpleString(text);
    }

    protected static String errorText(RespValue value) {
        return assertInstanceOf(ErrorMessage.class, value).message();
    }

    protected static final String WRONGTYPE =
            "WRONGTYPE Operation against a key holding the wrong kind of value";

    /** Asserts the key is gone: not counted, no type, and not in DBSIZE. */
    protected void assertKeyRemoved(String key, long expectedDbSize) {
        assertEquals(integer(0), run("EXISTS", key));
        assertEquals(simple("none"), run("TYPE", key));
        assertEquals(integer(expectedDbSize), run("DBSIZE"));
    }
}
