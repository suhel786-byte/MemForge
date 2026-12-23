package dev.memforge.protocol;

import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Incremental RESP2 decoder.
 *
 * <p>{@link #decode(ByteBuffer)} reads one value from the buffer's remaining bytes
 * (position to limit):
 * <ul>
 *   <li>Complete value: returns it and leaves the position just after it.
 *   <li>Incomplete value: returns {@code null} and leaves the position unchanged,
 *       so the caller can append more bytes and call again.
 *   <li>Invalid bytes: throws {@link RespProtocolException}.
 * </ul>
 *
 * <p>The decoder keeps no state between calls. An incomplete frame is parsed again from its start
 * when more bytes arrive. That is simple and correct, but it costs time proportional to the frame
 * size per attempt.
 */
public final class RespDecoder {

    /** Longest allowed header or simple-string line, in bytes, excluding CRLF. */
    static final int MAX_LINE_LENGTH = 64 * 1024;
    /** Largest bulk string, matching Redis' default of 512 MB. */
    static final int MAX_BULK_LENGTH = 512 * 1024 * 1024;
    /** Largest number of elements in one array. */
    static final int MAX_ARRAY_LENGTH = 1024 * 1024;
    /** Deepest allowed array nesting. Protects the recursive parser from stack overflow. */
    static final int MAX_DEPTH = 32;

    /** Reads one value, or returns {@code null} if the buffer holds only part of one. */
    public RespValue decode(ByteBuffer buffer) throws RespProtocolException {
        int start = buffer.position();
        RespValue value = parse(buffer, 0);
        if (value == null) {
            buffer.position(start); // incomplete: put everything back
        }
        return value;
    }

    // Returns null when more bytes are needed. The caller restores the buffer position.
    private RespValue parse(ByteBuffer buffer, int depth) throws RespProtocolException {
        if (depth > MAX_DEPTH) {
            throw new RespProtocolException("Arrays nested deeper than " + MAX_DEPTH);
        }
        if (!buffer.hasRemaining()) {
            return null;
        }
        byte type = buffer.get();
        return switch (type) {
            case '+' -> {
                String line = readLine(buffer);
                yield line == null ? null : new SimpleString(line);
            }
            case '-' -> {
                String line = readLine(buffer);
                yield line == null ? null : new ErrorMessage(line);
            }
            case ':' -> {
                String line = readLine(buffer);
                yield line == null ? null : new IntegerValue(parseLong(line));
            }
            case '$' -> parseBulkString(buffer);
            case '*' -> parseArray(buffer, depth);
            default -> throw new RespProtocolException(
                    "Unknown type byte: 0x" + String.format("%02x", type));
        };
    }

    private RespValue parseBulkString(ByteBuffer buffer) throws RespProtocolException {
        String header = readLine(buffer);
        if (header == null) {
            return null;
        }
        long length = parseLong(header);
        if (length == -1) {
            return Null.INSTANCE;
        }
        if (length < 0 || length > MAX_BULK_LENGTH) {
            throw new RespProtocolException("Invalid bulk string length: " + length);
        }
        int size = (int) length;
        // The payload plus its trailing CRLF must be fully present.
        if (buffer.remaining() < (long) size + 2) {
            return null;
        }
        byte[] data = new byte[size];
        buffer.get(data);
        if (buffer.get() != '\r' || buffer.get() != '\n') {
            throw new RespProtocolException("Bulk string not terminated by CRLF");
        }
        return new BulkString(data);
    }

    private RespValue parseArray(ByteBuffer buffer, int depth) throws RespProtocolException {
        String header = readLine(buffer);
        if (header == null) {
            return null;
        }
        long count = parseLong(header);
        if (count == -1) {
            return Null.INSTANCE;
        }
        if (count < 0 || count > MAX_ARRAY_LENGTH) {
            throw new RespProtocolException("Invalid array length: " + count);
        }
        // Do not trust the declared count for allocation: the bytes may never arrive.
        List<RespValue> elements = new ArrayList<>((int) Math.min(count, 1024));
        for (long i = 0; i < count; i++) {
            RespValue element = parse(buffer, depth + 1);
            if (element == null) {
                return null;
            }
            elements.add(element);
        }
        return new ArrayValue(elements);
    }

    /**
     * Reads up to the next CRLF and consumes it. Returns null if the CRLF has not arrived yet.
     * A lone CR or LF inside the line is a protocol error.
     */
    private String readLine(ByteBuffer buffer) throws RespProtocolException {
        int start = buffer.position();
        int limit = buffer.limit();
        for (int i = start; i < limit; i++) {
            if (i - start > MAX_LINE_LENGTH) {
                throw new RespProtocolException("Line longer than " + MAX_LINE_LENGTH + " bytes");
            }
            byte b = buffer.get(i);
            if (b == '\n') {
                throw new RespProtocolException("LF without preceding CR");
            }
            if (b == '\r') {
                if (i + 1 >= limit) {
                    return null; // the LF may still be on its way
                }
                if (buffer.get(i + 1) != '\n') {
                    throw new RespProtocolException("CR not followed by LF");
                }
                byte[] bytes = new byte[i - start];
                buffer.get(bytes);
                buffer.position(i + 2); // skip CRLF
                return new String(bytes, StandardCharsets.UTF_8);
            }
        }
        if (limit - start > MAX_LINE_LENGTH) {
            throw new RespProtocolException("Line longer than " + MAX_LINE_LENGTH + " bytes");
        }
        return null;
    }

    private static long parseLong(String text) throws RespProtocolException {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new RespProtocolException("Invalid integer: '" + abbreviate(text) + "'");
        }
    }

    private static String abbreviate(String text) {
        return text.length() <= 32 ? text : text.substring(0, 32) + "...";
    }
}
