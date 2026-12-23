package dev.memforge.command;

import dev.memforge.protocol.RespValue;

/** Turns one decoded request into one reply. */
@FunctionalInterface
public interface RequestHandler {

    /**
     * @param request a complete value decoded from the client
     * @return the reply to send back, never null
     */
    RespValue handle(RespValue request);
}
