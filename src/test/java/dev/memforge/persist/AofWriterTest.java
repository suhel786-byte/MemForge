package dev.memforge.persist;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.protocol.RespDecoder;
import dev.memforge.protocol.RespProtocolException;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(20)
class AofWriterTest {

    /** An in-memory log file that counts syncs and can fail or write only a few bytes at a time. */
    private static final class FakeLogFile implements AofWriter.LogFile {
        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        final AtomicInteger forces = new AtomicInteger();
        final AtomicInteger writeCalls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        volatile int maxBytesPerWrite = Integer.MAX_VALUE;
        volatile IOException failWrite;
        volatile IOException failForce;

        @Override
        public int write(ByteBuffer bytes) throws IOException {
            writeCalls.incrementAndGet();
            if (failWrite != null) {
                throw failWrite;
            }
            int count = Math.min(bytes.remaining(), maxBytesPerWrite);
            byte[] chunk = new byte[count];
            bytes.get(chunk);
            written.writeBytes(chunk);
            return count;
        }

        @Override
        public void force() throws IOException {
            if (failForce != null) {
                throw failForce;
            }
            forces.incrementAndGet();
        }

        @Override
        public void close() {
            closes.incrementAndGet();
        }

        String text() {
            return written.toString(StandardCharsets.ISO_8859_1);
        }
    }

    private static List<BulkString> words(String... parts) {
        List<BulkString> result = new ArrayList<>();
        for (String part : parts) {
            result.add(BulkString.of(part));
        }
        return result;
    }

    private static List<List<BulkString>> one(String... parts) {
        return List.of(words(parts));
    }

    // ---- format ----

    @Test
    void writesEachCommandAsARespArray() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        writer.append(one("SET", "k", "v"));
        assertEquals("*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$1\r\nv\r\n", file.text());
        writer.close();
    }

    @Test
    void severalCommandsInOneAppendKeepTheirOrder() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        writer.append(List.of(words("SET", "k", "v"), words("PEXPIREAT", "k", "123")));
        assertEquals(
                "*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$1\r\nv\r\n"
                        + "*3\r\n$9\r\nPEXPIREAT\r\n$1\r\nk\r\n$3\r\n123\r\n",
                file.text());
        writer.close();
    }

    @Test
    void binaryArgumentsAreWrittenIntact() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        BulkString binary = new BulkString(new byte[] {0, '\r', '\n', (byte) 0xFF});
        writer.append(List.of(List.of(BulkString.of("SET"), binary, binary)));
        byte[] expectedTail = {'$', '4', '\r', '\n', 0, '\r', '\n', (byte) 0xFF, '\r', '\n'};
        byte[] all = file.written.toByteArray();
        byte[] lastArgument = java.util.Arrays.copyOfRange(all, all.length - expectedTail.length, all.length);
        assertArrayEquals(expectedTail, lastArgument);
        writer.close();
    }

    @Test
    void aWriteThatAcceptsOnlyAFewBytesIsRepeatedUntilComplete() throws IOException {
        FakeLogFile file = new FakeLogFile();
        file.maxBytesPerWrite = 3;
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        writer.append(one("SET", "key", "value"));
        assertEquals("*3\r\n$3\r\nSET\r\n$3\r\nkey\r\n$5\r\nvalue\r\n", file.text());
        assertTrue(file.writeCalls.get() > 3);
        writer.close();
    }

    // ---- fsync policies ----

    @Test
    void alwaysForcesBeforeEveryAppendReturns() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.ALWAYS, 1000);
        writer.append(one("SET", "a", "1"));
        assertEquals(1, file.forces.get());
        writer.append(one("SET", "b", "2"));
        assertEquals(2, file.forces.get());
        writer.close();
    }

    @Test
    void noneNeverForcesWhileRunningButForcesOnClose() throws Exception {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 10);
        writer.append(one("SET", "a", "1"));
        Thread.sleep(100);
        assertEquals(0, file.forces.get());
        writer.close();
        assertEquals(1, file.forces.get());
    }

    @Test
    void everysecDoesNotForceInsideAppend() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.EVERYSEC, 60_000); // timer never fires here
        writer.append(one("SET", "a", "1"));
        assertEquals(0, file.forces.get());
        writer.close();
        assertEquals(1, file.forces.get());
    }

    @Test
    void everysecForcesInTheBackgroundOnlyWhenThereAreNewWrites() throws Exception {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.EVERYSEC, 20);
        writer.append(one("SET", "a", "1"));
        waitFor(() -> file.forces.get() == 1);

        Thread.sleep(200); // many intervals pass without writes
        assertEquals(1, file.forces.get());

        writer.append(one("SET", "b", "2"));
        waitFor(() -> file.forces.get() == 2);
        writer.close();
    }

    // ---- failures ----

    @Test
    void aFailedWriteIsReportedAndStaysFailed() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        writer.append(one("SET", "a", "1"));
        assertFalse(writer.isFailed());

        file.failWrite = new IOException("disk full");
        assertThrows(IOException.class, () -> writer.append(one("SET", "b", "2")));
        assertTrue(writer.isFailed());

        file.failWrite = null; // even if the disk recovers, the file may end in half a record
        int writeCallsBefore = file.writeCalls.get();
        assertThrows(IOException.class, () -> writer.append(one("SET", "c", "3")));
        assertEquals(writeCallsBefore, file.writeCalls.get(), "a failed log must not be written again");
        writer.close();
        assertEquals(1, file.closes.get());
        assertEquals(0, file.forces.get(), "a failed log is closed without a sync");
    }

    @Test
    void aFailedForceUnderAlwaysFailsTheAppend() {
        FakeLogFile file = new FakeLogFile();
        file.failForce = new IOException("sync failed");
        AofWriter writer = new AofWriter(file, FsyncPolicy.ALWAYS, 1000);
        assertThrows(IOException.class, () -> writer.append(one("SET", "a", "1")));
        assertTrue(writer.isFailed());
    }

    @Test
    void aFailedBackgroundForceFailsLaterAppends() throws Exception {
        FakeLogFile file = new FakeLogFile();
        file.failForce = new IOException("sync failed");
        AofWriter writer = new AofWriter(file, FsyncPolicy.EVERYSEC, 20);
        writer.append(one("SET", "a", "1")); // succeeds: nothing has been forced yet
        waitFor(writer::isFailed);
        assertThrows(IOException.class, () -> writer.append(one("SET", "b", "2")));
    }

    // ---- lifecycle ----

    @Test
    void closeIsIdempotentAndAppendAfterCloseFails() throws IOException {
        FakeLogFile file = new FakeLogFile();
        AofWriter writer = new AofWriter(file, FsyncPolicy.NO, 1000);
        writer.close();
        writer.close();
        assertEquals(1, file.closes.get());
        assertThrows(IOException.class, () -> writer.append(one("SET", "a", "1")));
    }

    // ---- real file ----

    @Test
    void writesToARealFileAndAppendsAcrossReopens(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("appendonly.aof");
        try (AofWriter writer = AofWriter.open(path, FsyncPolicy.ALWAYS)) {
            writer.append(one("SET", "a", "1"));
            writer.append(List.of(words("SET", "b", "2"), words("PEXPIREAT", "b", "99")));
        }
        try (AofWriter writer = AofWriter.open(path, FsyncPolicy.EVERYSEC)) {
            writer.append(one("DEL", "a")); // appended after the existing content, not over it
        }

        assertEquals(
                List.of("SET a 1", "SET b 2", "PEXPIREAT b 99", "DEL a"),
                readCommands(path));
    }

    @Test
    void policyParsing() {
        assertEquals(FsyncPolicy.ALWAYS, FsyncPolicy.parse("always"));
        assertEquals(FsyncPolicy.EVERYSEC, FsyncPolicy.parse("EverySec"));
        assertEquals(FsyncPolicy.NO, FsyncPolicy.parse("NO"));
        assertThrows(IllegalArgumentException.class, () -> FsyncPolicy.parse("sometimes"));
    }

    // ---- helpers ----

    private static List<String> readCommands(Path path) throws IOException, RespProtocolException {
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(path));
        RespDecoder decoder = new RespDecoder();
        List<String> result = new ArrayList<>();
        RespValue value;
        while ((value = decoder.decode(buffer)) != null) {
            List<String> parts = new ArrayList<>();
            for (RespValue element : ((ArrayValue) value).elements()) {
                parts.add(((BulkString) element).asString());
            }
            result.add(String.join(" ", parts));
        }
        assertEquals(0, buffer.remaining(), "the file must end on a complete record");
        return result;
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached in time");
            }
            Thread.sleep(5);
        }
    }
}
