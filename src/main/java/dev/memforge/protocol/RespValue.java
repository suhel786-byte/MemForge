package dev.memforge.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A value in the Redis Serialization Protocol (RESP2).
 *
 * <p>Both null bulk strings ({@code $-1}) and null arrays ({@code *-1}) decode to {@link Null}.
 * The encoder always writes {@link Null} as {@code $-1\r\n}.
 */
public sealed interface RespValue {

    /** {@code +OK\r\n}. Cannot contain CR or LF. */
    record SimpleString(String value) implements RespValue {
        public SimpleString {
            RespValue.requireNoLineBreaks(value);
        }
    }

    /** {@code -ERR message\r\n}. Cannot contain CR or LF. */
    record ErrorMessage(String message) implements RespValue {
        public ErrorMessage {
            RespValue.requireNoLineBreaks(message);
        }
    }

    /** {@code :42\r\n}. */
    record IntegerValue(long value) implements RespValue {}

    /**
     * {@code $5\r\nhello\r\n}. Binary-safe. The array is not copied, so callers must not modify it.
     */
    record BulkString(byte[] value) implements RespValue {
        public BulkString {
            Objects.requireNonNull(value, "value");
        }

        public static BulkString of(String text) {
            return new BulkString(text.getBytes(StandardCharsets.UTF_8));
        }

        public String asString() {
            return new String(value, StandardCharsets.UTF_8);
        }

        // Records compare arrays by reference, so equality is defined by content here.
        @Override
        public boolean equals(Object other) {
            return other instanceof BulkString that && Arrays.equals(value, that.value);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "BulkString[" + asString() + "]";
        }
    }

    /** {@code *2\r\n...}. */
    record ArrayValue(List<RespValue> elements) implements RespValue {
        public ArrayValue {
            elements = List.copyOf(elements);
        }
    }

    /** The null value: {@code $-1\r\n} or {@code *-1\r\n}. */
    enum Null implements RespValue {
        INSTANCE
    }

    private static void requireNoLineBreaks(String text) {
        Objects.requireNonNull(text, "text");
        if (text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Value must not contain CR or LF");
        }
    }
}
