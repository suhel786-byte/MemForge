package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Database;
import java.util.List;
import java.util.Locale;

/**
 * {@code FLUSHALL [ASYNC|SYNC]}: deletes every key. Both modes behave the same here, because the
 * deletion always happens on the command thread.
 */
public final class FlushallCommand extends AbstractCommand {

    private final Database database;

    public FlushallCommand(Database database) {
        super("FLUSHALL", -1, true);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        if (args.size() > 1) {
            return CommandErrors.syntaxError();
        }
        if (args.size() == 1) {
            String mode = args.get(0).asString().toUpperCase(Locale.ROOT);
            if (!mode.equals("ASYNC") && !mode.equals("SYNC")) {
                return CommandErrors.syntaxError();
            }
        }
        database.clear();
        return new SimpleString("OK");
    }
}
