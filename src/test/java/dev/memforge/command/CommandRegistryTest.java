package dev.memforge.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.store.Database;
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
        CommandRegistry registry = CommandRegistry.withDefaultCommands(new Database());
        String[] names = {
            "PING", "ECHO", "COMMAND", "QUIT", "SET", "GET", "DEL", "EXISTS", "INCR", "DECR",
            "APPEND", "STRLEN", "KEYS", "DBSIZE", "FLUSHALL", "TYPE",
            "LPUSH", "RPUSH", "LPOP", "RPOP", "LLEN", "LRANGE",
            "HSET", "HGET", "HDEL", "HGETALL", "HLEN", "HEXISTS",
            "SADD", "SREM", "SISMEMBER", "SMEMBERS", "SCARD",
            "EXPIRE", "PEXPIRE", "PEXPIREAT", "TTL", "PTTL", "PERSIST"
        };
        for (String name : names) {
            assertTrue(registry.lookup(name).isPresent(), name);
        }
        assertEquals(names.length, registry.size());
    }
}
