package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import org.junit.jupiter.api.Test;

class HashCommandsTest extends CollectionTestSupport {

    @Test
    void hsetAndHget() {
        assertEquals(integer(1), run("HSET", "h", "name", "suhel"));
        assertEquals(BulkString.of("suhel"), run("HGET", "h", "name"));
        assertEquals(simple("hash"), run("TYPE", "h"));
    }

    @Test
    void hsetCountsOnlyNewFields() {
        assertEquals(integer(2), run("HSET", "h", "a", "1", "b", "2"));
        assertEquals(integer(1), run("HSET", "h", "a", "changed", "c", "3"));
        assertEquals(BulkString.of("changed"), run("HGET", "h", "a"));
        assertEquals(integer(3), run("HLEN", "h"));
    }

    @Test
    void hsetWithAFieldButNoValueIsAnArityErrorAndChangesNothing() {
        assertEquals("ERR wrong number of arguments for 'hset' command", errorText(run("HSET", "h", "a", "1", "b")));
        assertEquals("ERR wrong number of arguments for 'hset' command", errorText(run("HSET", "h", "a")));
        assertEquals(integer(0), run("EXISTS", "h"));
    }

    @Test
    void hgetMissingFieldOrKeyIsNull() {
        run("HSET", "h", "a", "1");
        assertEquals(Null.INSTANCE, run("HGET", "h", "zzz"));
        assertEquals(Null.INSTANCE, run("HGET", "missing", "a"));
    }

    @Test
    void hgetallKeepsInsertionOrder() {
        run("HSET", "h", "z", "1", "a", "2", "m", "3");
        assertEquals(array("z", "1", "a", "2", "m", "3"), run("HGETALL", "h"));
        run("HSET", "h", "z", "updated"); // overwriting keeps the position
        assertEquals(array("z", "updated", "a", "2", "m", "3"), run("HGETALL", "h"));
        assertEquals(array(), run("HGETALL", "missing"));
    }

    @Test
    void hdelCountsRemovedFields() {
        run("HSET", "h", "a", "1", "b", "2", "c", "3");
        assertEquals(integer(2), run("HDEL", "h", "a", "c", "nope"));
        assertEquals(array("b", "2"), run("HGETALL", "h"));
        assertEquals(integer(0), run("HDEL", "missing", "a"));
    }

    @Test
    void deletingTheLastFieldDeletesTheKey() {
        run("HSET", "h", "a", "1");
        run("SET", "other", "x");
        assertEquals(integer(1), run("HDEL", "h", "a"));
        assertKeyRemoved("h", 1);
        assertEquals(integer(0), run("HLEN", "h"));
    }

    @Test
    void hlenAndHexists() {
        assertEquals(integer(0), run("HLEN", "missing"));
        assertEquals(integer(0), run("HEXISTS", "missing", "a"));
        run("HSET", "h", "a", "1");
        assertEquals(integer(1), run("HLEN", "h"));
        assertEquals(integer(1), run("HEXISTS", "h", "a"));
        assertEquals(integer(0), run("HEXISTS", "h", "b"));
    }

    @Test
    void emptyFieldAndValueAreAllowed() {
        run("HSET", "h", "", "");
        assertEquals(BulkString.of(""), run("HGET", "h", ""));
        assertEquals(integer(1), run("HEXISTS", "h", ""));
    }

    @Test
    void arity() {
        assertEquals("ERR wrong number of arguments for 'hget' command", errorText(run("HGET", "h")));
        assertEquals("ERR wrong number of arguments for 'hdel' command", errorText(run("HDEL", "h")));
        assertEquals("ERR wrong number of arguments for 'hgetall' command", errorText(run("HGETALL")));
        assertEquals("ERR wrong number of arguments for 'hexists' command", errorText(run("HEXISTS", "h")));
    }
}
