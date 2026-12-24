package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.IntegerValue;
import dev.memforge.store.Database;
import java.util.List;

/** {@code DEL key [key ...]}: deletes keys and replies with how many existed. */
public final class DelCommand extends AbstractCommand {

    private final Database database;

    public DelCommand(Database database) {
        super("DEL", -2, true);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        long removed = 0;
        for (BulkString key : args) {
            if (database.remove(bytes(key))) {
                removed++;
            }
        }
        return new IntegerValue(removed);
    }
}
