package dev.memforge.net;

import dev.memforge.command.CommandExecutor;
import dev.memforge.command.RequestHandler;
import java.util.ArrayList;
import java.util.List;

/** The thread-per-client server, with commands on a single command thread (as in Main). */
class BlockingServerIntegrationTest extends ServerIntegrationTest {

    private final List<CommandExecutor> executors = new ArrayList<>();

    @Override
    protected Server createServer(RequestHandler dispatcher) {
        CommandExecutor executor = new CommandExecutor(dispatcher);
        executors.add(executor);
        return new TcpServer(0, executor);
    }

    @Override
    protected void cleanup() {
        executors.forEach(CommandExecutor::close);
    }
}
