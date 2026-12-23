package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import java.util.List;

/**
 * {@code APPEND key value}: appends to the string (creating it if missing) and replies with the new
 * length. Each call copies the whole string, so repeated appends to a huge value are slow.
 */
public final class AppendCommand extends AbstractCommand {

    static final long MAX_STRING_LENGTH = 512L * 1024 * 1024;

    private final Database database;

    public AppendCommand(Database database) {
        super("APPEND", 3);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        Bytes tail = bytes(args.get(1));

        Bytes existing = switch (database.get(key)) {
            case null -> Bytes.EMPTY;
            case StringValue string -> string.value();
        };
        long newLength = (long) existing.length() + tail.length();
        if (newLength > MAX_STRING_LENGTH) {
            return CommandErrors.stringTooLarge();
        }
        database.put(key, new StringValue(existing.concat(tail)));
        return new IntegerValue(newLength);
    }
}
