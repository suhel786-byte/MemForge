package dev.memforge.server;

import dev.memforge.persist.FsyncPolicy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Command-line settings.
 *
 * @param aofPath the append-only file, or null if persistence is off
 */
public record ServerOptions(int port, String mode, Path aofPath, FsyncPolicy fsync) {

    public static final int DEFAULT_PORT = 6380;
    public static final String USAGE = """
            Usage: Main [port] [blocking|nio] [--aof <file>] [--appendfsync always|everysec|no]
              port           default 6380
              blocking|nio   server model, default blocking
              --aof          append every write to this file (off by default)
              --appendfsync  when to force the file to disk, default everysec (needs --aof)""";

    /** @throws IllegalArgumentException with a message for the user if the arguments are invalid */
    public static ServerOptions parse(String[] args) {
        List<String> positional = new ArrayList<>();
        Path aofPath = null;
        FsyncPolicy fsync = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aof" -> aofPath = Path.of(valueAfter(args, i++));
                case "--appendfsync" -> fsync = FsyncPolicy.parse(valueAfter(args, i++));
                default -> {
                    if (args[i].startsWith("--")) {
                        throw new IllegalArgumentException("Unknown option " + args[i]);
                    }
                    positional.add(args[i]);
                }
            }
        }
        if (positional.size() > 2) {
            throw new IllegalArgumentException("Too many arguments: " + positional);
        }
        if (fsync != null && aofPath == null) {
            throw new IllegalArgumentException("--appendfsync needs --aof");
        }

        int port = DEFAULT_PORT;
        if (!positional.isEmpty()) {
            try {
                port = Integer.parseInt(positional.get(0));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid port '" + positional.get(0) + "'");
            }
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("Port out of range: " + port);
            }
        }
        String mode = positional.size() > 1 ? positional.get(1) : "blocking";
        if (!mode.equals("blocking") && !mode.equals("nio")) {
            throw new IllegalArgumentException("Unknown mode '" + mode + "'. Use blocking or nio.");
        }
        return new ServerOptions(port, mode, aofPath, fsync == null ? FsyncPolicy.EVERYSEC : fsync);
    }

    private static String valueAfter(String[] args, int optionIndex) {
        if (optionIndex + 1 >= args.length) {
            throw new IllegalArgumentException(args[optionIndex] + " needs a value");
        }
        return args[optionIndex + 1];
    }
}
