package dev.memforge.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DatabaseTest {

    private final Database db = new Database();

    private static Bytes b(String text) {
        return Bytes.copyOf(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void missingKey() {
        assertNull(db.get(b("k")));
        assertFalse(db.contains(b("k")));
        assertFalse(db.remove(b("k")));
        assertEquals(0, db.size());
    }

    @Test
    void putGetOverwrite() {
        db.put(b("k"), new StringValue(b("v1")));
        assertEquals(new StringValue(b("v1")), db.get(b("k")));
        db.put(b("k"), new StringValue(b("v2")));
        assertEquals(new StringValue(b("v2")), db.get(b("k")));
        assertEquals(1, db.size());
    }

    @Test
    void keysWithEqualContentAreTheSameKey() {
        db.put(b("same"), new StringValue(b("1")));
        assertTrue(db.contains(b("same"))); // a different Bytes instance with equal content
    }

    @Test
    void remove() {
        db.put(b("k"), new StringValue(b("v")));
        assertTrue(db.remove(b("k")));
        assertFalse(db.contains(b("k")));
        assertFalse(db.remove(b("k")));
    }

    @Test
    void clearAndKeys() {
        db.put(b("a"), new StringValue(b("1")));
        db.put(b("b"), new StringValue(b("2")));
        assertEquals(Set.of(b("a"), b("b")), new HashSet<>(db.keys()));
        db.clear();
        assertEquals(0, db.size());
        assertTrue(db.keys().isEmpty());
    }

    @Test
    void keysIsASnapshot() {
        db.put(b("a"), new StringValue(b("1")));
        var snapshot = db.keys();
        db.put(b("b"), new StringValue(b("2")));
        assertEquals(1, snapshot.size());
    }

    @Test
    void typedGet() {
        StringValue string = new StringValue(b("v"));
        ListValue list = new ListValue();
        db.put(b("s"), string);
        db.put(b("l"), list);

        assertNull(db.get(b("missing"), StringValue.class));
        assertSame(string, db.get(b("s"), StringValue.class));
        assertSame(list, db.get(b("l"), ListValue.class));
    }

    @Test
    void typedGetThrowsOnTheWrongType() {
        db.put(b("s"), new StringValue(b("v")));
        db.put(b("l"), new ListValue());
        assertThrows(WrongTypeException.class, () -> db.get(b("s"), ListValue.class));
        assertThrows(WrongTypeException.class, () -> db.get(b("l"), StringValue.class));
        assertThrows(WrongTypeException.class, () -> db.get(b("l"), HashValue.class));
        assertThrows(WrongTypeException.class, () -> db.get(b("l"), SetValue.class));
    }
}
