package dev.marcdown.bubo.core;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

public final class Wire implements Closeable {
    public static final int VERSION = 1, TRANSPORT = 2, PORT = 46980;
    public static final String SERVICE_TYPE = "_bubo._tcp";
    public static final int JSON = 0, VIDEO = 1, AUDIO = 2;
    static final int MAX_JSON = 256 << 10, MAX_SAMPLE = 8 << 20, SAMPLE_HEADER = 9;
    private static final int MAX_BRACKETS = 64;

    public static final class Frame {
        public final int type;
        public final JSONObject json;
        public final boolean key;
        public final long pts;
        public final byte[] data;

        private Frame(int type, JSONObject json, boolean key, long pts, byte[] data) {
            this.type = type;
            this.json = json;
            this.key = key;
            this.pts = pts;
            this.data = data;
        }

        public static Frame json(JSONObject json) { return new Frame(JSON, json, false, 0, null); }

        public static Frame sample(int type, boolean key, long pts, byte[] data) {
            return new Frame(type, null, key, pts, data);
        }

        public String kind() { return type == JSON ? json.optString("t") : ""; }
    }

    private final Closeable connection;
    private final DataInputStream in;
    private final OutputStream out;

    public Wire(InputStream in, OutputStream out, Closeable connection) {
        this.in = new DataInputStream(new BufferedInputStream(in, 64 << 10));
        this.out = out;
        this.connection = connection;
    }

    /** Android's parser recurses into every bracket, so a deeply nested message would overflow the stack. */
    public static JSONObject parse(String text) throws IOException {
        if (text.chars().filter(c -> c == '[' || c == '{').limit(MAX_BRACKETS + 1).count() > MAX_BRACKETS) throw new IOException("Bad message");
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            throw new IOException("Bad message", e);
        }
    }

    public Frame read() throws IOException {
        int size = in.readInt() - 1;
        int type = in.readUnsignedByte();
        if (type == JSON) {
            if (size < 2 || size > MAX_JSON) throw new IOException("Bad message size");
            byte[] text = new byte[size];
            in.readFully(text);
            return Frame.json(parse(new String(text, StandardCharsets.UTF_8)));
        }
        if (type != VIDEO && type != AUDIO || size <= SAMPLE_HEADER || size > MAX_SAMPLE + SAMPLE_HEADER)
            throw new IOException("Bad sample");
        boolean key = (in.readUnsignedByte() & 1) != 0;
        long pts = in.readLong();
        byte[] data = new byte[size - SAMPLE_HEADER];
        in.readFully(data);
        return Frame.sample(type, key, pts, data);
    }

    public synchronized void write(Frame frame) throws IOException {
        boolean json = frame.type == JSON;
        byte[] body = json ? frame.json.toString().getBytes(StandardCharsets.UTF_8) : frame.data;
        int header = json ? 5 : 5 + SAMPLE_HEADER;
        ByteBuffer buffer = ByteBuffer.allocate(header + body.length);
        buffer.putInt(header - 4 + body.length).put((byte) frame.type);
        if (!json) buffer.put((byte) (frame.key ? 1 : 0)).putLong(frame.pts);
        buffer.put(body);
        out.write(buffer.array());
        out.flush();
    }

    public void send(String kind, Object... fields) throws IOException { write(Frame.json(message(kind, fields))); }

    public static JSONObject message(String kind, Object... fields) {
        try {
            JSONObject json = new JSONObject().put("t", kind);
            for (int i = 0; i < fields.length; i += 2) json.put((String) fields[i], fields[i + 1]);
            return json;
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    @Override public void close() {
        try { connection.close(); } catch (IOException ignored) {}
    }
}
