package dev.memforge.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

class RespEncoderTest {

    private static String encoded(RespValue value) {
        return new String(RespEncoder.encode(value), StandardCharsets.ISO_8859_1);
    }

    @Test
    void encodesSimpleString() {
        assertEquals("+OK\r\n", encoded(new SimpleString("OK")));
    }

    @Test
    void encodesError() {
        assertEquals("-ERR unknown command\r\n", encoded(new ErrorMessage("ERR unknown command")));
    }

    @Test
    void encodesIntegers() {
        assertEquals(":0\r\n", encoded(new IntegerValue(0)));
        assertEquals(":-7\r\n", encoded(new IntegerValue(-7)));
        assertEquals(":" + Long.MAX_VALUE + "\r\n", encoded(new IntegerValue(Long.MAX_VALUE)));
    }

    @Test
    void encodesBulkStrings() {
        assertEquals("$5\r\nhello\r\n", encoded(BulkString.of("hello")));
        assertEquals("$0\r\n\r\n", encoded(BulkString.of("")));
    }

    @Test
    void bulkStringIsBinarySafe() {
        byte[] data = {0, '\r', '\n', (byte) 0xFF};
        byte[] expected = {'$', '4', '\r', '\n', 0, '\r', '\n', (byte) 0xFF, '\r', '\n'};
        assertArrayEquals(expected, RespEncoder.encode(new BulkString(data)));
    }

    @Test
    void encodesNull() {
        assertEquals("$-1\r\n", encoded(Null.INSTANCE));
    }

    @Test
    void encodesArrays() {
        RespValue array = new ArrayValue(List.of(BulkString.of("GET"), BulkString.of("k")));
        assertEquals("*2\r\n$3\r\nGET\r\n$1\r\nk\r\n", encoded(array));
        assertEquals("*0\r\n", encoded(new ArrayValue(List.of())));
    }

    @Test
    void encodesNestedArrays() {
        RespValue nested = new ArrayValue(List.of(
                new IntegerValue(1), new ArrayValue(List.of(new SimpleString("x")))));
        assertEquals("*2\r\n:1\r\n*1\r\n+x\r\n", encoded(nested));
    }

    @Test
    void simpleStringAndErrorRejectLineBreaks() {
        assertThrows(IllegalArgumentException.class, () -> new SimpleString("a\r\nb"));
        assertThrows(IllegalArgumentException.class, () -> new SimpleString("a\nb"));
        assertThrows(IllegalArgumentException.class, () -> new ErrorMessage("a\rb"));
    }

    @Test
    void decoderReadsBackWhatEncoderWrote() throws RespProtocolException {
        List<RespValue> values = List.of(
                new SimpleString("PONG"),
                new ErrorMessage("ERR boom"),
                new IntegerValue(-123456789L),
                new BulkString(new byte[] {0, 1, '\r', '\n', (byte) 0x80}),
                BulkString.of(""),
                Null.INSTANCE,
                new ArrayValue(List.of(
                        BulkString.of("a"),
                        new ArrayValue(List.of(new IntegerValue(1), Null.INSTANCE)))));
        for (RespValue value : values) {
            ByteBuffer buffer = ByteBuffer.wrap(RespEncoder.encode(value));
            assertEquals(value, new RespDecoder().decode(buffer));
            assertEquals(0, buffer.remaining());
        }
    }
}
