package dev.memforge.store;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BytesTest {

    @Test
    void equalityAndHashCodeUseContent() {
        Bytes a = Bytes.copyOf(new byte[] {1, 2, 3});
        Bytes b = Bytes.wrap(new byte[] {1, 2, 3});
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, Bytes.copyOf(new byte[] {1, 2}));
        assertNotEquals(a, Bytes.copyOf(new byte[] {1, 2, 4}));
    }

    @Test
    void worksAsMapKey() {
        Map<Bytes, String> map = new HashMap<>();
        map.put(Bytes.copyOf(new byte[] {9, 9}), "value");
        assertEquals("value", map.get(Bytes.copyOf(new byte[] {9, 9})));
    }

    @Test
    void copyOfIsolatesFromLaterChanges() {
        byte[] source = {1, 2, 3};
        Bytes bytes = Bytes.copyOf(source);
        source[0] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, bytes.toByteArray());
    }

    @Test
    void toByteArrayReturnsACopy() {
        Bytes bytes = Bytes.copyOf(new byte[] {1, 2, 3});
        byte[] out = bytes.toByteArray();
        out[0] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, bytes.toByteArray());
        assertNotSame(out, bytes.toByteArray());
    }

    @Test
    void concat() {
        Bytes joined = Bytes.copyOf(new byte[] {1, 2}).concat(Bytes.copyOf(new byte[] {3}));
        assertArrayEquals(new byte[] {1, 2, 3}, joined.toByteArray());
        assertEquals(3, joined.length());
        assertEquals(Bytes.EMPTY, Bytes.EMPTY.concat(Bytes.EMPTY));
    }

    @Test
    void toStringDoesNotRevealContent() {
        assertTrue(Bytes.copyOf("secret".getBytes()).toString().equals("Bytes[length=6]"));
    }
}
