package dev.memforge.server;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandExecutor;
import dev.memforge.command.CommandRegistry;
import dev.memforge.net.TcpServer;
import dev.memforge.store.Database;
import java.io.IOException;

/** Entry point. Usage: {@code java -cp target/classes dev.memforge.server.Main [port]} */
public final class Main {

    private static final int DEFAULT_PORT = 6380;

    private Main() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;

        Database database = new Database(); // only ever touched by the command thread
        CommandDispatcher dispatcher = new CommandDispatcher(CommandRegistry.withDefaultCommands(database));
        CommandExecutor executor = new CommandExecutor(dispatcher);
        TcpServer server = new TcpServer(port, executor);
        ExpirySweeper sweeper = new ExpirySweeper(executor, database, 100, 1000);
        server.start();
        sweeper.start();
        System.out.println("MemForge listening on port " + server.port());

        // Runs when the JVM is stopped (Ctrl+C), so connections are closed cleanly.
        // Stop accepting and disconnect clients first, then the sweeper, then the command thread.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
            sweeper.close();
            executor.close();
        }));

        Thread.currentThread().join(); // keep the main thread alive
    }
}
