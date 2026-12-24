package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.testutil.MutableClock;
import org.junit.jupiter.api.Test;

class ExpireCommandsTest extends CollectionTestSupport {

    private static final long START = 1_700_000_000_000L;
    private static final String OK = "OK";

    private final MutableClock fakeClock;

    ExpireCommandsTest() {
        super(new MutableClock(START));
        this.fakeClock = (MutableClock) clock;
    }

    // ---- EXPIRE / PEXPIRE / TTL / PTTL ----

    @Test
    void expireThenKeyDisappears() {
        run("SET", "k", "v");
        assertEquals(integer(1), run("EXPIRE", "k", "10"));
        fakeClock.advance(9_999);
        assertEquals(BulkString.of("v"), run("GET", "k"));
        fakeClock.advance(1);
        assertEquals(Null.INSTANCE, run("GET", "k"));
        assertEquals(integer(0), run("EXISTS", "k"));
        assertEquals(simple("none"), run("TYPE", "k"));
    }

    @Test
    void pexpireUsesMilliseconds() {
        run("SET", "k", "v");
        assertEquals(integer(1), run("PEXPIRE", "k", "250"));
        fakeClock.advance(249);
        assertEquals(integer(1), run("EXISTS", "k"));
        fakeClock.advance(1);
        assertEquals(integer(0), run("EXISTS", "k"));
    }

    @Test
    void expireOnMissingKeyReturnsZero() {
        assertEquals(integer(0), run("EXPIRE", "missing", "10"));
        assertEquals(integer(0), run("PEXPIRE", "missing", "10"));
    }

    @Test
    void expireReplacesAnExistingExpiry() {
        run("SET", "k", "v", "EX", "100");
        run("EXPIRE", "k", "5");
        assertEquals(integer(5), run("TTL", "k"));
        run("EXPIRE", "k", "500");
        assertEquals(integer(500), run("TTL", "k"));
    }

    @Test
    void expireWithZeroOrNegativeDeletesTheKeyAtOnce() {
        run("SET", "a", "v");
        assertEquals(integer(1), run("EXPIRE", "a", "0"));
        assertEquals(integer(0), run("EXISTS", "a"));

        run("SET", "b", "v");
        assertEquals(integer(1), run("PEXPIRE", "b", "-100"));
        assertEquals(integer(0), run("EXISTS", "b"));

        assertEquals(integer(0), run("EXPIRE", "missing", "-1")); // nothing to delete
    }

    @Test
    void expireWorksOnEveryType() {
        run("RPUSH", "l", "a");
        run("HSET", "h", "f", "v");
        run("SADD", "s", "m");
        for (String key : new String[] {"l", "h", "s"}) {
            assertEquals(integer(1), run("EXPIRE", key, "1"));
        }
        fakeClock.advance(1000);
        assertEquals(integer(0), run("DBSIZE"));
    }

    @Test
    void expireRejectsBadArguments() {
        run("SET", "k", "v");
        assertEquals("ERR value is not an integer or out of range", errorText(run("EXPIRE", "k", "abc")));
        assertEquals("ERR value is not an integer or out of range", errorText(run("EXPIRE", "k", "1.5")));
        assertEquals("ERR value is not an integer or out of range", errorText(run("PEXPIRE", "missing", "abc")));
        assertEquals("ERR invalid expire time in 'expire' command",
                errorText(run("EXPIRE", "k", String.valueOf(Long.MAX_VALUE))));
        assertEquals("ERR invalid expire time in 'pexpire' command",
                errorText(run("PEXPIRE", "k", String.valueOf(Long.MAX_VALUE))));
        assertEquals(integer(-1), run("TTL", "k")); // none of the failures changed the key
    }

    @Test
    void ttlAndPttl() {
        assertEquals(integer(-2), run("TTL", "missing"));
        assertEquals(integer(-2), run("PTTL", "missing"));

        run("SET", "k", "v");
        assertEquals(integer(-1), run("TTL", "k"));
        assertEquals(integer(-1), run("PTTL", "k"));

        run("PEXPIRE", "k", "10000");
        assertEquals(integer(10), run("TTL", "k"));
        assertEquals(integer(10_000), run("PTTL", "k"));
        fakeClock.advance(2_500);
        assertEquals(integer(8), run("TTL", "k")); // 7500 ms rounds to 8 s
        assertEquals(integer(7_500), run("PTTL", "k"));
    }

    @Test
    void ttlRoundsToTheNearestSecond() {
        run("SET", "k", "v");
        run("PEXPIRE", "k", "1499");
        assertEquals(integer(1), run("TTL", "k"));
        run("PEXPIRE", "k", "1500");
        assertEquals(integer(2), run("TTL", "k"));
        run("PEXPIRE", "k", "400");
        assertEquals(integer(0), run("TTL", "k")); // still alive, rounds down to 0
    }

    @Test
    void ttlOfAnExpiredKeyIsMinusTwo() {
        run("SET", "k", "v", "PX", "10");
        fakeClock.advance(10);
        assertEquals(integer(-2), run("TTL", "k"));
    }

    // ---- PERSIST ----

    @Test
    void persistRemovesTheExpiry() {
        run("SET", "k", "v", "EX", "10");
        assertEquals(integer(1), run("PERSIST", "k"));
        assertEquals(integer(-1), run("TTL", "k"));
        fakeClock.advance(1_000_000);
        assertEquals(BulkString.of("v"), run("GET", "k"));
    }

    @Test
    void persistReturnsZeroWhenThereIsNothingToRemove() {
        run("SET", "k", "v");
        assertEquals(integer(0), run("PERSIST", "k"));
        assertEquals(integer(0), run("PERSIST", "missing"));
    }

    // ---- SET with EX / PX ----

    @Test
    void setWithEx() {
        assertEquals(simple(OK), run("SET", "k", "v", "EX", "30"));
        assertEquals(integer(30), run("TTL", "k"));
        fakeClock.advance(30_000);
        assertEquals(Null.INSTANCE, run("GET", "k"));
    }

    @Test
    void setWithPx() {
        assertEquals(simple(OK), run("SET", "k", "v", "px", "1500"));
        assertEquals(integer(1500), run("PTTL", "k"));
    }

    @Test
    void setCombinesExpiryWithNxAndXxInAnyOrder() {
        assertEquals(simple(OK), run("SET", "a", "v", "EX", "10", "NX"));
        assertEquals(integer(10), run("TTL", "a"));
        assertEquals(simple(OK), run("SET", "a", "v2", "XX", "PX", "5000"));
        assertEquals(integer(5), run("TTL", "a"));
    }

    @Test
    void plainSetRemovesTheTtl() {
        run("SET", "k", "v", "EX", "10");
        run("SET", "k", "new");
        assertEquals(integer(-1), run("TTL", "k"));
        fakeClock.advance(1_000_000);
        assertEquals(BulkString.of("new"), run("GET", "k"));
    }

    @Test
    void setOverwritingACollectionAlsoRemovesItsTtl() {
        run("RPUSH", "k", "a");
        run("EXPIRE", "k", "10");
        run("SET", "k", "text");
        assertEquals(integer(-1), run("TTL", "k"));
    }

    @Test
    void failedConditionalSetLeavesTheTtlAlone() {
        run("SET", "k", "v", "EX", "10");
        assertEquals(Null.INSTANCE, run("SET", "k", "other", "NX", "EX", "999"));
        assertEquals(integer(10), run("TTL", "k"));
        assertEquals(BulkString.of("v"), run("GET", "k"));
    }

    @Test
    void setRejectsBadExpiryOptionsAndChangesNothing() {
        run("SET", "k", "orig", "EX", "10");
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "EX")));
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "EX", "5", "PX", "5")));
        assertEquals("ERR syntax error", errorText(run("SET", "k", "v", "EX", "5", "EX", "6")));
        assertEquals("ERR value is not an integer or out of range", errorText(run("SET", "k", "v", "EX", "x")));
        assertEquals("ERR invalid expire time in 'set' command", errorText(run("SET", "k", "v", "EX", "0")));
        assertEquals("ERR invalid expire time in 'set' command", errorText(run("SET", "k", "v", "PX", "-5")));
        assertEquals("ERR invalid expire time in 'set' command",
                errorText(run("SET", "k", "v", "EX", String.valueOf(Long.MAX_VALUE))));
        assertEquals("ERR invalid expire time in 'set' command",
                errorText(run("SET", "k", "v", "PX", String.valueOf(Long.MAX_VALUE))));
        assertEquals(BulkString.of("orig"), run("GET", "k"));
        assertEquals(integer(10), run("TTL", "k"));
    }

    // ---- other commands and TTLs ----

    @Test
    void incrAndAppendKeepTheTtl() {
        run("SET", "n", "1", "EX", "10");
        run("INCR", "n");
        assertEquals(integer(10), run("TTL", "n"));
        run("APPEND", "n", "0");
        assertEquals(integer(10), run("TTL", "n"));
    }

    @Test
    void collectionWritesKeepTheTtl() {
        run("RPUSH", "l", "a");
        run("HSET", "h", "f", "v");
        run("SADD", "s", "m");
        for (String key : new String[] {"l", "h", "s"}) {
            run("EXPIRE", key, "10");
        }
        run("RPUSH", "l", "b");
        run("HSET", "h", "g", "w");
        run("SADD", "s", "n");
        for (String key : new String[] {"l", "h", "s"}) {
            assertEquals(integer(10), run("TTL", key), key);
        }
    }

    @Test
    void anEmptiedCollectionLosesItsTtlSoARecreatedKeyStartsClean() {
        run("RPUSH", "l", "a");
        run("EXPIRE", "l", "10");
        run("LPOP", "l"); // list empties, key is deleted
        run("RPUSH", "l", "fresh");
        assertEquals(integer(-1), run("TTL", "l"));
    }

    @Test
    void delRemovesTheTtlToo() {
        run("SET", "k", "v", "EX", "10");
        run("DEL", "k");
        run("SET", "k", "again");
        assertEquals(integer(-1), run("TTL", "k"));
    }

    @Test
    void anExpiredKeyCanBeRecreatedWithoutTheOldTtl() {
        run("SET", "k", "old", "PX", "10");
        fakeClock.advance(10);
        assertEquals(integer(1), run("RPUSH", "k", "now a list")); // not WRONGTYPE: old key is dead
        assertEquals(integer(-1), run("TTL", "k"));
        assertEquals(simple("list"), run("TYPE", "k"));
    }

    // ---- exact DBSIZE / KEYS / EXISTS (option A) ----

    @Test
    void dbsizeKeysAndExistsNeverCountDeadKeys() {
        run("SET", "live", "1");
        run("SET", "dying", "2", "PX", "100");
        run("RPUSH", "dying-list", "x");
        run("PEXPIRE", "dying-list", "100");
        assertEquals(integer(3), run("DBSIZE"));

        fakeClock.advance(100);
        assertEquals(integer(1), run("DBSIZE"));
        assertEquals(array("live"), run("KEYS", "*"));
        assertEquals(integer(1), run("EXISTS", "live", "dying", "dying-list"));
        assertEquals(integer(0), run("DEL", "dying"));
    }

    @Test
    void flushallClearsTtls() {
        run("SET", "k", "v", "EX", "10");
        run("FLUSHALL");
        run("SET", "k", "v");
        assertEquals(integer(-1), run("TTL", "k"));
    }

    @Test
    void arity() {
        assertEquals("ERR wrong number of arguments for 'expire' command", errorText(run("EXPIRE", "k")));
        assertEquals("ERR wrong number of arguments for 'pexpire' command", errorText(run("PEXPIRE", "k", "1", "2")));
        assertEquals("ERR wrong number of arguments for 'ttl' command", errorText(run("TTL")));
        assertEquals("ERR wrong number of arguments for 'pttl' command", errorText(run("PTTL", "a", "b")));
        assertEquals("ERR wrong number of arguments for 'persist' command", errorText(run("PERSIST")));
    }
}
