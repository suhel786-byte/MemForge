package dev.memforge.command;

import dev.memforge.store.Bytes;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;

/** Parses stored strings as 64-bit integers the way Redis does. */
final class IntegerText {

    private IntegerText() {}

    /**
     * Accepts only the canonical decimal form of a signed 64-bit integer. Rejects spaces, a leading
     * {@code +}, leading zeros such as {@code 007}, {@code -0}, empty text, and out-of-range values.
     */
    static OptionalLong parse(Bytes text) {
        if (text.length() == 0 || text.length() > 20) { // Long.MIN_VALUE has 20 characters
            return OptionalLong.empty();
        }
        String s = new String(text.toByteArray(), StandardCharsets.ISO_8859_1);
        try {
            long value = Long.parseLong(s);
            return Long.toString(value).equals(s) ? OptionalLong.of(value) : OptionalLong.empty();
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }
}
