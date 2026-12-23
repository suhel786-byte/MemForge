package dev.memforge.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RespDecoderTest {

    private final RespDecoder decoder = new RespDecoder();

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static ByteBuffer buffer(String text) {
        return ByteBuffer.wrap(bytes(text));
    }

    private RespValue decode(String text) throws RespProtocolException {
        return decoder.decode(buffer(text));
    }

    // ---- valid frames ----

    @Test
    void decodesSimpleString() throws RespProtocolException {
        assertEquals(new SimpleString("OK"), decode("+OK\r\n"));
    }

    @Test
    void decodesError() throws RespProtocolException {
        assertEquals(new ErrorMessage("ERR bad"), decode("-ERR bad\r\n"));
    }

    @Test
    void decodesIntegers() throws RespProtocolException {
        assertEquals(new IntegerValue(1000), decode(":1000\r\n"));
        assertEquals(new IntegerValue(-5), decode(":-5\r\n"));
        assertEquals(new IntegerValue(Long.MAX_VALUE), decode(":" + Long.MAX_VALUE + "\r\n"));
    }

    @Test
    void decodesBulkStrings() throws RespProtocolException {
        assertEquals(BulkString.of("hello"), decode("$5\r\nhello\r\n"));
        assertEquals(BulkString.of(""), decode("$0\r\n\r\n"));
    }

    @Test
    void bulkStringMayContainCrlf() throws RespProtocolException {
        assertEquals(new BulkString(bytes("a\r\nb")), decode("$4\r\na\r\nb\r\n"));
    }

    @Test
    void decodesNulls() throws RespProtocolException {
        assertEquals(Null.INSTANCE, decode("$-1\r\n"));
        assertEquals(Null.INSTANCE, decode("*-1\r\n"));
    }

    @Test
    void decodesArrays() throws RespProtocolException {
        assertEquals(
                new ArrayValue(List.of(BulkString.of("GET"), BulkString.of("k"))),
                decode("*2\r\n$3\r\nGET\r\n$1\r\nk\r\n"));
        assertEquals(new ArrayValue(List.of()), decode("*0\r\n"));
    }

    @Test
    void decodesNestedAndMixedArrays() throws RespProtocolException {
        RespValue expected = new ArrayValue(List.of(
                new IntegerValue(1),
                new ArrayValue(List.of(new SimpleString("x"), Null.INSTANCE))));
        assertEquals(expected, decode("*2\r\n:1\r\n*2\r\n+x\r\n$-1\r\n"));
    }

    @Test
    void decodesRealClientCommand() throws RespProtocolException {
        RespValue expected = new ArrayValue(
                List.of(BulkString.of("SET"), BulkString.of("name"), BulkString.of("suhel")));
        assertEquals(expected, decode("*3\r\n$3\r\nSET\r\n$4\r\nname\r\n$5\r\nsuhel\r\n"));
    }

    // ---- partial input ----

    @ParameterizedTest
    @ValueSource(strings = {
        "+OK\r\n",
        "-ERR bad\r\n",
        ":-1000\r\n",
        "$5\r\nhello\r\n",
        "$-1\r\n",
        "*-1\r\n",
        "*3\r\n$3\r\nSET\r\n$4\r\nname\r\n$5\r\nsuhel\r\n",
        "*2\r\n:1\r\n*2\r\n+x\r\n$-1\r\n",
    })
    void everyStrictPrefixIsIncompleteAndLeavesBufferUntouched(String frame)
            throws RespProtocolException {
        byte[] all = bytes(frame);
        for (int length = 0; length < all.length; length++) {
            ByteBuffer prefix = ByteBuffer.wrap(all, 0, length);
            assertNull(decoder.decode(prefix), "prefix of " + length + " bytes");
            assertEquals(0, prefix.position(), "position must be restored at " + length);
        }
        ByteBuffer whole = ByteBuffer.wrap(all);
        assertNotNull(decoder.decode(whole));
        assertEquals(0, whole.remaining());
    }

    @Test
    void emptyBufferIsIncomplete() throws RespProtocolException {
        assertNull(decoder.decode(ByteBuffer.allocate(0)));
    }

    @Test
    void completesOnceMissingBytesArrive() throws RespProtocolException {
        ByteBuffer buffer = ByteBuffer.allocate(64);
        buffer.put(bytes("$5\r\nhel"));
        buffer.flip();
        assertNull(decoder.decode(buffer));

        // Append the rest after the existing bytes, as a network read would.
        buffer.position(buffer.limit());
        buffer.limit(buffer.capacity());
        buffer.put(bytes("lo\r\n"));
        buffer.flip();
        assertEquals(BulkString.of("hello"), decoder.decode(buffer));
    }

    // ---- pipelining ----

    @Test
    void decodesPipelinedFramesOneAtATime() throws RespProtocolException {
        ByteBuffer buffer = buffer("+ONE\r\n:2\r\n$5\r\nthree\r\n");
        assertEquals(new SimpleString("ONE"), decoder.decode(buffer));
        assertEquals(new IntegerValue(2), decoder.decode(buffer));
        assertEquals(BulkString.of("three"), decoder.decode(buffer));
        assertNull(decoder.decode(buffer));
        assertEquals(0, buffer.remaining());
    }

    @Test
    void keepsTrailingPartialFrameForLater() throws RespProtocolException {
        ByteBuffer buffer = buffer("+OK\r\n+PA");
        assertEquals(new SimpleString("OK"), decoder.decode(buffer));
        assertEquals(5, buffer.position());
        assertNull(decoder.decode(buffer));
        assertEquals(5, buffer.position());
        assertEquals(3, buffer.remaining());
    }

    // ---- malformed input ----

    @ParameterizedTest
    @ValueSource(strings = {
        "?foo\r\n",                 // unknown type byte
        "PING\r\n",                 // inline commands are not supported
        ":abc\r\n",                 // not a number
        ":\r\n",                    // empty number
        ":12.5\r\n",                // not an integer
        "$-2\r\n",                  // negative length other than -1
        "$abc\r\n",                 // bad length
        "$3\r\nabcXY",              // payload not followed by CRLF
        "*-5\r\n",                  // negative array length
        "+bad\nline\r\n",           // bare LF inside a line
        "+bad\rline\r\n",           // bare CR inside a line
        "$600000000\r\n",           // larger than the bulk limit
        "*2000000\r\n",             // larger than the array limit
        "*1\r\n?x\r\n",             // bad element inside an array
        ":99999999999999999999\r\n" // overflows long
    })
    void rejectsMalformedInput(String input) {
        assertThrows(RespProtocolException.class, () -> decode(input));
    }

    @Test
    void rejectsExcessiveNesting() {
        String input = "*1\r\n".repeat(100) + ":1\r\n";
        assertThrows(RespProtocolException.class, () -> decode(input));
    }

    @Test
    void acceptsNestingUpToTheLimit() throws RespProtocolException {
        String input = "*1\r\n".repeat(RespDecoder.MAX_DEPTH) + ":1\r\n";
        assertNotNull(decode(input));
    }

    @Test
    void rejectsOverlongLineWithoutWaitingForCrlf() {
        String input = "+" + "a".repeat(RespDecoder.MAX_LINE_LENGTH + 10);
        assertThrows(RespProtocolException.class, () -> decode(input));
    }

    @Test
    void hugeDeclaredLengthDoesNotAllocateOrFail() throws RespProtocolException {
        // 500 MB is within the limit, but no payload has arrived: report "incomplete", don't allocate.
        assertNull(decode("$500000000\r\n"));
        assertNull(decode("*1000000\r\n:1\r\n"));
    }
}
