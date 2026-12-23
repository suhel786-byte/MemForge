package dev.memforge.protocol;

import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Converts {@link RespValue}s to their wire format. */
public final class RespEncoder {

    private static final byte[] CRLF = {'\r', '\n'};
    private static final byte[] NULL_BULK = "$-1\r\n".getBytes(StandardCharsets.US_ASCII);

    private RespEncoder() {}

    public static byte[] encode(RespValue value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            encode(value, out);
        } catch (IOException e) {
            throw new IllegalStateException("ByteArrayOutputStream does not throw", e);
        }
        return out.toByteArray();
    }

    public static void encode(RespValue value, OutputStream out) throws IOException {
        switch (value) {
            case SimpleString s -> writeLine(out, '+', s.value());
            case ErrorMessage e -> writeLine(out, '-', e.message());
            case IntegerValue i -> writeLine(out, ':', Long.toString(i.value()));
            case BulkString b -> {
                writeLine(out, '$', Integer.toString(b.value().length));
                out.write(b.value());
                out.write(CRLF);
            }
            case ArrayValue a -> {
                writeLine(out, '*', Integer.toString(a.elements().size()));
                for (RespValue element : a.elements()) {
                    encode(element, out);
                }
            }
            case Null n -> out.write(NULL_BULK);
        }
    }

    private static void writeLine(OutputStream out, char type, String content) throws IOException {
        out.write(type);
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.write(CRLF);
    }
}
