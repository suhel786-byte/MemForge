package dev.memforge.net;

import dev.memforge.command.ClientSession;
import dev.memforge.command.RequestHandler;
import dev.memforge.protocol.RespDecoder;
import dev.memforge.protocol.RespEncoder;
import dev.memforge.protocol.RespProtocolException;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ErrorMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * A single-threaded event-loop server, the model real Redis uses.
 *
 * <p>One thread, {@code memforge-event-loop}, does everything: it asks a {@link Selector} which
 * connections are ready, accepts clients, reads and decodes requests, runs the {@link RequestHandler}
 * <i>inline</i>, and writes replies. It never blocks on one client. Because that thread is the only
 * one that touches the data, no locks and no separate command thread are needed. The handler passed
 * in must therefore be the dispatcher itself, not a {@code CommandExecutor}.
 *
 * <p>Work from other threads, such as the expiry sweeper, is queued with {@link #execute} and runs
 * on the loop thread between rounds of network events.
 *
 * <p>Output that the socket cannot take yet stays queued per connection. When more than
 * {@link #OUTPUT_HIGH_WATER} bytes are waiting, the server stops reading from that client until it
 * catches up, so a client that never reads cannot make the server run out of memory.
 */
public final class NioServer implements Server, Executor {

    private static final int INITIAL_BUFFER_SIZE = 8 * 1024;
    /** Largest amount of unprocessed request data held per connection. */
    static final int MAX_BUFFER_SIZE = 64 * 1024 * 1024;
    /** Stop reading from a client while this many reply bytes are waiting to be sent. */
    static final int OUTPUT_HIGH_WATER = 1024 * 1024;

    /** Everything the loop needs to know about one client. Used only on the loop thread. */
    private static final class Connection {
        final SocketChannel channel;
        final SelectionKey key;
        final ClientSession session = new ClientSession();
        final RespDecoder decoder = new RespDecoder();
        final Deque<ByteBuffer> output = new ArrayDeque<>();
        /** Unprocessed request bytes. Always in "fill" mode between events. */
        ByteBuffer input = ByteBuffer.allocate(INITIAL_BUFFER_SIZE);
        long pendingOutputBytes;
        /** Once set: send what is queued, read nothing more, then close. */
        boolean closeAfterWrite;

        Connection(SocketChannel channel, SelectionKey key) {
            this.channel = channel;
            this.key = key;
        }
    }

    private final int requestedPort;
    private final RequestHandler handler;
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();

    private volatile Selector selector;
    private volatile ServerSocketChannel serverChannel;
    private volatile boolean closing;
    private Thread loopThread;

    /**
     * @param port port to listen on, or 0 to let the OS pick a free port
     * @param handler runs on the loop thread, so it must not block
     */
    public NioServer(int port, RequestHandler handler) {
        this.requestedPort = port;
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    @Override
    public synchronized void start() throws IOException {
        if (loopThread != null) {
            throw new IllegalStateException("Server already started");
        }
        Selector newSelector = Selector.open();
        ServerSocketChannel newChannel = null;
        try {
            newChannel = ServerSocketChannel.open();
            newChannel.configureBlocking(false);
            newChannel.bind(new InetSocketAddress(requestedPort));
            newChannel.register(newSelector, SelectionKey.OP_ACCEPT);
        } catch (IOException | RuntimeException e) {
            closeQuietly(newChannel);
            closeQuietly(newSelector);
            throw e;
        }
        selector = newSelector;
        serverChannel = newChannel;
        loopThread = Thread.ofPlatform().name("memforge-event-loop").start(this::runLoop);
    }

    @Override
    public int port() {
        ServerSocketChannel channel = serverChannel;
        if (channel == null) {
            throw new IllegalStateException("Server not started");
        }
        return channel.socket().getLocalPort();
    }

    /**
     * Queues a task to run on the loop thread and returns immediately. Tasks run in order, between
     * rounds of network events. Tasks still queued when the server closes are dropped.
     *
     * @throws RejectedExecutionException if the server is not running
     */
    @Override
    public void execute(Runnable task) {
        Objects.requireNonNull(task, "task");
        Selector current = selector;
        if (current == null || closing) {
            throw new RejectedExecutionException("Server is not running");
        }
        tasks.add(task);
        try {
            current.wakeup(); // interrupts select() so the task runs promptly
        } catch (ClosedSelectorException e) {
            throw new RejectedExecutionException("Server is closed", e);
        }
    }

    // ---- the loop ----

    private void runLoop() {
        try {
            while (!closing) {
                selector.select(); // sleeps until a connection is ready or wakeup() is called
                runQueuedTasks();
                Iterator<SelectionKey> ready = selector.selectedKeys().iterator();
                while (ready.hasNext()) {
                    SelectionKey key = ready.next();
                    ready.remove();
                    handleEvent(key);
                }
            }
        } catch (IOException | ClosedSelectorException e) {
            if (!closing) {
                System.err.println("Event loop failed: " + e);
            }
        } finally {
            shutDownLoop();
        }
    }

    private void runQueuedTasks() {
        Runnable task;
        while ((task = tasks.poll()) != null) {
            try {
                task.run();
            } catch (RuntimeException e) {
                System.err.println("Queued task failed: " + e);
            }
        }
    }

    private void handleEvent(SelectionKey key) {
        try {
            if (!key.isValid()) {
                return;
            }
            if (key.isAcceptable()) {
                acceptClients();
                return;
            }
            Connection connection = (Connection) key.attachment();
            if (key.isReadable()) {
                onReadable(connection);
            }
            if (key.isValid() && key.isWritable()) {
                flush(connection);
            }
        } catch (IOException | CancelledKeyException e) {
            closeConnection(key); // reset by the client, or already closed
        } catch (RuntimeException e) {
            // A bug must not take down the loop and with it every other client.
            System.err.println("Closing connection after unexpected error: " + e);
            closeConnection(key);
        }
    }

    private void acceptClients() throws IOException {
        SocketChannel channel;
        while ((channel = serverChannel.accept()) != null) {
            try {
                channel.configureBlocking(false);
                channel.setOption(StandardSocketOptions.TCP_NODELAY, true);
                SelectionKey key = channel.register(selector, SelectionKey.OP_READ);
                key.attach(new Connection(channel, key));
            } catch (IOException | RuntimeException e) {
                closeQuietly(channel);
            }
        }
    }

    // ---- reading and executing ----

    private void onReadable(Connection c) throws IOException {
        if (!c.input.hasRemaining()) {
            // Full and still no complete request in it: a large request. Make room.
            if (c.input.capacity() >= MAX_BUFFER_SIZE) {
                queueReply(c, new ErrorMessage("ERR Protocol error: request too large"));
                c.closeAfterWrite = true;
                flush(c);
                return;
            }
            c.input = grow(c.input);
        }

        int read = c.channel.read(c.input);
        if (read < 0) {
            // The client closed its sending side. Replies still waiting are sent first.
            c.closeAfterWrite = true;
            flush(c);
            return;
        }
        if (read == 0) {
            return;
        }
        processInput(c);
        flush(c);
    }

    /** Executes every complete request in the input buffer and queues the replies. */
    private void processInput(Connection c) throws IOException {
        ByteArrayOutputStream replies = new ByteArrayOutputStream();
        c.input.flip(); // "drain" mode: [position, limit) is the data to decode
        try {
            while (!c.closeAfterWrite) {
                RespValue request = c.decoder.decode(c.input);
                if (request == null) {
                    break; // incomplete: wait for more bytes
                }
                RespEncoder.encode(execute(c.session, request), replies);
                if (c.session.isCloseRequested()) {
                    c.closeAfterWrite = true; // QUIT: ignore anything pipelined after it
                }
            }
        } catch (RespProtocolException e) {
            // Framing is broken, so we cannot tell where the next request starts. Reply and close.
            RespEncoder.encode(new ErrorMessage("ERR Protocol error: " + e.getMessage()), replies);
            c.closeAfterWrite = true;
        }
        c.input.compact(); // keep the unprocessed tail (a partial request), back to "fill" mode
        if (c.input.position() == 0 && c.input.capacity() > INITIAL_BUFFER_SIZE) {
            c.input = ByteBuffer.allocate(INITIAL_BUFFER_SIZE); // do not keep a big buffer when idle
        }
        queue(c, replies.toByteArray());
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

    private static ByteBuffer grow(ByteBuffer full) {
        int newCapacity = (int) Math.min((long) full.capacity() * 2, MAX_BUFFER_SIZE);
        ByteBuffer bigger = ByteBuffer.allocate(newCapacity);
        full.flip();
        bigger.put(full);
        return bigger;
    }

    // ---- writing ----

    private void queueReply(Connection c, RespValue reply) {
        queue(c, RespEncoder.encode(reply));
    }

    private void queue(Connection c, byte[] bytes) {
        if (bytes.length > 0) {
            c.output.add(ByteBuffer.wrap(bytes));
            c.pendingOutputBytes += bytes.length;
        }
    }

    /**
     * Writes as much queued output as the socket accepts, then sets the events to wait for.
     * Closes the connection once everything is sent if a close was requested.
     */
    private void flush(Connection c) throws IOException {
        while (!c.output.isEmpty()) {
            ByteBuffer head = c.output.peekFirst();
            c.pendingOutputBytes -= c.channel.write(head);
            if (head.hasRemaining()) {
                break; // the socket buffer is full: continue when it becomes writable
            }
            c.output.pollFirst();
        }
        if (c.output.isEmpty() && c.closeAfterWrite) {
            closeConnection(c.key);
            return;
        }
        updateInterest(c);
    }

    /**
     * Chooses which events to wait for. Reading stops while a close is pending or too much output is
     * waiting (backpressure). Writing is only awaited while there is output left.
     */
    private void updateInterest(Connection c) {
        if (!c.key.isValid()) {
            return;
        }
        int events = 0;
        if (!c.closeAfterWrite && c.pendingOutputBytes < OUTPUT_HIGH_WATER) {
            events |= SelectionKey.OP_READ;
        }
        if (!c.output.isEmpty()) {
            events |= SelectionKey.OP_WRITE;
        }
        c.key.interestOps(events);
    }

    // ---- closing ----

    private void closeConnection(SelectionKey key) {
        key.cancel();
        closeQuietly(key.channel());
        if (key.attachment() instanceof Connection c) {
            c.output.clear();
            c.pendingOutputBytes = 0;
        }
    }

    private void shutDownLoop() {
        Selector current = selector;
        try {
            for (SelectionKey key : current.keys()) {
                closeQuietly(key.channel()); // the listening channel and every client
            }
        } catch (ClosedSelectorException ignored) {
            // Already closed.
        }
        closeQuietly(current);
        tasks.clear();
    }

    /** Stops the loop and waits for it to finish. Clients are disconnected. */
    @Override
    public synchronized void close() {
        if (loopThread == null || closing) {
            return;
        }
        closing = true;
        selector.wakeup();
        try {
            loopThread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Nothing useful to do.
        }
    }
}
