package dev.memforge.store;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class GlobPatternTest {

    private static boolean matches(String pattern, String text) {
        return GlobPattern.compile(pattern.getBytes(StandardCharsets.ISO_8859_1))
                .matches(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void literals() {
        assertTrue(matches("hello", "hello"));
        assertFalse(matches("hello", "hell"));
        assertFalse(matches("hello", "hello!"));
        assertTrue(matches("", ""));
        assertFalse(matches("", "x"));
    }

    @Test
    void star() {
        assertTrue(matches("*", ""));
        assertTrue(matches("*", "anything"));
        assertTrue(matches("h*llo", "hllo"));
        assertTrue(matches("h*llo", "heeeello"));
        assertFalse(matches("h*llo", "hella"));
        assertTrue(matches("user:*", "user:42"));
        assertFalse(matches("user:*", "usr:42"));
        assertTrue(matches("*abc", "xabcabc"));
        assertTrue(matches("a*b*c", "aXbYc"));
        assertFalse(matches("a*b*c", "aXcYb"));
        assertTrue(matches("**a**", "bab"));
    }

    @Test
    void questionMark() {
        assertTrue(matches("h?llo", "hello"));
        assertTrue(matches("h?llo", "hallo"));
        assertFalse(matches("h?llo", "hllo"));
        assertFalse(matches("h?llo", "heello"));
    }

    @Test
    void classes() {
        assertTrue(matches("h[ae]llo", "hello"));
        assertTrue(matches("h[ae]llo", "hallo"));
        assertFalse(matches("h[ae]llo", "hillo"));
        assertTrue(matches("h[^e]llo", "hallo"));
        assertFalse(matches("h[^e]llo", "hello"));
        assertTrue(matches("h[a-b]llo", "hbllo"));
        assertFalse(matches("h[a-b]llo", "hcllo"));
        assertTrue(matches("[z-a]", "m")); // reversed range is normalized
    }

    @Test
    void escapes() {
        assertTrue(matches("a\\*b", "a*b"));
        assertFalse(matches("a\\*b", "aXb"));
        assertTrue(matches("a\\?", "a?"));
        assertTrue(matches("[\\]]", "]"));
        assertTrue(matches("trailing\\", "trailing\\"));
    }

    @Test
    void unterminatedClassRunsToTheEnd() {
        assertTrue(matches("[abc", "b"));
        assertFalse(matches("[abc", "d"));
    }

    @Test
    void matchesNonAsciiBytes() {
        assertTrue(GlobPattern.compile(new byte[] {'*', (byte) 0xFF})
                .matches(new byte[] {1, 2, (byte) 0xFF}));
        assertTrue(GlobPattern.compile(new byte[] {'[', (byte) 0x80, '-', (byte) 0xFF, ']'})
                .matches(new byte[] {(byte) 0xC0}));
    }

    @Test
    @Timeout(5)
    void doesNotBacktrackExponentially() {
        String text = "a".repeat(5000);
        assertFalse(matches("a*a*a*a*a*a*a*a*b", text));
        assertTrue(matches("a*a*a*a*a*a*a*a*", text));
    }
}
