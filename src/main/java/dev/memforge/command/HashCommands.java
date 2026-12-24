package dev.memforge.command;

import static dev.memforge.command.AbstractCommand.bytes;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.HashValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** HSET, HGET, HDEL, HGETALL, HLEN, HEXISTS. */
final class HashCommands {

    private final Database database;

    HashCommands(Database database) {
        this.database = database;
    }

    void registerWith(CommandRegistry registry) {
        registry.register(new SimpleCommand("HSET", -4, true, (s, a) -> set(a)));
        registry.register(new SimpleCommand("HGET", 3, (s, a) -> get(a)));
        registry.register(new SimpleCommand("HDEL", -3, true, (s, a) -> delete(a)));
        registry.register(new SimpleCommand("HGETALL", 2, (s, a) -> getAll(a)));
        registry.register(new SimpleCommand("HLEN", 2, (s, a) -> length(a)));
        registry.register(new SimpleCommand("HEXISTS", 3, (s, a) -> exists(a)));
    }

    /** {@code HSET key field value [field value ...]}: replies with the number of new fields. */
    private RespValue set(List<BulkString> args) {
        if ((args.size() - 1) % 2 != 0) {
            return CommandErrors.wrongArity("hset"); // a field without a value
        }
        Bytes key = bytes(args.get(0));
        HashValue hash = database.get(key, HashValue.class);
        boolean created = hash == null;
        if (created) {
            hash = new HashValue();
        }
        long added = 0;
        for (int i = 1; i < args.size(); i += 2) {
            if (hash.put(bytes(args.get(i)), bytes(args.get(i + 1)))) {
                added++;
            }
        }
        if (created) {
            database.put(key, hash);
        }
        return Replies.integer(added);
    }

    private RespValue get(List<BulkString> args) {
        HashValue hash = database.get(bytes(args.get(0)), HashValue.class);
        return hash == null ? Replies.bulkOrNull(null) : Replies.bulkOrNull(hash.get(bytes(args.get(1))));
    }

    private RespValue delete(List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        HashValue hash = database.get(key, HashValue.class);
        if (hash == null) {
            return Replies.integer(0);
        }
        long removed = 0;
        for (int i = 1; i < args.size(); i++) {
            if (hash.remove(bytes(args.get(i)))) {
                removed++;
            }
        }
        if (hash.isEmpty()) {
            database.remove(key);
        }
        return Replies.integer(removed);
    }

    /** A flat array: field1, value1, field2, value2, ... in insertion order. */
    private RespValue getAll(List<BulkString> args) {
        HashValue hash = database.get(bytes(args.get(0)), HashValue.class);
        if (hash == null) {
            return Replies.bulkArray(List.of());
        }
        List<Bytes> flat = new ArrayList<>(hash.size() * 2);
        for (Map.Entry<Bytes, Bytes> entry : hash.asMap().entrySet()) {
            flat.add(entry.getKey());
            flat.add(entry.getValue());
        }
        return Replies.bulkArray(flat);
    }

    private RespValue length(List<BulkString> args) {
        HashValue hash = database.get(bytes(args.get(0)), HashValue.class);
        return Replies.integer(hash == null ? 0 : hash.size());
    }

    private RespValue exists(List<BulkString> args) {
        HashValue hash = database.get(bytes(args.get(0)), HashValue.class);
        return Replies.integer(hash != null && hash.containsField(bytes(args.get(1))) ? 1 : 0);
    }
}
