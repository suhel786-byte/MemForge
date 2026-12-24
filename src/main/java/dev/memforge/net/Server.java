package dev.memforge.net;

import java.io.IOException;

/** A network server that speaks RESP. Implementations differ in how they handle many connections. */
public interface Server extends AutoCloseable {

    /** Binds the port and starts serving in the background. */
    void start() throws IOException;

    /** The port actually bound. Differs from the requested port when 0 was requested. */
    int port();

    /** Stops accepting, disconnects all clients, and stops the server's threads. */
    @Override
    void close();
}
