package dev.memforge.testutil;

import dev.memforge.command.WriteLog;
import dev.memforge.protocol.RespValue.BulkString;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A {@link WriteLog} that remembers what it was given and can be told to fail. */
public final class RecordingLog implements WriteLog {

    private final List<List<List<BulkString>>> batches = new CopyOnWriteArrayList<>();
    private volatile boolean failed;
    private volatile boolean failNextAppend;

    /** Makes {@link #isFailed()} return true, as a real log does after a disk error. */
    public void markFailed() {
        failed = true;
    }

    /** The next append throws, and the log is then failed, like a real disk error. */
    public void failOnNextAppend() {
        failNextAppend = true;
    }

    @Override
    public boolean isFailed() {
        return failed;
    }

    @Override
    public void append(List<List<BulkString>> commands) throws IOException {
        if (failNextAppend) {
            failed = true;
            throw new IOException("simulated disk failure");
        }
        batches.add(commands);
    }

    /** One entry per append call. Commands within a call are joined with " ; ". */
    public List<String> logged() {
        List<String> result = new ArrayList<>();
        for (List<List<BulkString>> batch : batches) {
            List<String> commands = new ArrayList<>();
            for (List<BulkString> words : batch) {
                commands.add(words.stream().map(BulkString::asString).reduce((a, b) -> a + " " + b).orElse(""));
            }
            result.add(String.join(" ; ", commands));
        }
        return result;
    }

    /** Every logged command in order, ready to be replayed. */
    public List<List<BulkString>> allCommands() {
        List<List<BulkString>> result = new ArrayList<>();
        batches.forEach(result::addAll);
        return result;
    }
}
