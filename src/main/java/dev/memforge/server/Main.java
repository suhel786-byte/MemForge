package dev.memforge.server;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandRegistry;
import dev.memforge.net.TcpServer;
import java.io.IOException;

/** Entry point. Usage: {@code java -cp target/classes dev.memforge.server.Main [port]} */
public final class Main {

    private static final int DEFAULT_PORT = 6380;

    private Main() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;

        TcpServer server = new TcpServer(port, new CommandDispatcher(CommandRegistry.withDefaultCommands()));
        server.start();
        System.out.println("MemForge listening on port " + server.port());

        // Runs when the JVM is stopped (Ctrl+C), so connections are closed cleanly.
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));

        Thread.currentThread().join(); // keep the main thread alive
    }
}
