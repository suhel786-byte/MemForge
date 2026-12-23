package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import java.util.List;
import java.util.OptionalLong;

/**
 * {@code INCR key} and {@code DECR key}. A missing key counts as 0. Replies with the new value.
 * The stored value must be a canonical 64-bit integer, and the result must not overflow.
 */
public final class IncrementCommand extends AbstractCommand {

    private final Database database;
    private final long delta;

    private IncrementCommand(String name, long delta, Database database) {
        super(name, 2);
        this.delta = delta;
        this.database = database;
    }

    public static IncrementCommand incr(Database database) {
        return new IncrementCommand("INCR", 1, database);
    }

    public static IncrementCommand decr(Database database) {
        return new IncrementCommand("DECR", -1, database);
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        OptionalLong current = currentValue(key);
        if (current.isEmpty()) {
            return CommandErrors.notAnInteger();
        }
        long updated;
        try {
            updated = Math.addExact(current.getAsLong(), delta);
        } catch (ArithmeticException e) {
            return CommandErrors.overflow();
        }
        database.put(key, new StringValue(Bytes.wrap(Long.toString(updated).getBytes(
                java.nio.charset.StandardCharsets.US_ASCII))));
        return new IntegerValue(updated);
    }

    /** The key's integer value (0 if missing), or empty if the stored string is not an integer. */
    private OptionalLong currentValue(Bytes key) {
        return switch (database.get(key)) {
            case null -> OptionalLong.of(0);
            case StringValue string -> IntegerText.parse(string.value());
        };
    }
}
