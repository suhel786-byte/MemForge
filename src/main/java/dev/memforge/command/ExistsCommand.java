package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Database;
import java.util.List;

/** {@code EXISTS key [key ...]}: how many of the given keys exist. A repeated key counts each time. */
public final class ExistsCommand extends AbstractCommand {

    private final Database database;

    public ExistsCommand(Database database) {
        super("EXISTS", -2);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        long found = 0;
        for (BulkString key : args) {
            if (database.contains(bytes(key))) {
                found++;
            }
        }
        return new IntegerValue(found);
    }
}
