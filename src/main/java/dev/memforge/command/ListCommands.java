package dev.memforge.command;

import static dev.memforge.command.AbstractCommand.bytes;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.Null;
import dev.memforge.store.Bytes;
import dev.memforge.store.Database;
import dev.memforge.store.ListValue;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/** LPUSH, RPUSH, LPOP, RPOP, LLEN, LRANGE. */
final class ListCommands {

    private final Database database;

    ListCommands(Database database) {
        this.database = database;
    }

    void registerWith(CommandRegistry registry) {
        registry.register(new SimpleCommand("LPUSH", -3, true, (s, a) -> push(a, true)));
        registry.register(new SimpleCommand("RPUSH", -3, true, (s, a) -> push(a, false)));
        registry.register(new SimpleCommand("LPOP", -2, true, (s, a) -> pop("LPOP", a, true)));
        registry.register(new SimpleCommand("RPOP", -2, true, (s, a) -> pop("RPOP", a, false)));
        registry.register(new SimpleCommand("LLEN", 2, (s, a) -> length(a)));
        registry.register(new SimpleCommand("LRANGE", 4, (s, a) -> range(a)));
    }

    /** {@code LPUSH key element [element ...]}: elements are pushed one by one, so LPUSH k a b gives [b, a]. */
    private RespValue push(List<BulkString> args, boolean atHead) {
        Bytes key = bytes(args.get(0));
        ListValue list = database.get(key, ListValue.class);
        boolean created = list == null;
        if (created) {
            list = new ListValue();
        }
        for (int i = 1; i < args.size(); i++) {
            Bytes element = bytes(args.get(i));
            if (atHead) {
                list.addFirst(element);
            } else {
                list.addLast(element);
            }
        }
        if (created) {
            database.put(key, list);
        }
        return Replies.integer(list.size());
    }

    /**
     * {@code LPOP key [count]}. Without a count: one element, or null. With a count: an array of up
     * to that many elements, or null if the key does not exist.
     */
    private RespValue pop(String name, List<BulkString> args, boolean fromHead) {
        if (args.size() > 2) {
            return CommandErrors.wrongArity(name);
        }
        boolean hasCount = args.size() == 2;
        long count = 1;
        if (hasCount) {
            OptionalLong parsed = IntegerText.parse(bytes(args.get(1)));
            if (parsed.isEmpty()) {
                return CommandErrors.notAnInteger();
            }
            if (parsed.getAsLong() < 0) {
                return CommandErrors.mustBePositive();
            }
            count = parsed.getAsLong();
        }

        Bytes key = bytes(args.get(0));
        ListValue list = database.get(key, ListValue.class);
        if (list == null) {
            return Null.INSTANCE;
        }

        List<Bytes> popped = new ArrayList<>();
        for (long i = 0; i < count && !list.isEmpty(); i++) {
            popped.add(fromHead ? list.removeFirst() : list.removeLast());
        }
        if (list.isEmpty()) {
            database.remove(key); // Redis never keeps an empty collection
        }
        return hasCount ? Replies.bulkArray(popped) : Replies.bulk(popped.get(0));
    }

    private RespValue length(List<BulkString> args) {
        ListValue list = database.get(bytes(args.get(0)), ListValue.class);
        return Replies.integer(list == null ? 0 : list.size());
    }

    private RespValue range(List<BulkString> args) {
        OptionalLong start = IntegerText.parse(bytes(args.get(1)));
        OptionalLong stop = IntegerText.parse(bytes(args.get(2)));
        if (start.isEmpty() || stop.isEmpty()) {
            return CommandErrors.notAnInteger();
        }
        ListValue list = database.get(bytes(args.get(0)), ListValue.class);
        if (list == null) {
            return Replies.bulkArray(List.of());
        }
        return Replies.bulkArray(list.range(start.getAsLong(), stop.getAsLong()));
    }
}
