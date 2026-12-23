package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import java.util.List;

/** {@code GET key}: the value, or null if the key does not exist. */
public final class GetCommand extends AbstractCommand {

    private final Database database;

    public GetCommand(Database database) {
        super("GET", 2);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return switch (database.get(bytes(args.get(0)))) {
            case null -> Null.INSTANCE;
            case StringValue string -> new BulkString(string.value().toByteArray());
        };
    }
}
