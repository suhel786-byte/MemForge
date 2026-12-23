package dev.memforge.protocol;

/** Thrown when incoming bytes violate the RESP protocol. The connection cannot be resynchronized. */
public final class RespProtocolException extends Exception {

    public RespProtocolException(String message) {
        super(message);
    }
}
