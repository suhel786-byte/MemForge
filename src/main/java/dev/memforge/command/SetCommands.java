package dev.memforge.command;

import static dev.memforge.command.AbstractCommand.bytes;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.SetValue;
import java.util.List;

/** SADD, SREM, SISMEMBER, SMEMBERS, SCARD. */
final class SetCommands {

    private final Database database;

    SetCommands(Database database) {
        this.database = database;
    }

    void registerWith(CommandRegistry registry) {
        registry.register(new SimpleCommand("SADD", -3, true, (s, a) -> add(a)));
        registry.register(new SimpleCommand("SREM", -3, true, (s, a) -> remove(a)));
        registry.register(new SimpleCommand("SISMEMBER", 3, (s, a) -> isMember(a)));
        registry.register(new SimpleCommand("SMEMBERS", 2, (s, a) -> members(a)));
        registry.register(new SimpleCommand("SCARD", 2, (s, a) -> cardinality(a)));
    }

    /** {@code SADD key member [member ...]}: replies with the number of members that were new. */
    private RespValue add(List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        SetValue set = database.get(key, SetValue.class);
        boolean created = set == null;
        if (created) {
            set = new SetValue();
        }
        long added = 0;
        for (int i = 1; i < args.size(); i++) {
            if (set.add(bytes(args.get(i)))) {
                added++;
            }
        }
        if (created) {
            database.put(key, set);
        }
        return Replies.integer(added);
    }

    private RespValue remove(List<BulkString> args) {
        Bytes key = bytes(args.get(0));
        SetValue set = database.get(key, SetValue.class);
        if (set == null) {
            return Replies.integer(0);
        }
        long removed = 0;
        for (int i = 1; i < args.size(); i++) {
            if (set.remove(bytes(args.get(i)))) {
                removed++;
            }
        }
        if (set.isEmpty()) {
            database.remove(key);
        }
        return Replies.integer(removed);
    }

    private RespValue isMember(List<BulkString> args) {
        SetValue set = database.get(bytes(args.get(0)), SetValue.class);
        return Replies.integer(set != null && set.contains(bytes(args.get(1))) ? 1 : 0);
    }

    private RespValue members(List<BulkString> args) {
        SetValue set = database.get(bytes(args.get(0)), SetValue.class);
        return Replies.bulkArray(set == null ? List.of() : set.members());
    }

    private RespValue cardinality(List<BulkString> args) {
        SetValue set = database.get(bytes(args.get(0)), SetValue.class);
        return Replies.integer(set == null ? 0 : set.size());
    }
}
