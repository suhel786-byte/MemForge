package dev.memforge.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.testutil.MutableClock;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class DatabaseExpiryTest {

    private static final long START = 1_000_000;

    private final MutableClock clock = new MutableClock(START);
    private final Database db = new Database(clock);

    private static Bytes b(String text) {
        return Bytes.copyOf(text.getBytes(StandardCharsets.UTF_8));
    }

    private void put(String key) {
        db.put(b(key), new StringValue(b("v")));
    }

    @Test
    void keyDiesExactlyAtItsDeadline() {
        put("k");
        assertTrue(db.setExpiry(b("k"), START + 100));

        clock.advance(99);
        assertTrue(db.contains(b("k")));
        assertEquals(1, db.remainingMillis(b("k")));

        clock.advance(1); // now == deadline
        assertFalse(db.contains(b("k")));
    }

    @Test
    void deadKeysAreInvisibleToEveryAccessor() {
        for (String name : new String[] {"get", "typedGet", "contains", "remove", "remainingMillis", "setExpiry", "clearExpiry"}) {
            put("k");
            db.setExpiry(b("k"), START + 10);
            clock.advance(10);

            switch (name) {
                case "get" -> assertNull(db.get(b("k")));
                case "typedGet" -> assertNull(db.get(b("k"), StringValue.class));
                case "contains" -> assertFalse(db.contains(b("k")));
                case "remove" -> assertFalse(db.remove(b("k"))); // dead keys are not "removed"
                case "remainingMillis" -> assertEquals(Database.NO_SUCH_KEY, db.remainingMillis(b("k")));
                case "setExpiry" -> assertFalse(db.setExpiry(b("k"), START + 1_000_000));
                case "clearExpiry" -> assertFalse(db.clearExpiry(b("k")));
                default -> throw new AssertionError(name);
            }
            assertEquals(0, db.rawSize(), name); // the access also freed it
            clock.advance(-10);
        }
    }

    @Test
    void sizeAndKeysNeverIncludeDeadKeys() {
        put("live");
        put("dying");
        put("never");
        db.setExpiry(b("dying"), START + 50);
        db.setExpiry(b("live"), START + 500);

        assertEquals(3, db.size());
        clock.advance(50);
        assertEquals(3, db.rawSize()); // the dying key is still stored until something touches it
        assertEquals(2, db.size());
        assertEquals(java.util.Set.of(b("live"), b("never")), new java.util.HashSet<>(db.keys()));
        assertEquals(2, db.rawSize());
    }

    @Test
    void rawSizeShowsDeadKeysUntilSomethingTouchesThem() {
        put("a");
        put("b");
        db.setExpiry(b("a"), START + 10);
        db.setExpiry(b("b"), START + 10);
        clock.advance(10);
        assertEquals(2, db.rawSize()); // nothing has looked at them yet
        db.removeExpired(Integer.MAX_VALUE);
        assertEquals(0, db.rawSize());
    }

    @Test
    void removeExpiredHonoursTheLimit() {
        for (int i = 0; i < 25; i++) {
            put("k" + i);
            db.setExpiry(b("k" + i), START + 10 + i); // different deadlines
        }
        put("same-time-1");
        put("same-time-2");
        db.setExpiry(b("same-time-1"), START + 5);
        db.setExpiry(b("same-time-2"), START + 5);
        clock.advance(1000);

        assertEquals(10, db.removeExpired(10));
        assertEquals(17, db.rawSize());
        assertEquals(10, db.removeExpired(10));
        assertEquals(7, db.removeExpired(10)); // fewer left than the limit
        assertEquals(0, db.removeExpired(10));
        assertEquals(0, db.rawSize());
    }

    @Test
    void removeExpiredDeletesEarliestFirst() {
        put("late");
        put("early");
        db.setExpiry(b("late"), START + 20);
        db.setExpiry(b("early"), START + 10);
        clock.advance(100);
        assertEquals(1, db.removeExpired(1));
        assertNull(db.get(b("early")));
        assertEquals(1, db.rawSize()); // "late" is due too but not yet deleted
    }

    @Test
    void removeExpiredIgnoresKeysThatAreNotDue() {
        put("k");
        db.setExpiry(b("k"), START + 100);
        clock.advance(99);
        assertEquals(0, db.removeExpired(10));
        assertEquals(1, db.rawSize());
    }

    @Test
    void settingANewDeadlineReplacesTheOldOne() {
        put("k");
        db.setExpiry(b("k"), START + 100);
        db.setExpiry(b("k"), START + 500);
        clock.advance(200);
        assertEquals(0, db.removeExpired(10)); // the old 100ms deadline must be gone from the index
        assertTrue(db.contains(b("k")));
        assertEquals(300, db.remainingMillis(b("k")));
    }

    @Test
    void remainingMillisReportsMissingNoExpiryAndTimeLeft() {
        assertEquals(Database.NO_SUCH_KEY, db.remainingMillis(b("missing")));
        put("k");
        assertEquals(Database.NO_EXPIRY, db.remainingMillis(b("k")));
        db.setExpiry(b("k"), START + 1234);
        assertEquals(1234, db.remainingMillis(b("k")));
        clock.advance(234);
        assertEquals(1000, db.remainingMillis(b("k")));
    }

    @Test
    void setExpiryOnMissingKeyFails() {
        assertFalse(db.setExpiry(b("missing"), START + 100));
        assertEquals(0, db.rawSize());
    }

    @Test
    void clearExpiryRemovesTheDeadline() {
        put("k");
        assertFalse(db.clearExpiry(b("k"))); // had none
        db.setExpiry(b("k"), START + 10);
        assertTrue(db.clearExpiry(b("k")));
        clock.advance(1000);
        assertTrue(db.contains(b("k")));
        assertEquals(Database.NO_EXPIRY, db.remainingMillis(b("k")));
        assertEquals(0, db.removeExpired(10)); // and it is gone from the time index too
    }

    @Test
    void putKeepsTheDeadlineOfALiveKey() {
        put("k");
        db.setExpiry(b("k"), START + 100);
        db.put(b("k"), new StringValue(b("new value")));
        assertEquals(100, db.remainingMillis(b("k")));
    }

    @Test
    void putOnADeadKeyStartsFresh() {
        put("k");
        db.setExpiry(b("k"), START + 10);
        clock.advance(10);
        put("k"); // the old key was dead, so this is a new key
        assertEquals(Database.NO_EXPIRY, db.remainingMillis(b("k")));
        clock.advance(1_000_000);
        assertTrue(db.contains(b("k")));
    }

    @Test
    void removeDropsTheDeadline() {
        put("k");
        db.setExpiry(b("k"), START + 100);
        assertTrue(db.remove(b("k")));
        put("k"); // recreated: must not inherit the old deadline
        assertEquals(Database.NO_EXPIRY, db.remainingMillis(b("k")));
        assertEquals(0, db.removeExpired(10));
    }

    @Test
    void clearForgetsEveryDeadline() {
        put("a");
        db.setExpiry(b("a"), START + 10);
        db.clear();
        put("a");
        clock.advance(100);
        assertTrue(db.contains(b("a")));
        assertEquals(0, db.removeExpired(10));
    }

    @Test
    void manyKeysWithTheSameDeadline() {
        for (int i = 0; i < 100; i++) {
            put("k" + i);
            db.setExpiry(b("k" + i), START + 10);
        }
        db.clearExpiry(b("k0"));
        clock.advance(10);
        assertEquals(99, db.removeExpired(1000));
        assertEquals(List.of(b("k0")), db.keys());
    }

    @Test
    void typedGetAlsoHonoursExpiry() {
        db.put(b("l"), new ListValue());
        db.setExpiry(b("l"), START + 10);
        clock.advance(10);
        assertNull(db.get(b("l"), ListValue.class)); // missing, not WRONGTYPE
        assertNull(db.get(b("l"), StringValue.class));
    }
}
