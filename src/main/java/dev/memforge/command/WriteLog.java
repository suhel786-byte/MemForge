package dev.memforge.command;

import dev.memforge.protocol.RespValue.BulkString;
import java.io.IOException;
import java.util.List;

/** Where the dispatcher records the effect of successful write commands (the append-only file). */
public interface WriteLog {

    /** A log that records nothing. Used when persistence is off. */
    WriteLog NONE = new WriteLog() {
        @Override
        public boolean isFailed() {
            return false;
        }

        @Override
        public void append(List<List<BulkString>> commands) {}
    };

    /** True once the log could not be written. Write commands are then refused. */
    boolean isFailed();

    /**
     * Records commands, in order, as one unit. The commands are what a restart must replay to
     * reproduce the effect of one client request.
     *
     * @throws IOException if the log could not be written
     */
    void append(List<List<BulkString>> commands) throws IOException;
}
