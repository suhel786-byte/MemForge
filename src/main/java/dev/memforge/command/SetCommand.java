package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.protocol.RespValue.SimpleString;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.StringValue;
import java.util.List;
import java.util.Locale;

/**
 * {@code SET key value [NX|XX]}. Replies OK, or null if the NX/XX condition was not met.
 * {@code EX} and {@code PX} arrive with expiration in milestone M6.
 */
public final class SetCommand extends AbstractCommand {

    private final Database database;

    public SetCommand(Database database) {
        super("SET", -3);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        Bytes value = bytes(args.get(1));

        boolean onlyIfAbsent = false;
        boolean onlyIfPresent = false;
        for (int i = 2; i < args.size(); i++) {
            switch (args.get(i).asString().toUpperCase(Locale.ROOT)) {
                case "NX" -> onlyIfAbsent = true;
                case "XX" -> onlyIfPresent = true;
                default -> {
                    return CommandErrors.syntaxError();
                }
            }
        }
        if (onlyIfAbsent && onlyIfPresent) {
            return CommandErrors.syntaxError();
        }

        boolean exists = database.contains(key);
        if ((onlyIfAbsent && exists) || (onlyIfPresent && !exists)) {
            return Null.INSTANCE;
        }
        database.put(key, new StringValue(value));
        return new SimpleString("OK");
    }
}
