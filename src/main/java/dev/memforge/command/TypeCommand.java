package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import dev.memforge.store.HashValue;
import dev.memforge.store.ListValue;
import dev.memforge.store.SetValue;
import dev.memforge.store.StringValue;
import java.util.List;

/**
 * {@code TYPE key}: string, list, hash, set, or none.
 * The switch is exhaustive on purpose: adding a value type breaks the build here until it is named.
 */
public final class TypeCommand extends AbstractCommand {

    private final Database database;

    public TypeCommand(Database database) {
        super("TYPE", 2);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        String type = switch (database.get(bytes(args.get(0)))) {
            case null -> "none";
            case StringValue value -> "string";
            case ListValue value -> "list";
            case HashValue value -> "hash";
            case SetValue value -> "set";
        };
        return new SimpleString(type);
    }
}
