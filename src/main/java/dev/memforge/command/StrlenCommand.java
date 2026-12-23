package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import java.util.List;

/** {@code STRLEN key}: length in bytes, or 0 if the key does not exist. */
public final class StrlenCommand extends AbstractCommand {

    private final Database database;

    public StrlenCommand(Database database) {
        super("STRLEN", 2);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        StringValue string = database.get(bytes(args.get(0)), StringValue.class);
        return new IntegerValue(string == null ? 0 : string.value().length());
    }
}
