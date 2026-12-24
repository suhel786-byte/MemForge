package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;
import java.util.Objects;

/** A command defined by a name, an arity and a method. Used to group related commands in one class. */
final class SimpleCommand implements Command {

    @FunctionalInterface
    interface Body {
        RespValue execute(ClientSession session, List<BulkString> args);
    }

    private final String name;
    private final int arity;
    private final boolean write;
    private final Body body;

    /** A read-only command. */
    SimpleCommand(String name, int arity, Body body) {
        this(name, arity, false, body);
    }

    SimpleCommand(String name, int arity, boolean write, Body body) {
        this.name = name;
        this.arity = arity;
        this.write = write;
        this.body = Objects.requireNonNull(body);
    }

    @Override
    public boolean isWrite() {
        return write;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public int arity() {
        return arity;
    }

    @Override
    public RespValue execute(ClientSession session, List<BulkString> args) {
        return body.execute(session, args);
    }
}
