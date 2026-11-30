package com.jdogo.context.store.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Lightweight, zero-dependency Redis RESP2 client adapter communicating over TCP sockets.
 * Supports transparent reconnection and auto-fallback.
 */
public class SocketRedisAdapter implements RedisContextStore.RedisClientAdapter, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SocketRedisAdapter.class);

    private final String host;
    private final int port;
    private final int timeoutMs;
    private final String password;
    private Socket socket;
    private BufferedInputStream in;
    private BufferedOutputStream out;

    public SocketRedisAdapter(String host, int port) {
        this(host, port, 3000);
    }

    public SocketRedisAdapter(String host, int port, int timeoutMs) {
        this(host, port, timeoutMs, null);
    }

    /**
     * @param password sent with AUTH on every (re)connection; null or empty for a server without a password
     */
    public SocketRedisAdapter(String host, int port, int timeoutMs, String password) {
        this.host = host;
        this.port = port;
        this.timeoutMs = timeoutMs;
        this.password = password == null || password.isEmpty() ? null : password;
        connect();
    }

    private synchronized void connect() {
        closeQuietly();
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            socket.setTcpNoDelay(true);
            in = new BufferedInputStream(socket.getInputStream());
            out = new BufferedOutputStream(socket.getOutputStream());
            if (password != null) {
                writeCommand("AUTH", password);
                readResponse();
            }
        } catch (IOException e) {
            closeQuietly();
            throw new RuntimeException("Failed to connect to Redis at " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    public static boolean isAvailable(String host, int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            OutputStream o = s.getOutputStream();
            InputStream i = s.getInputStream();
            o.write("*1\r\n$4\r\nPING\r\n".getBytes(StandardCharsets.UTF_8));
            o.flush();
            byte[] buf = new byte[7];
            int read = i.read(buf);
            return read >= 5 && new String(buf, 0, read, StandardCharsets.UTF_8).contains("PONG");
        } catch (Exception e) {
            return false;
        }
    }

    private synchronized void ensureConnected() {
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            connect();
        }
    }

    private void writeCommand(String... args) throws IOException {
        out.write(('*' + String.valueOf(args.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            out.write(('$' + String.valueOf(bytes.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.flush();
    }

    private String readLine() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\r') {
                int next = in.read();
                if (next == '\n') break;
                baos.write(c);
                if (next != -1) baos.write(next);
            } else {
                baos.write(c);
            }
        }
        return baos.toString(StandardCharsets.UTF_8);
    }

    private Object readResponse() throws IOException {
        int prefix = in.read();
        if (prefix == -1) {
            throw new EOFException("Connection closed by Redis");
        }
        switch (prefix) {
            case '+': // Simple string
                return readLine();
            case '-': // Error
                String errMsg = readLine();
                throw new IOException("Redis error: " + errMsg);
            case ':': // Integer
                return Long.parseLong(readLine().trim());
            case '$': // Bulk string
                int length = Integer.parseInt(readLine().trim());
                if (length == -1) return null;
                byte[] data = new byte[length];
                int read = 0;
                while (read < length) {
                    int n = in.read(data, read, length - read);
                    if (n == -1) throw new EOFException("Unexpected EOF reading bulk string");
                    read += n;
                }
                // consume \r\n
                in.read();
                in.read();
                return new String(data, StandardCharsets.UTF_8);
            case '*': // Array
                int count = Integer.parseInt(readLine().trim());
                if (count == -1) return null;
                List<Object> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(readResponse());
                }
                return list;
            default:
                throw new IOException("Unknown Redis response prefix: " + (char) prefix);
        }
    }

    private synchronized Object execute(String... args) {
        try {
            ensureConnected();
            writeCommand(args);
            return readResponse();
        } catch (IOException e) {
            // Reconnect and retry once
            log.warn("Redis operation failed, attempting reconnection: {}", e.getMessage());
            try {
                connect();
                writeCommand(args);
                return readResponse();
            } catch (IOException retryEx) {
                throw new RuntimeException("Redis command failed after retry: " + retryEx.getMessage(), retryEx);
            }
        }
    }

    @Override
    public void set(String key, String value) {
        execute("SET", key, value);
    }

    @Override
    public String get(String key) {
        Object res = execute("GET", key);
        return res != null ? res.toString() : null;
    }

    @Override
    public long del(String key) {
        Object res = execute("DEL", key);
        return res instanceof Number n ? n.longValue() : 0L;
    }

    @Override
    public void expire(String key, long seconds) {
        execute("EXPIRE", key, String.valueOf(seconds));
    }

    @Override
    public void sadd(String key, String member) {
        execute("SADD", key, member);
    }

    @Override
    public void srem(String key, String member) {
        execute("SREM", key, member);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> smembers(String key) {
        Object res = execute("SMEMBERS", key);
        if (res instanceof List<?> list) {
            Set<String> set = new HashSet<>();
            for (Object item : list) {
                if (item != null) set.add(item.toString());
            }
            return set;
        }
        return Collections.emptySet();
    }

    @Override
    public void flushAll() {
        execute("FLUSHALL");
    }

    /** SCAN for keys under {@code prefix} and delete them in batches; never blocks Redis like KEYS would. */
    @Override
    public void deleteByPrefix(String prefix) {
        String pattern = prefix.replaceAll("([*?\\[\\]\\\\])", "\\\\$1") + "*";
        String cursor = "0";
        do {
            Object res = execute("SCAN", cursor, "MATCH", pattern, "COUNT", "500");
            if (!(res instanceof List<?> reply) || reply.size() != 2) {
                throw new IllegalStateException("Unexpected SCAN reply: " + res);
            }
            cursor = String.valueOf(reply.get(0));
            if (reply.get(1) instanceof List<?> keys && !keys.isEmpty()) {
                String[] cmd = new String[keys.size() + 1];
                cmd[0] = "DEL";
                for (int i = 0; i < keys.size(); i++) cmd[i + 1] = String.valueOf(keys.get(i));
                execute(cmd);
            }
        } while (!"0".equals(cursor));
    }

    @Override
    public synchronized void close() {
        closeQuietly();
    }

    private void closeQuietly() {
        try {
            if (in != null) in.close();
            if (out != null) out.close();
            if (socket != null && !socket.isClosed()) socket.close();
        } catch (IOException ignored) {}
    }
}
