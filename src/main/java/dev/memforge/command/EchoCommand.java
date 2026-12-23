package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;

/** {@code ECHO message}: replies with the message. */
public final class EchoCommand implements Command {

    @Override
    public String name() {
        return "ECHO";
    }

    @Override
    public int arity() {
        return 2;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return args.get(0);
    }
}
