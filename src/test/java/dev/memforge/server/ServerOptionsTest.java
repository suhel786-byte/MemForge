package dev.memforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.memforge.persist.FsyncPolicy;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ServerOptionsTest {

    private static ServerOptions parse(String... args) {
        return ServerOptions.parse(args);
    }

    private static String errorFor(String... args) {
        return assertThrows(IllegalArgumentException.class, () -> ServerOptions.parse(args)).getMessage();
    }

    @Test
    void defaults() {
        ServerOptions options = parse();
        assertEquals(6380, options.port());
        assertEquals("blocking", options.mode());
        assertNull(options.aofPath());
        assertEquals(FsyncPolicy.EVERYSEC, options.fsync());
    }

    @Test
    void portAndMode() {
        assertEquals(7000, parse("7000").port());
        assertEquals(0, parse("0").port());
        ServerOptions options = parse("7001", "nio");
        assertEquals(7001, options.port());
        assertEquals("nio", options.mode());
    }

    @Test
    void aofAndFsync() {
        ServerOptions options = parse("--aof", "data/log.aof", "--appendfsync", "always");
        assertEquals(Path.of("data/log.aof"), options.aofPath());
        assertEquals(FsyncPolicy.ALWAYS, options.fsync());
    }

    @Test
    void optionsMayComeBeforeBetweenAndAfterPositionals() {
        ServerOptions options = parse("--aof", "x.aof", "7002", "--appendfsync", "no", "nio");
        assertEquals(7002, options.port());
        assertEquals("nio", options.mode());
        assertEquals(FsyncPolicy.NO, options.fsync());
    }

    @Test
    void aofAloneUsesTheDefaultFsync() {
        assertEquals(FsyncPolicy.EVERYSEC, parse("--aof", "x.aof").fsync());
    }

    @Test
    void invalidInputGetsAClearMessage() {
        assertTrue(errorFor("abc").contains("Invalid port 'abc'"));
        assertTrue(errorFor("70000").contains("out of range"));
        assertTrue(errorFor("-1").contains("out of range"));
        assertTrue(errorFor("7000", "threads").contains("Unknown mode 'threads'"));
        assertTrue(errorFor("--bogus").contains("Unknown option --bogus"));
        assertTrue(errorFor("--aof").contains("needs a value"));
        assertTrue(errorFor("--appendfsync").contains("needs a value"));
        assertTrue(errorFor("--aof", "x", "--appendfsync", "sometimes").contains("Unknown fsync policy"));
        assertTrue(errorFor("--appendfsync", "always").contains("needs --aof"));
        assertTrue(errorFor("1", "nio", "extra").contains("Too many arguments"));
    }
}
