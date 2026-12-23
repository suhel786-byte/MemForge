package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import java.util.List;

/** {@code PING [message]}: replies {@code PONG}, or the message if one is given. */
public final class PingCommand implements Command {

    @Override
    public String name() {
        return "PING";
    }

    @Override
    public int arity() {
        return -1;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return switch (args.size()) {
            case 0 -> new SimpleString("PONG");
            case 1 -> args.get(0);
            default -> CommandErrors.wrongArity(name());
        };
    }
}
