package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.store.Bytes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Small helpers for building replies. */
final class Replies {

    private Replies() {}

    static IntegerValue integer(long value) {
        return new IntegerValue(value);
    }

    static BulkString bulk(Bytes value) {
        return new BulkString(value.toByteArray());
    }

    /** A bulk string, or the null reply for a missing value. */
    static RespValue bulkOrNull(Bytes value) {
        return value == null ? Null.INSTANCE : bulk(value);
    }

    static ArrayValue bulkArray(Collection<Bytes> values) {
        List<RespValue> elements = new ArrayList<>(values.size());
        for (Bytes value : values) {
            elements.add(bulk(value));
        }
        return new ArrayValue(elements);
    }
}
