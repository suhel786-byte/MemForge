package dev.memforge.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A minimal TCP server (milestone M1).
 *
 * <p>It listens on a port, accepts clients, and echoes back every byte it receives.
 * Each client is served by its own virtual thread using blocking I/O.
 * Later milestones replace the echo with RESP decoding and command execution.
 */
public final class TcpServer implements AutoCloseable {

    private final int requestedPort;
    private final ExecutorService clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
    // Every connected client, so shutdown can close them all.
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();

    private volatile ServerSocket serverSocket;
    private Thread acceptThread;

    /** @param port port to listen on, or 0 to let the OS pick a free port (useful in tests) */
    public TcpServer(int port) {
        this.requestedPort = port;
    }

    /** Binds the port and starts accepting clients in the background. */
    public synchronized void start() throws IOException {
        if (serverSocket != null) {
            throw new IllegalStateException("Server already started");
        }
        serverSocket = new ServerSocket(requestedPort);
        acceptThread = Thread.ofPlatform().name("memforge-accept").start(this::acceptLoop);
    }

    /** The port actually bound. Differs from the requested port when 0 was requested. */
    public int port() {
        ServerSocket s = serverSocket;
        if (s == null) {
            throw new IllegalStateException("Server not started");
        }
        return s.getLocalPort();
    }

    private void acceptLoop() {
        ServerSocket server = serverSocket;
        while (!server.isClosed()) {
            try {
                Socket client = server.accept(); // blocks until a client connects
                clients.add(client);
                clientExecutor.submit(() -> handleClient(client));
            } catch (IOException e) {
                // accept() throws when the server socket is closed during shutdown.
                if (!server.isClosed()) {
                    System.err.println("Accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket client) {
        try (client) { // closes the socket when this block ends, however it ends
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            // read() blocks until data arrives and returns -1 when the client closes its end.
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                out.flush();
            }
        } catch (IOException e) {
            // Client reset the connection or we are shutting down. Nothing to recover.
        } finally {
            clients.remove(client);
        }
    }

    /** Stops accepting, closes all client connections, and stops client threads. */
    @Override
    public synchronized void close() {
        ServerSocket server = serverSocket;
        if (server == null) {
            return;
        }
        try {
            server.close(); // makes accept() throw, which ends the accept loop
        } catch (IOException ignored) {
            // Nothing useful to do.
        }
        // Wait for the accept loop to stop first, so no new client can appear
        // after we start closing the existing ones.
        try {
            acceptThread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Socket client : clients) {
            try {
                client.close(); // makes blocked read() calls throw, which ends handlers
            } catch (IOException ignored) {
                // Nothing useful to do.
            }
        }
        clientExecutor.close(); // waits for client handlers to finish
    }
}
