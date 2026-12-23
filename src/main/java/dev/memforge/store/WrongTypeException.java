package dev.memforge.store;

/**
 * A key holds a different type than the command needs. The dispatcher turns this into a
 * {@code WRONGTYPE} error reply. It carries no stack trace because it is an ordinary client error.
 */
public final class WrongTypeException extends RuntimeException {

    public WrongTypeException() {
        super("Operation against a key holding the wrong kind of value", null, false, false);
    }
}
