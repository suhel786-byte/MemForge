package dev.memforge.net;

import dev.memforge.command.ClientSession;
import dev.memforge.command.RequestHandler;
import dev.memforge.protocol.RespDecoder;
import dev.memforge.protocol.RespEncoder;
import dev.memforge.protocol.RespProtocolException;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ErrorMessage;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A TCP server that speaks RESP.
 *
 * <p>It listens on a port and accepts clients. Each client is served by its own virtual thread
 * using blocking I/O. The thread reads bytes, decodes complete RESP values, passes each one to the
 * {@link RequestHandler}, and writes the encoded reply.
 */
public final class TcpServer implements Server {

    private static final int INITIAL_BUFFER_SIZE = 8 * 1024;
    /** Largest amount of unprocessed request data held per connection. */
    static final int MAX_BUFFER_SIZE = 64 * 1024 * 1024;

    private final int requestedPort;
    private final RequestHandler handler;
    private final ExecutorService clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
    // Every connected client, so shutdown can close them all.
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();

    private volatile ServerSocket serverSocket;
    private Thread acceptThread;

    /**
     * @param port port to listen on, or 0 to let the OS pick a free port (useful in tests)
     * @param handler computes the reply for each request
     */
    public TcpServer(int port, RequestHandler handler) {
        this.requestedPort = port;
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    /** Binds the port and starts accepting clients in the background. */
    @Override
    public synchronized void start() throws IOException {
        if (serverSocket != null) {
            throw new IllegalStateException("Server already started");
        }
        serverSocket = new ServerSocket(requestedPort);
        acceptThread = Thread.ofPlatform().name("memforge-accept").start(this::acceptLoop);
    }

    /** The port actually bound. Differs from the requested port when 0 was requested. */
    @Override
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
            client.setTcpNoDelay(true); // send small replies at once (the NIO server does the same)
            serve(client);
        } catch (IOException e) {
            // Client reset the connection or we are shutting down. Nothing to recover.
        } finally {
            clients.remove(client);
        }
    }

    /** Read, decode, execute, reply, repeat. Returns when the connection should be closed. */
    private void serve(Socket client) throws IOException {
        InputStream in = client.getInputStream();
        // Buffered so that replies to pipelined requests leave in one network write.
        OutputStream out = new BufferedOutputStream(client.getOutputStream());
        RespDecoder decoder = new RespDecoder();
        ClientSession session = new ClientSession(); // state of this connection only

        // Always in "fill" mode between loop iterations: [0, position) holds unprocessed bytes.
        ByteBuffer buffer = ByteBuffer.allocate(INITIAL_BUFFER_SIZE);

        while (true) {
            if (!buffer.hasRemaining()) {
                // Full, and still no complete request in it: a large request. Make room.
                if (buffer.capacity() >= MAX_BUFFER_SIZE) {
                    reply(out, new ErrorMessage("ERR Protocol error: request too large"));
                    return;
                }
                buffer = grow(buffer);
            }

            int read = in.read(buffer.array(), buffer.position(), buffer.remaining());
            if (read == -1) {
                return; // client closed its end
            }
            buffer.position(buffer.position() + read);

            buffer.flip(); // switch to "drain" mode: [position, limit) is the data to decode
            boolean keepOpen = processBufferedRequests(buffer, decoder, session, out);
            if (!keepOpen) {
                return;
            }
            buffer.compact(); // keep the unprocessed tail (a partial request) and go back to fill mode

            if (buffer.position() == 0 && buffer.capacity() > INITIAL_BUFFER_SIZE) {
                buffer = ByteBuffer.allocate(INITIAL_BUFFER_SIZE); // do not keep a big buffer when idle
            }
        }
    }

    /**
     * Executes every complete request in the buffer and flushes the replies once.
     *
     * @return false if the connection must be closed, either because the protocol was violated or
     *     because a command (QUIT) asked for it. Requests after a close request are not executed.
     */
    private boolean processBufferedRequests(
            ByteBuffer buffer, RespDecoder decoder, ClientSession session, OutputStream out)
            throws IOException {
        try {
            RespValue request;
            while ((request = decoder.decode(buffer)) != null) {
                RespEncoder.encode(execute(session, request), out);
                if (session.isCloseRequested()) {
                    out.flush();
                    return false;
                }
            }
            out.flush();
            return true;
        } catch (RespProtocolException e) {
            // Framing is broken, so we cannot tell where the next request starts. Reply and close.
            reply(out, new ErrorMessage("ERR Protocol error: " + e.getMessage()));
            return false;
        }
    }

    private RespValue execute(ClientSession session, RespValue request) {
        try {
            return handler.handle(session, request);
        } catch (RuntimeException e) {
            // A bug in a command must not kill the connection or the server.
            System.err.println("Handler failed: " + e);
            return new ErrorMessage("ERR internal error");
        }
    }

    private static void reply(OutputStream out, RespValue value) throws IOException {
        RespEncoder.encode(value, out);
        out.flush();
    }

    private static ByteBuffer grow(ByteBuffer full) {
        int newCapacity = (int) Math.min((long) full.capacity() * 2, MAX_BUFFER_SIZE);
        ByteBuffer bigger = ByteBuffer.allocate(newCapacity);
        full.flip();
        bigger.put(full);
        return bigger;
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
