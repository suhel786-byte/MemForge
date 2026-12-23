package dev.memforge.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class ListValueTest {

    private static Bytes b(String text) {
        return Bytes.copyOf(text.getBytes(StandardCharsets.UTF_8));
    }

    private static ListValue listOf(String... items) {
        ListValue list = new ListValue();
        for (String item : items) {
            list.addLast(b(item));
        }
        return list;
    }

    private static List<Bytes> bs(String... items) {
        return java.util.Arrays.stream(items).map(ListValueTest::b).toList();
    }

    @Test
    void pushAndPopAtBothEnds() {
        ListValue list = new ListValue();
        list.addLast(b("b"));
        list.addFirst(b("a"));
        list.addLast(b("c"));
        assertEquals(3, list.size());
        assertEquals(b("a"), list.removeFirst());
        assertEquals(b("c"), list.removeLast());
        assertEquals(b("b"), list.removeFirst());
        assertTrue(list.isEmpty());
        assertNull(list.removeFirst());
        assertNull(list.removeLast());
    }

    @Test
    void rangeFollowsRedisIndexRules() {
        ListValue list = listOf("a", "b", "c", "d", "e");
        assertEquals(bs("a", "b", "c", "d", "e"), list.range(0, -1));
        assertEquals(bs("b", "c"), list.range(1, 2));
        assertEquals(bs("a"), list.range(0, 0));
        assertEquals(bs("e"), list.range(-1, -1));
        assertEquals(bs("d", "e"), list.range(-2, -1));
        assertEquals(bs("a", "b", "c"), list.range(-100, 2)); // start clamped to 0
        assertEquals(bs("d", "e"), list.range(3, 100)); // stop clamped to the end
        assertEquals(bs("a", "b", "c", "d", "e"), list.range(-100, 100));
    }

    @Test
    void rangeThatSelectsNothingIsEmpty() {
        ListValue list = listOf("a", "b", "c");
        assertTrue(list.range(2, 1).isEmpty()); // start after stop
        assertTrue(list.range(3, 10).isEmpty()); // start beyond the end
        assertTrue(list.range(0, -100).isEmpty()); // stop before the start
        assertTrue(list.range(-1, -2).isEmpty());
        assertTrue(new ListValue().range(0, -1).isEmpty());
    }

    @Test
    void rangeDoesNotOverflowOnExtremeIndexes() {
        ListValue list = listOf("a", "b");
        assertEquals(bs("a", "b"), list.range(Long.MIN_VALUE, Long.MAX_VALUE));
        assertTrue(list.range(Long.MAX_VALUE, Long.MAX_VALUE).isEmpty());
    }
}
