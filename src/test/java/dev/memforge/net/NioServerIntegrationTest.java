package dev.memforge.net;

import dev.memforge.command.RequestHandler;

/** The event-loop server, running commands inline on the loop thread (as in Main). */
class NioServerIntegrationTest extends ServerIntegrationTest {

    @Override
    protected Server createServer(RequestHandler dispatcher) {
        return new NioServer(0, dispatcher);
    }
}
