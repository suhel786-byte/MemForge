package dev.memforge.persist;

import dev.memforge.command.WriteLog;
import dev.memforge.protocol.RespEncoder;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The append-only file: every successful write is appended in RESP form, exactly as a client would
 * send it, so replaying the file through the normal dispatcher rebuilds the data.
 *
 * <p>{@link #append} must be called from one thread at a time. Both servers run commands on a
 * single thread, so the order in the file equals the order of execution.
 *
 * <p><b>Failure is sticky.</b> After one failed write or sync the writer refuses all further
 * appends. A failed write may have left half a record at the end of the file, and appending after
 * it would corrupt the log. Recovery is a restart.
 */
public final class AofWriter implements WriteLog, AutoCloseable {

    /** The file operations the writer needs. A seam so tests can inject failures and count syncs. */
    interface LogFile {
        /** May write fewer bytes than remain in the buffer, like {@code FileChannel.write}. */
        int write(ByteBuffer bytes) throws IOException;

        /** Forces written bytes to the storage device. */
        void force() throws IOException;

        void close() throws IOException;
    }

    private static final long SYNC_INTERVAL_MILLIS = 1000;

    private final LogFile file;
    private final FsyncPolicy policy;
    private final AtomicBoolean unsynced = new AtomicBoolean();
    private final ScheduledExecutorService syncTimer;
    private volatile IOException failure;
    private boolean closed;

    /** Opens the file for appending, creating it if needed. */
    public static AofWriter open(Path path, FsyncPolicy policy) throws IOException {
        FileChannel channel = FileChannel.open(
                path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        return new AofWriter(new LogFile() {
            @Override
            public int write(ByteBuffer bytes) throws IOException {
                return channel.write(bytes);
            }

            @Override
            public void force() throws IOException {
                channel.force(false); // data and file size, but not timestamps
            }

            @Override
            public void close() throws IOException {
                channel.close();
            }
        }, policy, SYNC_INTERVAL_MILLIS);
    }

    AofWriter(LogFile file, FsyncPolicy policy, long syncIntervalMillis) {
        this.file = Objects.requireNonNull(file);
        this.policy = Objects.requireNonNull(policy);
        if (policy == FsyncPolicy.EVERYSEC) {
            syncTimer = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("memforge-aof-sync").daemon(true).factory());
            syncTimer.scheduleWithFixedDelay(
                    this::syncIfNeeded, syncIntervalMillis, syncIntervalMillis, TimeUnit.MILLISECONDS);
        } else {
            syncTimer = null;
        }
    }

    @Override
    public boolean isFailed() {
        return failure != null;
    }

    @Override
    public synchronized void append(List<List<BulkString>> commands) throws IOException {
        if (closed) {
            throw new IOException("AOF is closed");
        }
        if (failure != null) {
            throw new IOException("AOF is in a failed state", failure);
        }
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        for (List<BulkString> words : commands) {
            RespEncoder.encode(new ArrayValue(new ArrayList<RespValue>(words)), encoded);
        }
        try {
            ByteBuffer bytes = ByteBuffer.wrap(encoded.toByteArray());
            while (bytes.hasRemaining()) {
                file.write(bytes);
            }
            unsynced.set(true);
            if (policy == FsyncPolicy.ALWAYS) {
                file.force();
                unsynced.set(false);
            }
        } catch (IOException e) {
            failure = e;
            throw e;
        }
    }

    /** Runs on the sync timer thread under {@link FsyncPolicy#EVERYSEC}. */
    private void syncIfNeeded() {
        if (failure == null && unsynced.getAndSet(false)) {
            try {
                file.force();
            } catch (IOException e) {
                failure = e; // later writes are refused, as with a failed write
            }
        }
    }

    /** Forces everything to disk and closes the file. Safe to call more than once. */
    @Override
    public synchronized void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        if (syncTimer != null) {
            syncTimer.shutdownNow();
        }
        try {
            if (failure == null) {
                file.force(); // even under NO: a clean shutdown should not lose data
            }
        } finally {
            file.close();
        }
    }
}
