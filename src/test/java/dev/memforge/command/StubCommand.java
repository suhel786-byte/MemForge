package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;
import java.util.function.BiFunction;

/** A command whose behavior is supplied by the test. */
record StubCommand(
        String name, int arity, BiFunction<ClientSession, List<BulkString>, RespValue> body)
        implements Command {

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return body.apply(session, args);
    }
}
