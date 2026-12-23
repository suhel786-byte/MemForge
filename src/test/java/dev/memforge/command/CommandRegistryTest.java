package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CommandRegistryTest {

    @Test
    void lookupIgnoresCase() {
        CommandRegistry registry = new CommandRegistry();
        Command ping = new PingCommand();
        registry.register(ping);

        assertSame(ping, registry.lookup("PING").orElseThrow());
        assertSame(ping, registry.lookup("ping").orElseThrow());
        assertSame(ping, registry.lookup("PiNg").orElseThrow());
    }

    @Test
    void unknownNameIsEmpty() {
        assertTrue(new CommandRegistry().lookup("NOPE").isEmpty());
    }

    @Test
    void duplicateNamesAreRejectedEvenWithDifferentCase() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(new PingCommand());
        assertThrows(IllegalArgumentException.class, () -> registry.register(new PingCommand()));
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(new StubCommand("ping", 1, (s, a) -> null)));
    }

    @Test
    void zeroArityIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new CommandRegistry().register(new StubCommand("BAD", 0, (s, a) -> null)));
    }

    @Test
    void defaultCommandsAreRegistered() {
        CommandRegistry registry = CommandRegistry.withDefaultCommands();
        for (String name : new String[] {"PING", "ECHO", "COMMAND", "QUIT"}) {
            assertTrue(registry.lookup(name).isPresent(), name);
        }
        assertEquals(4, registry.size());
    }
}
