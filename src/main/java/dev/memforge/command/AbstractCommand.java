package dev.memforge.command;

import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Bytes;

/** Holds the name and arity so concrete commands only implement {@code execute}. */
abstract class AbstractCommand implements Command {

    private final String name;
    private final int arity;
    private final boolean write;

    AbstractCommand(String name, int arity) {
        this(name, arity, false);
    }

    AbstractCommand(String name, int arity, boolean write) {
        this.name = name;
        this.arity = arity;
        this.write = write;
    }

    @Override
    public final boolean isWrite() {
        return write;
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public final int arity() {
        return arity;
    }

    /** Uses the request's array without copying: nothing modifies a decoded request. */
    static Bytes bytes(BulkString argument) {
        return Bytes.wrap(argument.value());
    }
}
