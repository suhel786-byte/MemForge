package dev.memforge.command;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Looks up commands by name, ignoring case.
 *
 * <p>Register all commands at startup, before the server accepts clients. Lookups afterwards are
 * read-only, but the map is not synchronized, so do not register while the server is running.
 */
public final class CommandRegistry {

    private final Map<String, Command> commands = new HashMap<>();

    /** A registry containing every command the server currently implements. */
    public static CommandRegistry withDefaultCommands() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(new PingCommand());
        registry.register(new EchoCommand());
        registry.register(new CommandCommand());
        registry.register(new QuitCommand());
        return registry;
    }

    /** @throws IllegalArgumentException if the name is taken or the arity is zero */
    public CommandRegistry register(Command command) {
        if (command.arity() == 0) {
            throw new IllegalArgumentException("Arity of " + command.name() + " must not be 0");
        }
        String key = normalize(command.name());
        if (commands.putIfAbsent(key, command) != null) {
            throw new IllegalArgumentException("Command already registered: " + key);
        }
        return this;
    }

    public Optional<Command> lookup(String name) {
        return Optional.ofNullable(commands.get(normalize(name)));
    }

    public int size() {
        return commands.size();
    }

    private static String normalize(String name) {
        return name.toUpperCase(Locale.ROOT);
    }
}
