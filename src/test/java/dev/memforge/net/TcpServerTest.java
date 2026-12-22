package dev.memforge.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class TcpServerTest {

    private TcpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new TcpServer(0); // port 0: the OS picks a free port
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket("localhost", server.port());
        socket.setSoTimeout(5000); // a failing test should not hang forever
        return socket;
    }

    private static byte[] readExactly(InputStream in, int count) throws IOException {
        byte[] result = in.readNBytes(count);
        assertEquals(count, result.length, "connection closed before all bytes arrived");
        return result;
    }

    @Test
    void echoesBytesBack() throws IOException {
        try (Socket socket = connect()) {
            byte[] message = "hello memforge".getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(message);
            out.flush();

            assertArrayEquals(message, readExactly(socket.getInputStream(), message.length));
        }
    }

    @Test
    void echoesMultipleMessagesOnOneConnection() throws IOException {
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            for (String text : List.of("one", "two", "three")) {
                byte[] message = text.getBytes(StandardCharsets.UTF_8);
                out.write(message);
                out.flush();
                assertArrayEquals(message, readExactly(in, message.length));
            }
        }
    }

    @Test
    void echoesBinaryData() throws IOException {
        try (Socket socket = connect()) {
            byte[] message = new byte[256];
            for (int i = 0; i < message.length; i++) {
                message[i] = (byte) i; // every possible byte value
            }
            socket.getOutputStream().write(message);
            socket.getOutputStream().flush();

            assertArrayEquals(message, readExactly(socket.getInputStream(), message.length));
        }
    }

    @Test
    void servesManyClientsConcurrently() throws Exception {
        int clientCount = 50;
        try (ExecutorService pool = Executors.newFixedThreadPool(clientCount)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < clientCount; i++) {
                int id = i;
                results.add(pool.submit(() -> {
                    try (Socket socket = connect()) {
                        byte[] message = ("client-" + id).getBytes(StandardCharsets.UTF_8);
                        socket.getOutputStream().write(message);
                        socket.getOutputStream().flush();
                        return java.util.Arrays.equals(
                                message, readExactly(socket.getInputStream(), message.length));
                    }
                }));
            }
            for (Future<Boolean> result : results) {
                assertTrue(result.get(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void survivesClientDisconnectAndKeepsServing() throws IOException {
        // A client that connects and leaves immediately must not break the server.
        connect().close();

        try (Socket socket = connect()) {
            byte[] message = "still alive".getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(message);
            socket.getOutputStream().flush();
            assertArrayEquals(message, readExactly(socket.getInputStream(), message.length));
        }
    }

    @Test
    void closingServerDisconnectsClients() throws IOException {
        Socket socket = connect();
        server.close();

        // After shutdown the client sees end-of-stream (-1) or a reset, never a hang.
        try {
            assertEquals(-1, socket.getInputStream().read());
        } catch (IOException expected) {
            // A connection reset is also an acceptable way to be disconnected.
        } finally {
            socket.close();
        }
    }
}
