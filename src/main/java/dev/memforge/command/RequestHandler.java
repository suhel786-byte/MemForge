package dev.memforge.command;

import dev.memforge.protocol.RespValue;

/** Turns one decoded request into one reply. */
@FunctionalInterface
public interface RequestHandler {

    /**
     * @param session state of the connection the request came from
     * @param request a complete value decoded from the client
     * @return the reply to send back, never null
     */
    RespValue handle(ClientSession session, RespValue request);
}
