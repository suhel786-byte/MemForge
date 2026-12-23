package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;

/**
 * {@code COMMAND [subcommand ...]}: minimal version. Always replies with an empty array.
 *
 * <p>Real clients such as {@code redis-cli} send {@code COMMAND DOCS} when they connect, so the
 * command must exist. It does not describe our commands yet.
 */
public final class CommandCommand implements Command {

    @Override
    public String name() {
        return "COMMAND";
    }

    @Override
    public int arity() {
        return -1;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return new ArrayValue(List.of());
    }
}
