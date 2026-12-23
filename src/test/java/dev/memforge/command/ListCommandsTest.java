package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import org.junit.jupiter.api.Test;

class ListCommandsTest extends CollectionTestSupport {

    @Test
    void rpushAppendsInOrder() {
        assertEquals(integer(3), run("RPUSH", "l", "a", "b", "c"));
        assertEquals(array("a", "b", "c"), run("LRANGE", "l", "0", "-1"));
        assertEquals(integer(4), run("RPUSH", "l", "d"));
        assertEquals(simple("list"), run("TYPE", "l"));
    }

    @Test
    void lpushPushesOneByOneSoTheOrderIsReversed() {
        assertEquals(integer(3), run("LPUSH", "l", "a", "b", "c"));
        assertEquals(array("c", "b", "a"), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void mixedPushes() {
        run("RPUSH", "l", "b");
        run("LPUSH", "l", "a");
        run("RPUSH", "l", "c");
        assertEquals(array("a", "b", "c"), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void popWithoutCount() {
        run("RPUSH", "l", "a", "b", "c");
        assertEquals(BulkString.of("a"), run("LPOP", "l"));
        assertEquals(BulkString.of("c"), run("RPOP", "l"));
        assertEquals(array("b"), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void popFromMissingKeyIsNull() {
        assertEquals(Null.INSTANCE, run("LPOP", "nothing"));
        assertEquals(Null.INSTANCE, run("RPOP", "nothing"));
        assertEquals(Null.INSTANCE, run("LPOP", "nothing", "3"));
    }

    @Test
    void popWithCount() {
        run("RPUSH", "l", "a", "b", "c", "d");
        assertEquals(array("a", "b"), run("LPOP", "l", "2"));
        assertEquals(array("d", "c"), run("RPOP", "l", "5")); // more than available: returns what exists
        assertKeyRemoved("l", 0);
    }

    @Test
    void popWithCountZeroReturnsEmptyAndKeepsTheList() {
        run("RPUSH", "l", "a");
        assertEquals(array(), run("LPOP", "l", "0"));
        assertEquals(integer(1), run("LLEN", "l"));
    }

    @Test
    void popRejectsBadCounts() {
        run("RPUSH", "l", "a");
        assertEquals("ERR value is not an integer or out of range", errorText(run("LPOP", "l", "abc")));
        assertEquals("ERR value is out of range, must be positive", errorText(run("LPOP", "l", "-1")));
        assertEquals("ERR wrong number of arguments for 'lpop' command", errorText(run("LPOP", "l", "1", "2")));
        assertEquals(integer(1), run("LLEN", "l")); // nothing was popped
    }

    @Test
    void poppingTheLastElementDeletesTheKey() {
        run("RPUSH", "l", "only");
        run("SET", "other", "x");
        assertEquals(BulkString.of("only"), run("LPOP", "l"));
        assertKeyRemoved("l", 1);
        assertEquals(integer(0), run("LLEN", "l"));
        assertEquals(array(), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void aKeyCanBeRecreatedAfterItsListEmptied() {
        run("RPUSH", "l", "a");
        run("LPOP", "l");
        assertEquals(integer(1), run("RPUSH", "l", "fresh"));
        assertEquals(array("fresh"), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void llen() {
        assertEquals(integer(0), run("LLEN", "missing"));
        run("RPUSH", "l", "a", "b");
        assertEquals(integer(2), run("LLEN", "l"));
    }

    @Test
    void lrangeIndexRules() {
        run("RPUSH", "l", "a", "b", "c", "d", "e");
        assertEquals(array("b", "c"), run("LRANGE", "l", "1", "2"));
        assertEquals(array("d", "e"), run("LRANGE", "l", "-2", "-1"));
        assertEquals(array("a", "b", "c", "d", "e"), run("LRANGE", "l", "-100", "100"));
        assertEquals(array(), run("LRANGE", "l", "3", "1"));
        assertEquals(array(), run("LRANGE", "l", "10", "20"));
        assertEquals(array(), run("LRANGE", "missing", "0", "-1"));
    }

    @Test
    void lrangeRejectsNonIntegerIndexes() {
        run("RPUSH", "l", "a");
        assertEquals("ERR value is not an integer or out of range", errorText(run("LRANGE", "l", "a", "1")));
        assertEquals("ERR value is not an integer or out of range", errorText(run("LRANGE", "l", "0", "1.5")));
    }

    @Test
    void elementsAreBinarySafe() {
        run("RPUSH", "l", "line1\r\nline2", "");
        assertEquals(array("line1\r\nline2", ""), run("LRANGE", "l", "0", "-1"));
    }

    @Test
    void arity() {
        assertEquals("ERR wrong number of arguments for 'lpush' command", errorText(run("LPUSH", "l")));
        assertEquals("ERR wrong number of arguments for 'rpush' command", errorText(run("RPUSH", "l")));
        assertEquals("ERR wrong number of arguments for 'lpop' command", errorText(run("LPOP")));
        assertEquals("ERR wrong number of arguments for 'llen' command", errorText(run("LLEN")));
        assertEquals("ERR wrong number of arguments for 'lrange' command", errorText(run("LRANGE", "l", "0")));
    }
}
