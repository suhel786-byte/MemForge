package dev.memforge.command;

import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import dev.memforge.protocol.RespValue.ErrorMessage;
import dev.memforge.protocol.RespValue.SimpleString;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Temporary handler for milestone M2: supports only {@code PING} and {@code ECHO}.
 * Milestone M3 replaces it with the command registry and dispatcher.
 */
public final class PingEchoHandler implements RequestHandler {

    private static final int MAX_ECHOED_NAME_LENGTH = 64;

    @Override
    public RespValue handle(RespValue request) {
        if (!(request instanceof ArrayValue array) || array.elements().isEmpty()) {
            return error("ERR Protocol error: expected a non-empty array of bulk strings");
        }
        List<BulkString> args = new ArrayList<>(array.elements().size());
        for (RespValue element : array.elements()) {
            if (!(element instanceof BulkString bulk)) {
                return error("ERR Protocol error: expected a non-empty array of bulk strings");
            }
            args.add(bulk);
        }

        String name = args.get(0).asString().toUpperCase(Locale.ROOT);
        return switch (name) {
            case "PING" -> switch (args.size()) {
                case 1 -> new SimpleString("PONG");
                case 2 -> args.get(1);
                default -> wrongArity("ping");
            };
            case "ECHO" -> args.size() == 2 ? args.get(1) : wrongArity("echo");
            default -> error("ERR unknown command '" + printable(args.get(0).asString()) + "'");
        };
    }

    private static RespValue wrongArity(String command) {
        return error("ERR wrong number of arguments for '" + command + "' command");
    }

    private static RespValue error(String message) {
        return new ErrorMessage(message);
    }

    /**
     * Makes client-supplied text safe to put in an error line. A bulk string may contain CR and LF,
     * and an error reply must not, or the client could inject extra protocol lines.
     */
    private static String printable(String text) {
        String cleaned = text.replace('\r', ' ').replace('\n', ' ');
        return cleaned.length() <= MAX_ECHOED_NAME_LENGTH
                ? cleaned
                : cleaned.substring(0, MAX_ECHOED_NAME_LENGTH) + "...";
    }
}
