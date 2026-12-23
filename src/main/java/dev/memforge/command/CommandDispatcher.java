package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.WrongTypeException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates a request and routes it to the matching {@link Command}.
 *
 * <p>Steps: the request must be a non-empty array of bulk strings, the command must exist, and the
 * number of words must satisfy the command's arity. A {@link WrongTypeException} becomes a
 * {@code WRONGTYPE} reply. Other exceptions thrown by a command are not caught here. The server
 * turns them into an error reply.
 */
public final class CommandDispatcher implements RequestHandler {

    private final CommandRegistry registry;

    public CommandDispatcher(CommandRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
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
        try {
            return command.execute(session, words.subList(1, words.size()));
        } catch (WrongTypeException e) {
            return CommandErrors.wrongType();
        }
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
