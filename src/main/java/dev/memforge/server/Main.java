package dev.memforge.server;

import dev.memforge.command.CommandDispatcher;
import dev.memforge.command.CommandExecutor;
import dev.memforge.command.CommandRegistry;
import dev.memforge.command.WriteLog;
import dev.memforge.net.NioServer;
import dev.memforge.net.Server;
import dev.memforge.net.TcpServer;
import dev.memforge.persist.AofWriter;
import dev.memforge.store.Database;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.Executor;

/**
 * Entry point. See {@link ServerOptions#USAGE} for the arguments.
 *
 * <ul>
 *   <li>{@code blocking} (default): one virtual thread per client, commands on one command thread.
 *   <li>{@code nio}: a single event-loop thread does networking and runs commands.
 * </ul>
 */
public final class Main {

    private Main() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        ServerOptions options;
        try {
            options = ServerOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println(ServerOptions.USAGE);
            System.exit(2);
            return;
        }

        AofWriter aof = null;
        if (options.aofPath() != null) {
            // Loading an existing log is not implemented yet (milestone M9). Appending to a log
            // whose history this run never loaded would make the file disagree with the data.
            if (Files.exists(options.aofPath()) && Files.size(options.aofPath()) > 0) {
                System.err.println("Refusing to start: " + options.aofPath() + " already contains data, "
                        + "and loading it is not implemented yet. Use a new file name.");
                System.exit(2);
                return;
            }
            aof = AofWriter.open(options.aofPath(), options.fsync());
        }
        WriteLog log = aof == null ? WriteLog.NONE : aof;

        Database database = new Database(); // only ever touched by one thread
        CommandDispatcher dispatcher =
                new CommandDispatcher(CommandRegistry.withDefaultCommands(database), log);

        Server server;
        Executor ownerThread; // runs tasks on the thread that owns the database
        CommandExecutor commandExecutor = null;
        if (options.mode().equals("nio")) {
            NioServer nio = new NioServer(options.port(), dispatcher);
            server = nio;
            ownerThread = nio;
        } else {
            commandExecutor = new CommandExecutor(dispatcher);
            server = new TcpServer(options.port(), commandExecutor);
            ownerThread = commandExecutor;
        }

        ExpirySweeper sweeper = new ExpirySweeper(ownerThread, database, 100, 1000);
        server.start();
        sweeper.start();
        System.out.println("MemForge (" + options.mode() + ") listening on port " + server.port()
                + (aof == null ? ", persistence off" : ", AOF " + options.aofPath() + " (" + options.fsync() + ")"));

        // Stop accepting and disconnect clients first, then the sweeper and command thread, and
        // only then close the log, so every command that was executed is in it.
        CommandExecutor executorToClose = commandExecutor;
        AofWriter aofToClose = aof;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
            sweeper.close();
            if (executorToClose != null) {
                executorToClose.close();
            }
            if (aofToClose != null) {
                try {
                    aofToClose.close();
                } catch (IOException e) {
                    System.err.println("Could not close the AOF cleanly: " + e);
                }
            }
        }));

        Thread.currentThread().join(); // keep the main thread alive
    }
}
