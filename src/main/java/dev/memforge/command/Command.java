package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.util.List;

/** One Redis command, such as {@code PING}. Implementations must be stateless or thread-safe. */
public interface Command {

    /** The command name. Matching is case-insensitive. */
    String name();

    /**
     * The number of words in a valid request, counting the command name itself (Redis convention).
     * A positive value means exactly that many. A negative value means at least that many,
     * so {@code -2} accepts {@code GET k} and {@code GET k extra}. Zero is not allowed.
     */
    int arity();

    /**
     * Runs the command. The dispatcher has already checked the arity.
     *
     * @param args the arguments after the command name. {@code args.get(0)} is the first argument.
     */
    RespValue execute(ClientSession session, List<BulkString> args);

    /**
     * True if the command can change the data. After a write command succeeds, the dispatcher
     * records it in the {@link WriteLog}. A command that is not marked here is never persisted.
     */
    default boolean isWrite() {
        return false;
    }
}
