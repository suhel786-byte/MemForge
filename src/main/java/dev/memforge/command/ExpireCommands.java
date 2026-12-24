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
        registry.register(new SimpleCommand("EXPIRE", 3, true, (s, a) -> expire(s, "EXPIRE", 1000, a)));
        registry.register(new SimpleCommand("PEXPIRE", 3, true, (s, a) -> expire(s, "PEXPIRE", 1, a)));
        registry.register(new SimpleCommand("PEXPIREAT", 3, true, (s, a) -> expireAt(a)));
        registry.register(new SimpleCommand("TTL", 2, (s, a) -> ttl(true, a)));
        registry.register(new SimpleCommand("PTTL", 2, (s, a) -> ttl(false, a)));
        registry.register(new SimpleCommand("PERSIST", 2, true, (s, a) -> persist(a)));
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

    /** The log form of "this key expires at this time". Absolute, so replay gives the same deadline. */
    static List<BulkString> pexpireat(BulkString key, long deadlineMillis) {
        return List.of(BulkString.of("PEXPIREAT"), key, BulkString.of(Long.toString(deadlineMillis)));
    }

    /**
     * {@code EXPIRE key seconds}: replies 1 if the key exists, else 0. A time of zero or less
     * deletes the key immediately. The log records {@code PEXPIREAT} or {@code DEL}, never the
     * relative time.
     */
    private RespValue expire(ClientSession session, String name, long unitMillis, List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        OptionalLong amount = IntegerText.parse(bytes(args.get(1)));
        if (amount.isEmpty()) {
            return CommandErrors.notAnInteger();
        }

        if (amount.getAsLong() <= 0) {
            boolean removed = database.remove(key);
            if (removed) {
                session.propagateAs(List.of(List.of(BulkString.of("DEL"), args.get(0))));
            } else {
                session.propagateNothing();
            }
            return Replies.integer(removed ? 1 : 0);
        }
        OptionalLong ttl = toMillis(amount.getAsLong(), unitMillis);
        OptionalLong deadline = ttl.isEmpty() ? ttl : deadline(database.now(), ttl.getAsLong());
        if (deadline.isEmpty()) {
            return CommandErrors.invalidExpireTime(name);
        }
        boolean applied = database.setExpiry(key, deadline.getAsLong());
        if (applied) {
            session.propagateAs(List.of(pexpireat(args.get(0), deadline.getAsLong())));
        } else {
            session.propagateNothing();
        }
        return Replies.integer(applied ? 1 : 0);
    }

    /**
     * {@code PEXPIREAT key unix-time-ms}: the key dies at that absolute time. A time that has already
     * passed deletes the key. Replies 1 if the key existed, else 0.
     */
    private RespValue expireAt(List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        OptionalLong deadline = IntegerText.parse(bytes(args.get(1)));
        if (deadline.isEmpty()) {
            return CommandErrors.notAnInteger();
        }
        if (deadline.getAsLong() <= database.now()) {
            return Replies.integer(database.remove(key) ? 1 : 0);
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
