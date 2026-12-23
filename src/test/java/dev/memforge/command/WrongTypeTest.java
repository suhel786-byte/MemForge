package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every typed command must reject every other type with WRONGTYPE and change nothing. */
class WrongTypeTest extends CollectionTestSupport {

    /** Commands that need one specific type. "K" is replaced by the key under test. */
    private static final Map<String, List<String[]>> COMMANDS_BY_TYPE = Map.of(
            "string", List.of(
                    new String[] {"GET", "K"},
                    new String[] {"STRLEN", "K"},
                    new String[] {"APPEND", "K", "x"},
                    new String[] {"INCR", "K"},
                    new String[] {"DECR", "K"}),
            "list", List.of(
                    new String[] {"LPUSH", "K", "x"},
                    new String[] {"RPUSH", "K", "x"},
                    new String[] {"LPOP", "K"},
                    new String[] {"RPOP", "K"},
                    new String[] {"LLEN", "K"},
                    new String[] {"LRANGE", "K", "0", "-1"}),
            "hash", List.of(
                    new String[] {"HSET", "K", "f", "v"},
                    new String[] {"HGET", "K", "f"},
                    new String[] {"HDEL", "K", "f"},
                    new String[] {"HGETALL", "K"},
                    new String[] {"HLEN", "K"},
                    new String[] {"HEXISTS", "K", "f"}),
            "set", List.of(
                    new String[] {"SADD", "K", "m"},
                    new String[] {"SREM", "K", "m"},
                    new String[] {"SISMEMBER", "K", "m"},
                    new String[] {"SMEMBERS", "K"},
                    new String[] {"SCARD", "K"}));

    private void populate() {
        run("FLUSHALL");
        run("SET", "string", "text");
        run("RPUSH", "list", "l1", "l2");
        run("HSET", "hash", "f1", "v1");
        run("SADD", "set", "m1", "m2");
    }

    /** A picture of every key's contents, to prove a rejected command changed nothing. */
    private List<RespValue> snapshot() {
        return List.of(
                run("GET", "string"),
                run("LRANGE", "list", "0", "-1"),
                run("HGETALL", "hash"),
                run("SMEMBERS", "set"),
                run("DBSIZE"));
    }

    private static String[] withKey(String[] template, String key) {
        String[] words = template.clone();
        for (int i = 0; i < words.length; i++) {
            if (words[i].equals("K")) {
                words[i] = key;
            }
        }
        return words;
    }

    @Test
    void everyCommandRejectsEveryOtherType() {
        int checked = 0;
        for (var entry : COMMANDS_BY_TYPE.entrySet()) {
            for (String[] template : entry.getValue()) {
                for (String otherType : COMMANDS_BY_TYPE.keySet()) {
                    if (otherType.equals(entry.getKey())) {
                        continue;
                    }
                    populate();
                    List<RespValue> before = snapshot();

                    String[] command = withKey(template, otherType); // the key is named after its type
                    assertEquals(WRONGTYPE, errorText(run(command)),
                            String.join(" ", command));
                    assertEquals(before, snapshot(), "state changed by: " + String.join(" ", command));
                    checked++;
                }
            }
        }
        assertEquals(22 * 3, checked); // 22 typed commands, each against 3 wrong types
    }

    @Test
    void typeAgnosticCommandsWorkOnEveryType() {
        populate();
        for (String key : new String[] {"string", "list", "hash", "set"}) {
            assertEquals(integer(1), run("EXISTS", key), key);
            assertEquals(simple(key), run("TYPE", key), key);
        }
        assertEquals(integer(4), run("DBSIZE"));
        assertEquals(integer(4), run("DEL", "string", "list", "hash", "set"));
        assertEquals(integer(0), run("DBSIZE"));
    }

    @Test
    void setOverwritesAnyType() {
        populate();
        for (String key : new String[] {"list", "hash", "set"}) {
            assertEquals(simple("OK"), run("SET", key, "now a string"));
            assertEquals(simple("string"), run("TYPE", key));
        }
    }

    @Test
    void setNxRespectsKeysOfAnyType() {
        populate();
        assertEquals(RespValue.Null.INSTANCE, run("SET", "list", "x", "NX"));
        assertEquals(simple("list"), run("TYPE", "list"));
    }

    @Test
    void keysListsKeysOfEveryType() {
        populate();
        RespValue reply = run("KEYS", "*");
        assertTrue(reply instanceof RespValue.ArrayValue a && a.elements().size() == 4);
    }

    @Test
    void typeOfMissingKeyIsNone() {
        assertEquals(simple("none"), run("TYPE", "missing"));
    }

    @Test
    void flushallRemovesEveryType() {
        populate();
        run("FLUSHALL");
        assertEquals(integer(0), run("DBSIZE"));
        List<RespValue> empty = new ArrayList<>(snapshot());
        assertEquals(RespValue.Null.INSTANCE, empty.get(0));
    }
}
