package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.testutil.MutableClock;
import dev.memforge.testutil.RecordingLog;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The property the log exists for: replaying the logged commands into an empty database, at a
 * later time, gives the same data and the same expiry deadlines as the original run.
 */
class AofReplayEquivalenceTest {

    private static final long START = 1_700_000_000_000L;

    private final MutableClock originalClock = new MutableClock(START);
    private final Database original = new Database(originalClock);
    private final RecordingLog log = new RecordingLog();
    private final CommandDispatcher originalDispatcher =
            new CommandDispatcher(CommandRegistry.withDefaultCommands(original), log);
    private final ClientSession originalSession = new ClientSession();

    private final MutableClock replayClock = new MutableClock(START);
    private final Database replayed = new Database(replayClock);
    private final CommandDispatcher replayDispatcher =
            new CommandDispatcher(CommandRegistry.withDefaultCommands(replayed));

    private void run(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        originalDispatcher.handle(originalSession, new ArrayValue(elements));
    }

    private static List<String[]> script() {
        return List.of(
                new String[] {"SET", "a", "1"},
                new String[] {"INCR", "a"},
                new String[] {"APPEND", "a", "x"},
                new String[] {"SET", "b", "v", "EX", "100"},
                new String[] {"EXPIRE", "a", "50"},
                new String[] {"RPUSH", "l", "1", "2", "3", "4"},
                new String[] {"LPOP", "l"},
                new String[] {"RPOP", "l"},
                new String[] {"PEXPIRE", "l", "5000"},
                new String[] {"HSET", "h", "f", "1", "g", "2"},
                new String[] {"HDEL", "h", "f"},
                new String[] {"SADD", "s", "x", "y", "z"},
                new String[] {"SREM", "s", "x"},
                new String[] {"SET", "c", "v", "PX", "3000", "NX"},
                new String[] {"SET", "c", "ignored", "NX"}, // condition fails: must not be replayed
                new String[] {"DEL", "missing"},
                new String[] {"EXPIRE", "missing", "10"},
                new String[] {"SET", "d", "v"},
                new String[] {"EXPIRE", "d", "0"}, // deletes d
                new String[] {"PERSIST", "b"},
                new String[] {"SET", "e", "v", "EX", "90"},
                new String[] {"SET", "e", "v2"}, // a plain SET drops the TTL
                new String[] {"SET", "f", "v", "EX", "1000"},
                new String[] {"LPUSH", "f", "x"}, // WRONGTYPE: fails, not logged
                new String[] {"INCR", "b"}, // not an integer: fails, not logged
                new String[] {"SET", "gone", "v"},
                new String[] {"FLUSHALL"},
                new String[] {"SET", "z", "last", "EX", "10"},
                new String[] {"SET", "keep", "v"},
                new String[] {"RPUSH", "k2", "a"},
                new String[] {"EXPIRE", "k2", "30"});
    }

    @Test
    void replayingTheLogReproducesDataAndDeadlines() {
        for (String[] command : script()) {
            run(command);
            originalClock.advance(100); // time passes between commands
        }

        // The restart happens later: all deadlines are still in the future, but "now" has moved.
        replayClock.advance(originalClock.millis() - START + 1_500);
        for (List<BulkString> words : log.allCommands()) {
            RespValue reply = replayDispatcher.handle(new ClientSession(), new ArrayValue(new ArrayList<RespValue>(words)));
            assertFalse(reply instanceof ErrorMessage, "replay failed on " + describe(words) + ": " + reply);
        }

        assertEquals(snapshot(original), snapshot(replayed));
        assertFalse(snapshot(original).isEmpty());
    }

    @Test
    void relativeTimesAreNotReplayedRelativeToTheRestart() {
        run("SET", "k", "v", "EX", "10");
        run("EXPIRE", "k", "20");
        long deadline = original.now() + 20_000;

        replayClock.advance(5_000); // the restart is 5 seconds later
        for (List<BulkString> words : log.allCommands()) {
            replayDispatcher.handle(new ClientSession(), new ArrayValue(new ArrayList<RespValue>(words)));
        }

        Bytes key = Bytes.copyOf("k".getBytes(StandardCharsets.UTF_8));
        // Relative replay would give a deadline 20 s after the restart. Absolute replay keeps the original one.
        assertEquals(deadline, replayed.now() + replayed.remainingMillis(key));
        assertTrue(replayed.remainingMillis(key) > 0);
    }

    @Test
    void theLogForTheScriptContainsNoRelativeTimes() {
        for (String[] command : script()) {
            run(command);
        }
        for (List<BulkString> words : log.allCommands()) {
            String name = words.get(0).asString().toUpperCase();
            assertFalse(name.equals("EXPIRE") || name.equals("PEXPIRE"), "relative command logged: " + describe(words));
            for (BulkString word : words) {
                String text = word.asString().toUpperCase();
                assertFalse(text.equals("EX") || text.equals("PX"), "relative option logged: " + describe(words));
            }
        }
    }

    private static String describe(List<BulkString> words) {
        return words.stream().map(BulkString::asString).reduce((a, b) -> a + " " + b).orElse("");
    }

    /** Keys, types, contents and absolute deadlines, using only the database API. */
    private static Map<String, String> snapshot(Database database) {
        Map<String, String> result = new TreeMap<>();
        CommandDispatcher reader = new CommandDispatcher(CommandRegistry.withDefaultCommands(database));
        for (Bytes key : database.keys()) {
            String name = new String(key.toByteArray(), StandardCharsets.UTF_8);
            String type = read(reader, "TYPE", name);
            String content = switch (type) {
                case "SimpleString[value=string]" -> read(reader, "GET", name);
                case "SimpleString[value=list]" -> read(reader, "LRANGE", name, "0", "-1");
                case "SimpleString[value=hash]" -> read(reader, "HGETALL", name);
                case "SimpleString[value=set]" -> read(reader, "SMEMBERS", name);
                default -> throw new AssertionError(type);
            };
            long remaining = database.remainingMillis(key);
            long deadline = remaining >= 0 ? database.now() + remaining : remaining;
            result.put(name, type + " " + content + " deadline=" + deadline);
        }
        return result;
    }

    private static String read(CommandDispatcher dispatcher, String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return dispatcher.handle(new ClientSession(), new ArrayValue(elements)).toString();
    }
}
