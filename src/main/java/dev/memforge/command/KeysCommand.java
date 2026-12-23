package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.GlobPattern;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code KEYS pattern}: all keys matching the glob pattern, in no particular order.
 * It scans every key, so it blocks all other clients for the duration. Fine for learning, not
 * for a large database.
 */
public final class KeysCommand extends AbstractCommand {

    private final Database database;

    public KeysCommand(Database database) {
        super("KEYS", 2);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        GlobPattern pattern = GlobPattern.compile(args.get(0).value());
        List<RespValue> matches = new ArrayList<>();
        for (Bytes key : database.keys()) {
            byte[] bytes = key.toByteArray();
            if (pattern.matches(bytes)) {
                matches.add(new BulkString(bytes));
            }
        }
        return new ArrayValue(matches);
    }
}
