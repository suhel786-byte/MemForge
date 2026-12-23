package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Database;
import java.util.List;

/** {@code DBSIZE}: the number of keys. */
public final class DbsizeCommand extends AbstractCommand {

    private final Database database;

    public DbsizeCommand(Database database) {
        super("DBSIZE", 1);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return new IntegerValue(database.size());
    }
}
