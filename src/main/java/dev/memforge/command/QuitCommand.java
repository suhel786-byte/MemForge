package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.SimpleString;
import java.util.List;

/** {@code QUIT}: replies {@code OK}, then the server closes the connection. */
public final class QuitCommand implements Command {

    @Override
    public String name() {
        return "QUIT";
    }

    @Override
    public int arity() {
        return -1;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        session.requestClose();
        return new SimpleString("OK");
    }
}
