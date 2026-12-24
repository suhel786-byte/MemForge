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
import java.util.OptionalLong;

/**
 * {@code SET key value [NX|XX] [EX seconds|PX milliseconds]}.
 *
 * <p>Replies OK, or null if the NX/XX condition was not met. A successful SET replaces a value of
 * any type and removes any previous TTL. All options are checked before anything changes.
 */
public final class SetCommand extends AbstractCommand {

    private final Database database;

    public SetCommand(Database database) {
        super("SET", -3, true);
        this.database = database;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        Bytes value = bytes(args.get(1));

        boolean onlyIfAbsent = false;
        boolean onlyIfPresent = false;
        boolean hasExpiry = false;
        long ttlMillis = 0;

        int i = 2;
        while (i < args.size()) {
            String option = args.get(i).asString().toUpperCase(Locale.ROOT);
            switch (option) {
                case "NX" -> {
                    onlyIfAbsent = true;
                    i++;
                }
                case "XX" -> {
                    onlyIfPresent = true;
                    i++;
                }
                case "EX", "PX" -> {
                    if (hasExpiry || i + 1 >= args.size()) {
                        return CommandErrors.syntaxError();
                    }
                    OptionalLong amount = IntegerText.parse(bytes(args.get(i + 1)));
                    if (amount.isEmpty()) {
                        return CommandErrors.notAnInteger();
                    }
                    if (amount.getAsLong() <= 0) {
                        return CommandErrors.invalidExpireTime("set");
                    }
                    OptionalLong millis = option.equals("EX")
                            ? ExpireCommands.toMillis(amount.getAsLong(), 1000)
                            : OptionalLong.of(amount.getAsLong());
                    if (millis.isEmpty()) {
                        return CommandErrors.invalidExpireTime("set");
                    }
                    ttlMillis = millis.getAsLong();
                    hasExpiry = true;
                    i += 2;
                }
                default -> {
                    return CommandErrors.syntaxError();
                }
            }
        }
        if (onlyIfAbsent && onlyIfPresent) {
            return CommandErrors.syntaxError();
        }

        OptionalLong deadline = OptionalLong.empty();
        if (hasExpiry) {
            deadline = ExpireCommands.deadline(database.now(), ttlMillis);
            if (deadline.isEmpty()) {
                return CommandErrors.invalidExpireTime("set");
            }
        }

        boolean exists = database.contains(key);
        if ((onlyIfAbsent && exists) || (onlyIfPresent && !exists)) {
            session.propagateNothing(); // nothing changed, so nothing to log
            return Null.INSTANCE;
        }
        database.put(key, new StringValue(value));
        database.clearExpiry(key); // a plain SET removes the old TTL
        if (deadline.isPresent()) {
            database.setExpiry(key, deadline.getAsLong());
        }

        // Log the outcome, not the options: NX/XX already held, and EX/PX become an absolute time.
        List<BulkString> set = List.of(BulkString.of("SET"), args.get(0), args.get(1));
        session.propagateAs(deadline.isPresent()
                ? List.of(set, ExpireCommands.pexpireat(args.get(0), deadline.getAsLong()))
                : List.of(set));
        return new SimpleString("OK");
    }
}
