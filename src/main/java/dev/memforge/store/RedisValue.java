package dev.memforge.store;

/**
 * A value stored under a key.
 *
 * <p>Commands must handle this type with an exhaustive {@code switch}, not {@code instanceof}.
 * When a new value type is added, the compiler then reports every command that still needs to
 * decide what to do with it (usually: reply {@code WRONGTYPE}).
 */
public sealed interface RedisValue permits StringValue {}
