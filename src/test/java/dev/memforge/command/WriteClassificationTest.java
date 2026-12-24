package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Database;
import dev.memforge.testutil.MutableClock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * A write command that is not marked as a write is never persisted, which loses data silently.
 * These tests make that mistake hard to make.
 */
class WriteClassificationTest {

    private static final Set<String> READ_ONLY = Set.of(
            "PING", "ECHO", "COMMAND", "QUIT", "GET", "EXISTS", "STRLEN", "KEYS", "DBSIZE", "TYPE",
            "LLEN", "LRANGE", "HGET", "HGETALL", "HLEN", "HEXISTS", "SISMEMBER", "SMEMBERS", "SCARD",
            "TTL", "PTTL");

    private static final Set<String> WRITE = Set.of(
            "SET", "DEL", "INCR", "DECR", "APPEND", "FLUSHALL", "LPUSH", "RPUSH", "LPOP", "RPOP",
            "HSET", "HDEL", "SADD", "SREM", "EXPIRE", "PEXPIRE", "PEXPIREAT", "PERSIST");

    /** One valid invocation of each read-only command against the data set up below. */
    private static final List<String[]> READ_SAMPLES = List.of(
            new String[] {"PING"}, new String[] {"PING", "x"}, new String[] {"ECHO", "x"},
            new String[] {"COMMAND"}, new String[] {"QUIT"},
            new String[] {"GET", "str"}, new String[] {"EXISTS", "str", "list"}, new String[] {"STRLEN", "str"},
            new String[] {"KEYS", "*"}, new String[] {"DBSIZE"}, new String[] {"TYPE", "list"},
            new String[] {"LLEN", "list"}, new String[] {"LRANGE", "list", "0", "-1"},
            new String[] {"HGET", "hash", "f"}, new String[] {"HGETALL", "hash"}, new String[] {"HLEN", "hash"},
            new String[] {"HEXISTS", "hash", "f"}, new String[] {"SISMEMBER", "set", "m"},
            new String[] {"SMEMBERS", "set"}, new String[] {"SCARD", "set"},
            new String[] {"TTL", "str"}, new String[] {"PTTL", "str"});

    private final MutableClock clock = new MutableClock(1_700_000_000_000L);
    private final Database database = new Database(clock);
    private final CommandRegistry registry = CommandRegistry.withDefaultCommands(database);
    private final CommandDispatcher dispatcher = new CommandDispatcher(registry);

    private RespValue run(String... words) {
        List<RespValue> elements = new ArrayList<>();
        for (String word : words) {
            elements.add(BulkString.of(word));
        }
        return dispatcher.handle(new ClientSession(), new ArrayValue(elements));
    }

    @Test
    void everyRegisteredCommandIsClassifiedExactlyOnce() {
        Set<String> classified = new HashSet<>(READ_ONLY);
        classified.addAll(WRITE);
        assertEquals(READ_ONLY.size() + WRITE.size(), classified.size(), "a command is in both lists");
        assertEquals(classified, registry.names(),
                "a command was added or removed: classify it in READ_ONLY or WRITE");
    }

    @Test
    void theWriteFlagMatchesTheClassification() {
        for (String name : registry.names()) {
            boolean isWrite = registry.lookup(name).orElseThrow().isWrite();
            assertEquals(WRITE.contains(name), isWrite, name);
        }
    }

    @Test
    void readOnlyCommandsReallyChangeNothing() {
        run("SET", "str", "text", "EX", "100");
        run("RPUSH", "list", "a", "b");
        run("HSET", "hash", "f", "v");
        run("SADD", "set", "m");
        Map<String, String> before = snapshot();

        Set<String> covered = new HashSet<>();
        for (String[] sample : READ_SAMPLES) {
            run(sample);
            covered.add(sample[0]);
            assertEquals(before, snapshot(), "changed by: " + String.join(" ", sample));
        }
        assertEquals(READ_ONLY, covered, "every read-only command needs a sample");
    }

    @Test
    void writeCommandsReallyChangeSomething() {
        run("SET", "str", "text");
        run("RPUSH", "list", "a", "b");
        run("HSET", "hash", "f", "v");
        run("SADD", "set", "m");

        String[][] samples = {
            {"SET", "str", "other"}, {"DEL", "str"}, {"INCR", "n"}, {"DECR", "n"}, {"APPEND", "str", "x"},
            {"LPUSH", "list", "z"}, {"RPUSH", "list", "z"}, {"LPOP", "list"}, {"RPOP", "list"},
            {"HSET", "hash", "g", "w"}, {"HDEL", "hash", "f"}, {"SADD", "set", "n"}, {"SREM", "set", "m"},
            {"EXPIRE", "str", "100"}, {"PEXPIRE", "str", "100000"},
            {"PEXPIREAT", "str", String.valueOf(1_700_000_000_000L + 100_000)},
            {"FLUSHALL"},
        };
        Set<String> covered = new HashSet<>();
        for (String[] sample : samples) {
            // Start each time from the same data so each command has something to change.
            run("FLUSHALL");
            run("SET", "str", "text");
            run("RPUSH", "list", "a", "b");
            run("HSET", "hash", "f", "v");
            run("SADD", "set", "m");
            Map<String, String> before = snapshot();

            run(sample);
            assertTrue(!before.equals(snapshot()), "no change from: " + String.join(" ", sample));
            covered.add(sample[0]);
        }
        // PERSIST needs a key that has a TTL first.
        run("FLUSHALL");
        run("SET", "str", "text", "EX", "100");
        Map<String, String> before = snapshot();
        run("PERSIST", "str");
        assertTrue(!before.equals(snapshot()));
        covered.add("PERSIST");

        assertEquals(WRITE, covered, "every write command needs a sample");
    }

    /** Everything observable about the database: keys, types, contents and deadlines. */
    private Map<String, String> snapshot() {
        Map<String, String> result = new TreeMap<>();
        for (var key : database.keys()) {
            String name = new String(key.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            String type = run("TYPE", name).toString();
            String content = switch (type) {
                case "SimpleString[value=string]" -> run("GET", name).toString();
                case "SimpleString[value=list]" -> run("LRANGE", name, "0", "-1").toString();
                case "SimpleString[value=hash]" -> run("HGETALL", name).toString();
                case "SimpleString[value=set]" -> run("SMEMBERS", name).toString();
                default -> throw new AssertionError(type);
            };
            long remaining = database.remainingMillis(key);
            result.put(name, type + " " + content + " ttl=" + (remaining >= 0 ? database.now() + remaining : remaining));
        }
        return result;
    }
}
