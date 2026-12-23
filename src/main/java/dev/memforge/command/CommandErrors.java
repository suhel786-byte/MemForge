package dev.memforge.command;

import dev.memforge.protocol.RespValue.ErrorMessage;
import java.util.Locale;

/** Builds the standard error replies, so the wording lives in one place. */
public final class CommandErrors {

    private static final int MAX_ECHOED_NAME_LENGTH = 64;

    private CommandErrors() {}

    public static ErrorMessage wrongArity(String commandName) {
        return new ErrorMessage(
                "ERR wrong number of arguments for '" + commandName.toLowerCase(Locale.ROOT) + "' command");
    }

    public static ErrorMessage unknownCommand(String rawName) {
        return new ErrorMessage("ERR unknown command '" + printable(rawName) + "'");
    }

    public static ErrorMessage invalidRequestShape() {
        return new ErrorMessage("ERR Protocol error: expected a non-empty array of bulk strings");
    }

    /**
     * Makes client-supplied text safe to put in an error line. A bulk string may contain CR and LF,
     * and an error reply must not, or the client could inject extra protocol lines.
     */
    static String printable(String text) {
        String cleaned = text.replace('\r', ' ').replace('\n', ' ');
        return cleaned.length() <= MAX_ECHOED_NAME_LENGTH
                ? cleaned
                : cleaned.substring(0, MAX_ECHOED_NAME_LENGTH) + "...";
    }
}
