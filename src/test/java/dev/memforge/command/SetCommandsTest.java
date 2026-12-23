package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SetCommandsTest extends CollectionTestSupport {

    @Test
    void saddCountsNewMembersOnly() {
        assertEquals(integer(3), run("SADD", "s", "a", "b", "c"));
        assertEquals(integer(1), run("SADD", "s", "c", "d"));
        assertEquals(integer(0), run("SADD", "s", "a", "a"));
        assertEquals(integer(4), run("SCARD", "s"));
        assertEquals(simple("set"), run("TYPE", "s"));
    }

    @Test
    void duplicatesInOneSaddCountOnce() {
        assertEquals(integer(1), run("SADD", "s", "x", "x", "x"));
        assertEquals(integer(1), run("SCARD", "s"));
    }

    @Test
    void smembersKeepsInsertionOrder() {
        run("SADD", "s", "z", "a", "m");
        assertEquals(array("z", "a", "m"), run("SMEMBERS", "s"));
        assertEquals(array(), run("SMEMBERS", "missing"));
    }

    @Test
    void sismember() {
        run("SADD", "s", "a");
        assertEquals(integer(1), run("SISMEMBER", "s", "a"));
        assertEquals(integer(0), run("SISMEMBER", "s", "b"));
        assertEquals(integer(0), run("SISMEMBER", "missing", "a"));
    }

    @Test
    void sremCountsRemovedMembers() {
        run("SADD", "s", "a", "b", "c");
        assertEquals(integer(2), run("SREM", "s", "a", "c", "nope"));
        assertEquals(array("b"), run("SMEMBERS", "s"));
        assertEquals(integer(0), run("SREM", "missing", "a"));
    }

    @Test
    void removingTheLastMemberDeletesTheKey() {
        run("SADD", "s", "a");
        run("SET", "other", "x");
        assertEquals(integer(1), run("SREM", "s", "a"));
        assertKeyRemoved("s", 1);
        assertEquals(integer(0), run("SCARD", "s"));
    }

    @Test
    void membersAreBinarySafe() {
        run("SADD", "s", "a\r\nb", "");
        assertEquals(integer(1), run("SISMEMBER", "s", "a\r\nb"));
        assertEquals(integer(1), run("SISMEMBER", "s", ""));
    }

    @Test
    void arity() {
        assertEquals("ERR wrong number of arguments for 'sadd' command", errorText(run("SADD", "s")));
        assertEquals("ERR wrong number of arguments for 'srem' command", errorText(run("SREM", "s")));
        assertEquals("ERR wrong number of arguments for 'sismember' command", errorText(run("SISMEMBER", "s")));
        assertEquals("ERR wrong number of arguments for 'smembers' command", errorText(run("SMEMBERS")));
        assertEquals("ERR wrong number of arguments for 'scard' command", errorText(run("SCARD")));
    }
}
