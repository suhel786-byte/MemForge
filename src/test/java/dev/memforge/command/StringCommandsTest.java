package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tests the data commands through the dispatcher against a real Database. */
class StringCommandsTest {

    private static final SimpleString OK = new SimpleString("OK");

    private final Database database = new Database();
    private final CommandDispatcher dispatcher =
            new CommandDispatcher(CommandRegistry.withDefaultCommands(database));
    private final ClientSession session = new ClientSession();

    private RespValue run(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return dispatcher.handle(session, new ArrayValue(elements));
    }

    private static IntegerValue integer(long value) {
        return new IntegerValue(value);
    }

    private static String errorText(RespValue value) {
        return assertInstanceOf(ErrorMessage.class, value).message();
    }

    // ---- SET / GET ----

    @Test
    void setAndGet() {
        assertEquals(OK, run("SET", "name", "suhel"));
        assertEquals(BulkString.of("suhel"), run("GET", "name"));
    }

    @Test
    void getMissingKeyIsNull() {
        assertEquals(Null.INSTANCE, run("GET", "nothing"));
    }

    @Test
    void setOverwrites() {
        run("SET", "k", "one");
        assertEquals(OK, run("SET", "k", "two"));
        assertEquals(BulkString.of("two"), run("GET", "k"));
    }

    @Test
    void emptyValueIsAValue() {
        assertEquals(OK, run("SET", "k", ""));
        assertEquals(BulkString.of(""), run("GET", "k"));
        assertEquals(integer(1), run("EXISTS", "k"));
    }

    @Test
    void keysAndValuesAreBinarySafe() {
        BulkString key = new BulkString(new byte[] {0, '\r', '\n', (byte) 0xFF});
        BulkString value = new BulkString(new byte[] {(byte) 0x80, 0, '\n'});
        assertEquals(OK, dispatcher.handle(session, new ArrayValue(
                List.of(BulkString.of("SET"), key, value))));
        assertEquals(value, dispatcher.handle(session, new ArrayValue(
                List.of(BulkString.of("GET"), key))));
    }

    @Test
    void setNxOnlySetsWhenAbsent() {
        assertEquals(OK, run("SET", "k", "first", "NX"));
        assertEquals(Null.INSTANCE, run("SET", "k", "second", "nx"));
        assertEquals(BulkString.of("first"), run("GET", "k"));
    }

    @Test
    void setXxOnlySetsWhenPresent() {
        assertEquals(Null.INSTANCE, run("SET", "k", "v", "XX"));
        assertEquals(Null.INSTANCE, run("GET", "k"));
        run("SET", "k", "old");
        assertEquals(OK, run("SET", "k", "new", "xx"));
        assertEquals(BulkString.of("new"), run("GET", "k"));
    }

    @Test
    void setRejectsBadOptions() {
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "NX", "XX")));
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "BOGUS")));
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "EX"))); // missing amount
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "KEEPTTL"))); // not supported
        assertEquals(Null.INSTANCE, run("GET", "k"));
    }

    @Test
    void arityErrors() {
        assertEquals("ERR wrong number of arguments for 'set' command", errorText(run("SET", "k")));
        assertEquals("ERR wrong number of arguments for 'get' command", errorText(run("GET")));
        assertEquals("ERR wrong number of arguments for 'get' command", errorText(run("GET", "a", "b")));
        assertEquals("ERR wrong number of arguments for 'del' command", errorText(run("DEL")));
        assertEquals("ERR wrong number of arguments for 'exists' command", errorText(run("EXISTS")));
        assertEquals("ERR wrong number of arguments for 'incr' command", errorText(run("INCR")));
        assertEquals("ERR wrong number of arguments for 'append' command", errorText(run("APPEND", "k")));
        assertEquals("ERR wrong number of arguments for 'strlen' command", errorText(run("STRLEN")));
        assertEquals("ERR wrong number of arguments for 'keys' command", errorText(run("KEYS")));
        assertEquals("ERR wrong number of arguments for 'dbsize' command", errorText(run("DBSIZE", "x")));
    }

    // ---- DEL / EXISTS ----

    @Test
    void delRemovesAndCounts() {
        run("SET", "a", "1");
        run("SET", "b", "2");
        assertEquals(integer(2), run("DEL", "a", "b", "missing"));
        assertEquals(Null.INSTANCE, run("GET", "a"));
        assertEquals(integer(0), run("DEL", "a"));
    }

    @Test
    void delWithRepeatedKeyCountsOnce() {
        run("SET", "a", "1");
        assertEquals(integer(1), run("DEL", "a", "a"));
    }

    @Test
    void existsCountsRepeatedKeysEachTime() {
        run("SET", "a", "1");
        assertEquals(integer(1), run("EXISTS", "a"));
        assertEquals(integer(0), run("EXISTS", "z"));
        assertEquals(integer(2), run("EXISTS", "a", "a", "z"));
    }

    // ---- INCR / DECR ----

    @Test
    void incrCreatesAndCounts() {
        assertEquals(integer(1), run("INCR", "n"));
        assertEquals(integer(2), run("INCR", "n"));
        assertEquals(BulkString.of("2"), run("GET", "n"));
    }

    @Test
    void decrCountsDownAndCrossesZero() {
        assertEquals(integer(-1), run("DECR", "n"));
        assertEquals(integer(-2), run("DECR", "n"));
        run("SET", "m", "1");
        assertEquals(integer(0), run("DECR", "m"));
        assertEquals(integer(-1), run("DECR", "m"));
    }

    @Test
    void incrWorksOnExistingNumericString() {
        run("SET", "n", "41");
        assertEquals(integer(42), run("INCR", "n"));
        run("SET", "neg", "-10");
        assertEquals(integer(-9), run("INCR", "neg"));
    }

    @Test
    void incrRejectsNonCanonicalOrNonNumericValues() {
        for (String bad : new String[] {"abc", "", " 1", "1 ", "+5", "007", "-0", "1.5", "1e3", "9223372036854775808"}) {
            run("SET", "n", bad);
            assertEquals("ERR value is not an integer or out of range", errorText(run("INCR", "n")), "value: '" + bad + "'");
            assertEquals(BulkString.of(bad), run("GET", "n"), "value must be untouched: '" + bad + "'");
        }
    }

    @Test
    void incrDetectsOverflowAndLeavesValueUnchanged() {
        run("SET", "max", String.valueOf(Long.MAX_VALUE));
        assertEquals("ERR increment or decrement would overflow", errorText(run("INCR", "max")));
        assertEquals(BulkString.of(String.valueOf(Long.MAX_VALUE)), run("GET", "max"));

        run("SET", "min", String.valueOf(Long.MIN_VALUE));
        assertEquals("ERR increment or decrement would overflow", errorText(run("DECR", "min")));
    }

    @Test
    void incrReachesTheLimitExactly() {
        run("SET", "n", String.valueOf(Long.MAX_VALUE - 1));
        assertEquals(integer(Long.MAX_VALUE), run("INCR", "n"));
        run("SET", "m", String.valueOf(Long.MIN_VALUE + 1));
        assertEquals(integer(Long.MIN_VALUE), run("DECR", "m"));
    }

    // ---- APPEND / STRLEN ----

    @Test
    void appendCreatesAndExtends() {
        assertEquals(integer(5), run("APPEND", "k", "hello"));
        assertEquals(integer(11), run("APPEND", "k", " world"));
        assertEquals(BulkString.of("hello world"), run("GET", "k"));
    }

    @Test
    void appendEmptyToMissingKeyCreatesEmptyString() {
        assertEquals(integer(0), run("APPEND", "k", ""));
        assertEquals(integer(1), run("EXISTS", "k"));
    }

    @Test
    void strlenCountsBytesNotCharacters() {
        assertEquals(integer(0), run("STRLEN", "missing"));
        run("SET", "k", "héllo"); // é is 2 bytes in UTF-8
        assertEquals(integer(6), run("STRLEN", "k"));
    }

    // ---- KEYS / DBSIZE / FLUSHALL ----

    @Test
    void keysMatchesPattern() {
        run("SET", "user:1", "a");
        run("SET", "user:2", "b");
        run("SET", "order:1", "c");

        assertEquals(Set.of("user:1", "user:2", "order:1"), keys("*"));
        assertEquals(Set.of("user:1", "user:2"), keys("user:*"));
        assertEquals(Set.of("user:2"), keys("user:[2-9]"));
        assertEquals(Set.of(), keys("nothing*"));
    }

    private Set<String> keys(String pattern) {
        ArrayValue reply = assertInstanceOf(ArrayValue.class, run("KEYS", pattern));
        Set<String> result = new HashSet<>();
        for (RespValue element : reply.elements()) {
            result.add(assertInstanceOf(BulkString.class, element).asString());
        }
        return result;
    }

    @Test
    void dbsize() {
        assertEquals(integer(0), run("DBSIZE"));
        run("SET", "a", "1");
        run("SET", "b", "2");
        run("SET", "a", "3"); // overwrite, not a new key
        assertEquals(integer(2), run("DBSIZE"));
        run("DEL", "a");
        assertEquals(integer(1), run("DBSIZE"));
    }

    @Test
    void flushall() {
        run("SET", "a", "1");
        run("SET", "b", "2");
        assertEquals(OK, run("FLUSHALL"));
        assertEquals(integer(0), run("DBSIZE"));
        run("SET", "a", "1");
        assertEquals(OK, run("FLUSHALL", "async"));
        assertEquals(OK, run("FLUSHALL", "SYNC"));
        assertEquals(integer(0), run("DBSIZE"));
    }

    @Test
    void flushallRejectsBadOptions() {
        run("SET", "a", "1");
        assertEquals("ERR syntax error", errorText(run("FLUSHALL", "NOW")));
        assertEquals("ERR syntax error", errorText(run("FLUSHALL", "ASYNC", "SYNC")));
        assertEquals(integer(1), run("DBSIZE")); // nothing was deleted
    }
}
