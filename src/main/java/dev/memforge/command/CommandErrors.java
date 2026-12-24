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

    /** A write command was refused because the log is already broken. Nothing was changed. */
    public static ErrorMessage persistenceDisabled() {
        return new ErrorMessage("MISCONF Errors writing to the AOF file, write commands are disabled");
    }

    /** The log write failed after the command ran, so the change exists only in memory. */
    public static ErrorMessage notPersisted() {
        return new ErrorMessage(
                "MISCONF Errors writing to the AOF file, the command was applied in memory but not saved");
    }

    public static ErrorMessage invalidExpireTime(String commandName) {
        return new ErrorMessage(
                "ERR invalid expire time in '" + commandName.toLowerCase(Locale.ROOT) + "' command");
    }

    public static ErrorMessage wrongType() {
        return new ErrorMessage("WRONGTYPE Operation against a key holding the wrong kind of value");
    }

    public static ErrorMessage mustBePositive() {
        return new ErrorMessage("ERR value is out of range, must be positive");
    }

    public static ErrorMessage syntaxError() {
        return new ErrorMessage("ERR syntax error");
    }

    public static ErrorMessage notAnInteger() {
        return new ErrorMessage("ERR value is not an integer or out of range");
    }

    public static ErrorMessage overflow() {
        return new ErrorMessage("ERR increment or decrement would overflow");
    }

    public static ErrorMessage stringTooLarge() {
        return new ErrorMessage("ERR string exceeds maximum allowed size (512MB)");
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
