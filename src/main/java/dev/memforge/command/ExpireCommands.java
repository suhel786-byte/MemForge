package dev.memforge.command;

import static dev.memforge.command.AbstractCommand.bytes;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import java.util.List;
import java.util.OptionalLong;

/** EXPIRE, PEXPIRE, TTL, PTTL, PERSIST. */
final class ExpireCommands {

    private final Database database;

    ExpireCommands(Database database) {
        this.database = database;
    }

    void registerWith(CommandRegistry registry) {
        registry.register(new SimpleCommand("EXPIRE", 3, (s, a) -> expire("EXPIRE", 1000, a)));
        registry.register(new SimpleCommand("PEXPIRE", 3, (s, a) -> expire("PEXPIRE", 1, a)));
        registry.register(new SimpleCommand("TTL", 2, (s, a) -> ttl(true, a)));
        registry.register(new SimpleCommand("PTTL", 2, (s, a) -> ttl(false, a)));
        registry.register(new SimpleCommand("PERSIST", 2, (s, a) -> persist(a)));
    }

    /** {@code amount * unitMillis}, or empty on overflow. */
    static OptionalLong toMillis(long amount, long unitMillis) {
        try {
            return OptionalLong.of(Math.multiplyExact(amount, unitMillis));
        } catch (ArithmeticException e) {
            return OptionalLong.empty();
        }
    }

    /** {@code now + ttlMillis}, or empty on overflow. */
    static OptionalLong deadline(long now, long ttlMillis) {
        try {
            return OptionalLong.of(Math.addExact(now, ttlMillis));
        } catch (ArithmeticException e) {
            return OptionalLong.empty();
        }
    }

    /**
     * {@code EXPIRE key seconds}: replies 1 if the key exists, else 0. A time of zero or less
     * deletes the key immediately.
     */
    private RespValue expire(String name, long unitMillis, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        OptionalLong amount = IntegerText.parse(bytes(args.get(1)));
        if (amount.isEmpty()) {
            return CommandErrors.notAnInteger();
        }

        if (amount.getAsLong() <= 0) {
            return Replies.integer(database.remove(key) ? 1 : 0);
        }
        OptionalLong ttl = toMillis(amount.getAsLong(), unitMillis);
        OptionalLong deadline = ttl.isEmpty() ? ttl : deadline(database.now(), ttl.getAsLong());
        if (deadline.isEmpty()) {
            return CommandErrors.invalidExpireTime(name);
        }
        return Replies.integer(database.setExpiry(key, deadline.getAsLong()) ? 1 : 0);
    }

    /**
     * {@code TTL key}: seconds left (rounded to nearest), -1 if the key has no expiry, -2 if it
     * does not exist. {@code PTTL} gives milliseconds.
     */
    private RespValue ttl(boolean seconds, List<BulkString> args) {
        long remaining = database.remainingMillis(bytes(args.get(0)));
        if (remaining < 0) {
            return Replies.integer(remaining); // -1 or -2
        }
        return Replies.integer(seconds ? (remaining + 500) / 1000 : remaining);
    }

    /** {@code PERSIST key}: removes the expiry. Replies 1 if there was one, else 0. */
    private RespValue persist(List<BulkString> args) {
        return Replies.integer(database.clearExpiry(bytes(args.get(0))) ? 1 : 0);
    }
}
