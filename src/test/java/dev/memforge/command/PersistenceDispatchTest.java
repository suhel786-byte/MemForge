package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import dev.memforge.testutil.MutableClock;
import dev.memforge.testutil.RecordingLog;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the dispatcher writes to the log for each kind of command. */
class PersistenceDispatchTest {

    private static final long START = 1_700_000_000_000L;

    private final MutableClock clock = new MutableClock(START);
    private final Database database = new Database(clock);
    private final RecordingLog log = new RecordingLog();
    private final CommandDispatcher dispatcher =
            new CommandDispatcher(CommandRegistry.withDefaultCommands(database), log);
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

    // ---- what is logged ----

    @Test
    void aSuccessfulWriteIsLoggedAsReceived() {
        run("lpush", "L", "a", "b"); // casing and arguments exactly as the client sent them
        run("SET", "k", "v");
        run("INCR", "n");
        assertEquals(List.of("lpush L a b", "SET k v", "INCR n"), log.logged());
    }

    @Test
    void readCommandsAreNotLogged() {
        run("SET", "k", "v");
        run("RPUSH", "l", "a");
        run("HSET", "h", "f", "v");
        run("SADD", "s", "m");
        int before = log.logged().size();

        for (String[] read : new String[][] {
            {"PING"}, {"ECHO", "x"}, {"GET", "k"}, {"EXISTS", "k"}, {"STRLEN", "k"}, {"KEYS", "*"},
            {"DBSIZE"}, {"TYPE", "k"}, {"LLEN", "l"}, {"LRANGE", "l", "0", "-1"}, {"HGET", "h", "f"},
            {"HGETALL", "h"}, {"HLEN", "h"}, {"HEXISTS", "h", "f"}, {"SISMEMBER", "s", "m"},
            {"SMEMBERS", "s"}, {"SCARD", "s"}, {"TTL", "k"}, {"PTTL", "k"}, {"COMMAND"}
        }) {
            run(read);
        }
        assertEquals(before, log.logged().size());
    }

    @Test
    void failedCommandsAreNotLogged() {
        run("SET", "str", "text");
        run("RPUSH", "list", "a");
        int before = log.logged().size();

        run("NOPE", "x"); // unknown command
        run("SET", "k"); // wrong arity
        run("INCR", "str"); // not an integer
        run("LPUSH", "str", "x"); // WRONGTYPE
        run("GET", "list"); // WRONGTYPE
        run("SET", "k", "v", "EX", "abc"); // bad option
        run("SET", "k", "v", "BOGUS"); // syntax error
        run("HSET", "h", "f"); // missing value
        run("EXPIRE", "str", "abc");
        run("FLUSHALL", "NOW");

        assertEquals(before, log.logged().size());
    }

    @Test
    void aNoOpWriteIsStillLoggedAsReceivedAndReplaysHarmlessly() {
        // Commands other than SET and EXPIRE do not say whether they changed anything. Replaying
        // them reaches the same state, so logging them is only a little wasteful.
        assertEquals(new RespValue.IntegerValue(0), run("DEL", "missing"));
        assertEquals(List.of("DEL missing"), log.logged());
    }

    @Test
    void theLogIsInExecutionOrder() {
        run("SET", "a", "1");
        run("INCR", "a");
        run("APPEND", "a", "x");
        run("DEL", "a");
        assertEquals(List.of("SET a 1", "INCR a", "APPEND a x", "DEL a"), log.logged());
    }

    // ---- time-relative commands are logged as absolute ----

    @Test
    void setWithExIsLoggedAsSetPlusAbsoluteDeadline() {
        run("SET", "k", "v", "EX", "10");
        assertEquals(List.of("SET k v ; PEXPIREAT k " + (START + 10_000)), log.logged());
    }

    @Test
    void setWithPxAndConditionIsLoggedWithoutTheOptions() {
        run("SET", "k", "v", "NX", "PX", "500");
        assertEquals(List.of("SET k v ; PEXPIREAT k " + (START + 500)), log.logged());
    }

    @Test
    void setWithOnlyAConditionIsLoggedAsPlainSet() {
        run("SET", "a", "1", "NX");
        run("SET", "a", "2", "XX");
        assertEquals(List.of("SET a 1", "SET a 2"), log.logged());
    }

    @Test
    void aSetWhoseConditionFailedLogsNothing() {
        run("SET", "k", "v");
        run("SET", "k", "other", "NX", "EX", "10");
        run("SET", "missing", "v", "XX");
        assertEquals(List.of("SET k v"), log.logged());
    }

    @Test
    void expireAndPexpireAreLoggedAsAbsoluteTimes() {
        run("SET", "k", "v");
        clock.advance(1_000);
        run("EXPIRE", "k", "10");
        run("PEXPIRE", "k", "250");
        assertEquals(
                List.of(
                        "SET k v",
                        "PEXPIREAT k " + (START + 1_000 + 10_000),
                        "PEXPIREAT k " + (START + 1_000 + 250)),
                log.logged());
    }

    @Test
    void expireOnAMissingKeyLogsNothing() {
        run("EXPIRE", "missing", "10");
        run("PEXPIRE", "missing", "10");
        assertEquals(List.of(), log.logged());
    }

    @Test
    void expireWithZeroOrLessIsLoggedAsDel() {
        run("SET", "k", "v");
        assertEquals(new RespValue.IntegerValue(1), run("EXPIRE", "k", "0"));
        run("SET", "j", "v");
        run("PEXPIRE", "j", "-5");
        assertEquals(List.of("SET k v", "DEL k", "SET j v", "DEL j"), log.logged());
    }

    @Test
    void expireWithZeroOnAMissingKeyLogsNothing() {
        run("EXPIRE", "missing", "0");
        assertEquals(List.of(), log.logged());
    }

    @Test
    void pexpireatIsLoggedAsReceived() {
        run("SET", "k", "v");
        run("PEXPIREAT", "k", String.valueOf(START + 5_000));
        assertEquals(List.of("SET k v", "PEXPIREAT k " + (START + 5_000)), log.logged());
    }

    @Test
    void anOverrideFromOneCommandDoesNotLeakIntoTheNext() {
        run("SET", "k", "v");
        run("SET", "k", "other", "NX"); // asks for nothing to be logged
        run("DEL", "k"); // no override: must be logged as received
        assertEquals(List.of("SET k v", "DEL k"), log.logged());
    }

    // ---- PEXPIREAT itself ----

    @Test
    void pexpireatSetsAnAbsoluteDeadline() {
        run("SET", "k", "v");
        assertEquals(new RespValue.IntegerValue(1), run("PEXPIREAT", "k", String.valueOf(START + 5_000)));
        assertEquals(new RespValue.IntegerValue(5_000), run("PTTL", "k"));
    }

    @Test
    void pexpireatInThePastDeletesTheKey() {
        run("SET", "k", "v");
        assertEquals(new RespValue.IntegerValue(1), run("PEXPIREAT", "k", String.valueOf(START - 1)));
        assertEquals(Null.INSTANCE, run("GET", "k"));
        assertEquals(new RespValue.IntegerValue(0), run("PEXPIREAT", "k", String.valueOf(START + 1)));
    }

    @Test
    void pexpireatRejectsNonIntegers() {
        run("SET", "k", "v");
        assertEquals("ERR value is not an integer or out of range", errorText(run("PEXPIREAT", "k", "soon")));
        assertEquals("ERR wrong number of arguments for 'pexpireat' command", errorText(run("PEXPIREAT", "k")));
    }

    // ---- a broken log ----

    @Test
    void whenTheLogHasFailedWritesAreRefusedAndNothingChanges() {
        run("SET", "existing", "1");
        log.markFailed();

        assertTrue(errorText(run("SET", "new", "v")).startsWith("MISCONF"));
        assertTrue(errorText(run("INCR", "existing")).startsWith("MISCONF"));
        assertTrue(errorText(run("EXPIRE", "existing", "5")).startsWith("MISCONF"));
        assertTrue(errorText(run("SET", "new", "v")).contains("write commands are disabled"));

        assertEquals(Null.INSTANCE, run("GET", "new")); // the refused write did not run
        assertEquals(BulkString.of("1"), run("GET", "existing")); // and did not change anything
        assertEquals(new RespValue.IntegerValue(-1), run("TTL", "existing"));
    }

    @Test
    void whenTheLogHasFailedReadsStillWork() {
        run("SET", "k", "v");
        log.markFailed();
        assertEquals(BulkString.of("v"), run("GET", "k"));
        assertEquals(new SimpleString("PONG"), run("PING"));
        assertEquals(new RespValue.IntegerValue(1), run("DBSIZE"));
    }

    @Test
    void aFailureWhileLoggingSaysTheCommandWasAppliedButNotSaved() {
        log.failOnNextAppend();
        String error = errorText(run("SET", "k", "v"));
        assertTrue(error.startsWith("MISCONF"), error);
        assertTrue(error.contains("applied in memory but not saved"), error);

        // The honest state of the world: the value is in memory, and the log is now failed.
        assertEquals(BulkString.of("v"), run("GET", "k"));
        assertTrue(errorText(run("SET", "other", "v")).contains("write commands are disabled"));
        assertEquals(Null.INSTANCE, run("GET", "other"));
    }

    @Test
    void withoutALogEverythingBehavesAsBefore() {
        CommandDispatcher plain = new CommandDispatcher(CommandRegistry.withDefaultCommands(new Database()));
        assertEquals(new SimpleString("OK"), plain.handle(new ClientSession(),
                new ArrayValue(List.of(BulkString.of("SET"), BulkString.of("k"), BulkString.of("v")))));
    }
}
