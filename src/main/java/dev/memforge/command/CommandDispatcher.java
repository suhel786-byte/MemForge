package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.store.WrongTypeException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates a request and routes it to the matching {@link Command}.
 *
 * <p>Steps: the request must be a non-empty array of bulk strings, the command must exist, and the
 * number of words must satisfy the command's arity. After a write command succeeds, its effect is
 * recorded in the {@link WriteLog}: by default the request as received, or what the command asked
 * for with {@link ClientSession#propagateAs}. A failed command is never recorded. If the log is
 * broken, write commands are refused before they run. A {@link WrongTypeException} becomes a
 * {@code WRONGTYPE} reply. Other exceptions thrown by a command are not caught here. The server
 * turns them into an error reply.
 */
public final class CommandDispatcher implements RequestHandler {

    private final CommandRegistry registry;
    private final WriteLog log;

    public CommandDispatcher(CommandRegistry registry) {
        this(registry, WriteLog.NONE);
    }

    /** @param log receives every successful write command */
    public CommandDispatcher(CommandRegistry registry, WriteLog log) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.log = Objects.requireNonNull(log, "log");
    }

    @Override
    public RespValue handle(ClientSession session, RespValue request) {
        List<BulkString> words = asWords(request);
        if (words == null) {
            return CommandErrors.invalidRequestShape();
        }

        String name = words.get(0).asString();
        Optional<Command> found = registry.lookup(name);
        if (found.isEmpty()) {
            return CommandErrors.unknownCommand(name);
        }
        Command command = found.get();

        if (!arityMatches(command.arity(), words.size())) {
            return CommandErrors.wrongArity(command.name());
        }
        boolean write = command.isWrite();
        if (write && log.isFailed()) {
            return CommandErrors.persistenceDisabled(); // refuse before changing anything
        }

        session.resetPropagation();
        RespValue reply;
        try {
            reply = command.execute(session, words.subList(1, words.size()));
        } catch (WrongTypeException e) {
            session.resetPropagation();
            return CommandErrors.wrongType();
        }

        if (write && !(reply instanceof ErrorMessage)) {
            List<List<BulkString>> effects = session.takePropagation();
            if (effects == null) {
                effects = List.of(words); // the request as received
            }
            if (!effects.isEmpty()) {
                try {
                    log.append(effects);
                } catch (IOException e) {
                    System.err.println("AOF write failed: " + e);
                    return CommandErrors.notPersisted();
                }
            }
        }
        return reply;
    }

    /** Returns the words of the request, or null if it is not a non-empty array of bulk strings. */
    private static List<BulkString> asWords(RespValue request) {
        if (!(request instanceof ArrayValue array) || array.elements().isEmpty()) {
            return null;
        }
        List<BulkString> words = new ArrayList<>(array.elements().size());
        for (RespValue element : array.elements()) {
            if (!(element instanceof BulkString bulk)) {
                return null;
            }
            words.add(bulk);
        }
        return words;
    }

    private static boolean arityMatches(int arity, int wordCount) {
        return arity > 0 ? wordCount == arity : wordCount >= -arity;
    }
}
