package dev.memforge.net;

import dev.memforge.protocol.RespDecoder;
import dev.memforge.protocol.RespEncoder;
import dev.memforge.protocol.RespValue;
import dev.memforge.protocol.RespValue.ArrayValue;
import dev.memforge.protocol.RespValue.BulkString;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A minimal blocking RESP client for tests. */
final class RespTestClient implements AutoCloseable {

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final RespDecoder decoder = new RespDecoder();
    private byte[] data = new byte[1024];
    private int length;

    RespTestClient(int port) throws IOException {
        socket = new Socket("localhost", port);
        socket.setSoTimeout(5000); // a failing test must not hang
        in = socket.getInputStream();
        out = socket.getOutputStream();
    }

    /** Encodes {@code parts} as an array of bulk strings, the way real clients send commands. */
    static byte[] commandBytes(String... parts) {
        List<RespValue> elements = new ArrayList<>();
        for (String part : parts) {
            elements.add(BulkString.of(part));
        }
        return RespEncoder.encode(new ArrayValue(elements));
    }

    void sendCommand(String... parts) throws IOException {
        sendRaw(commandBytes(parts));
    }

    void sendRaw(byte[] bytes) throws IOException {
        out.write(bytes);
        out.flush();
    }

    /** Sends a command and waits for one reply. */
    RespValue call(String... parts) throws IOException {
        sendCommand(parts);
        return readReply();
    }

    /** Blocks until one complete reply has arrived. */
    RespValue readReply() throws IOException {
        try {
            while (true) {
                ByteBuffer view = ByteBuffer.wrap(data, 0, length);
                RespValue value = decoder.decode(view);
                if (value != null) {
                    int consumed = view.position();
                    System.arraycopy(data, consumed, data, 0, length - consumed);
                    length -= consumed;
                    return value;
                }
                if (length == data.length) {
                    data = Arrays.copyOf(data, data.length * 2);
                }
                int read = in.read(data, length, data.length - length);
                if (read == -1) {
                    throw new EOFException("server closed the connection");
                }
                length += read;
            }
        } catch (dev.memforge.protocol.RespProtocolException e) {
            throw new IOException("server sent invalid RESP: " + e.getMessage(), e);
        }
    }

    /** Tells the server this client will send nothing more, but keeps reading. */
    void shutdownOutput() throws IOException {
        socket.shutdownOutput();
    }

    /** True if the server closes the connection (end of stream or reset). */
    boolean isClosedByServer() throws IOException {
        try {
            return in.read() == -1;
        } catch (SocketException reset) {
            return true;
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
