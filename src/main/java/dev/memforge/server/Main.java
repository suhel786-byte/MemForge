package dev.memforge.server;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandExecutor;
import dev.memforge.command.CommandRegistry;
import dev.memforge.net.NioServer;
import dev.memforge.net.Server;
import dev.memforge.net.TcpServer;
import dev.memforge.store.Database;
import java.io.IOException;
import java.util.concurrent.Executor;

/**
 * Entry point.
 *
 * <p>Usage: {@code java -cp target/classes dev.memforge.server.Main [port] [blocking|nio]}
 * <ul>
 *   <li>{@code blocking} (default): one virtual thread per client, commands on one command thread.
 *   <li>{@code nio}: a single event-loop thread does networking and runs commands.
 * </ul>
 */
public final class Main {

    private static final int DEFAULT_PORT = 6380;

    private Main() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        String mode = args.length > 1 ? args[1] : "blocking";

        Database database = new Database(); // only ever touched by one thread
        CommandDispatcher dispatcher = new CommandDispatcher(CommandRegistry.withDefaultCommands(database));

        Server server;
        Executor ownerThread; // runs tasks on the thread that owns the database
        AutoCloseable extra = () -> {}; // closed after the server
        switch (mode) {
            case "blocking" -> {
                CommandExecutor executor = new CommandExecutor(dispatcher);
                server = new TcpServer(port, executor);
                ownerThread = executor;
                extra = executor;
            }
            case "nio" -> {
                NioServer nio = new NioServer(port, dispatcher);
                server = nio;
                ownerThread = nio;
            }
            default -> {
                System.err.println("Unknown mode '" + mode + "'. Use blocking or nio.");
                System.exit(2);
                return;
            }
        }

        ExpirySweeper sweeper = new ExpirySweeper(ownerThread, database, 100, 1000);
        server.start();
        sweeper.start();
        System.out.println("MemForge (" + mode + ") listening on port " + server.port());

        // Stop accepting and disconnect clients first, then the sweeper, then the command thread.
        AutoCloseable toCloseLast = extra;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
            sweeper.close();
            try {
                toCloseLast.close();
            } catch (Exception e) {
                System.err.println("Shutdown error: " + e);
            }
        }));

        Thread.currentThread().join(); // keep the main thread alive
    }
}
