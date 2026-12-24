package dev.memforge.command;

import dev.memforge.store.Database;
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
    public static CommandRegistry withDefaultCommands(Database database) {
        CommandRegistry registry = new CommandRegistry()
                .register(new PingCommand())
                .register(new EchoCommand())
                .register(new CommandCommand())
                .register(new QuitCommand())
                .register(new SetCommand(database))
                .register(new GetCommand(database))
                .register(new DelCommand(database))
                .register(new ExistsCommand(database))
                .register(IncrementCommand.incr(database))
                .register(IncrementCommand.decr(database))
                .register(new AppendCommand(database))
                .register(new StrlenCommand(database))
                .register(new KeysCommand(database))
                .register(new DbsizeCommand(database))
                .register(new FlushallCommand(database))
                .register(new TypeCommand(database));
        new ListCommands(database).registerWith(registry);
        new HashCommands(database).registerWith(registry);
        new SetCommands(database).registerWith(registry);
        new ExpireCommands(database).registerWith(registry);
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

    /** The names of all registered commands, upper-case. */
    public java.util.Set<String> names() {
        return java.util.Collections.unmodifiableSet(commands.keySet());
    }

    public int size() {
        return commands.size();
    }

    private static String normalize(String name) {
        return name.toUpperCase(Locale.ROOT);
    }
}
