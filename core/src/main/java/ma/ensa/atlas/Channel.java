package ma.ensa.atlas;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import javax.net.ssl.SSLSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.function.IntConsumer;

/** One reader is permitted. All writers share a single ordered send counter. */
public final class Channel implements Closeable {
    public static final int MAX_TEXT_BYTES = 16_384;
    public static final int MAX_PHOTO_BYTES = 8 * 1024 * 1024;
    public static final int TEXT = 1, ACK = 2, PHOTO = 3;
    private static final int ID_BYTES = 16, TAG_BYTES = 16, OVERHEAD = ID_BYTES + TAG_BYTES;
    private final SSLSocket socket;
    public final String transportProtocol;
    public final String transportCipherSuite;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final SecretKeySpec writeKey, readKey;
    private long nextOut, nextIn;

    Channel(SSLSocket socket, DataInputStream input, DataOutputStream output, byte[] write, byte[] read) {
        this.socket = socket;
        var session = socket.getSession();
        transportProtocol = session.getProtocol();
        transportCipherSuite = session.getCipherSuite();
        this.input = input;
        this.output = output;
        writeKey = new SecretKeySpec(write, "AES");
        readKey = new SecretKeySpec(read, "AES");
    }
    public static final class Message {
        public final int type;
        public final UUID id;
        public final String text;
        public final byte[] photo;

        Message(int type, UUID id, String text, byte[] photo) {
            this.type = type;
            this.id = id;
            this.text = text;
            this.photo = photo;
        }
    }
    static byte[] crypt(int operation, SecretKeySpec key, long seq, int type, byte[] payload)
            throws GeneralSecurityException {
        byte[] nonce = ByteBuffer.allocate(12).putInt(0).putLong(seq).array();
        byte[] header = ByteBuffer.allocate(13).putInt(Pairing.VERSION).put((byte)type).putLong(seq).array();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(operation, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(header);
        return cipher.doFinal(payload);
    }
    public void send(int type, UUID id, String text) throws IOException, GeneralSecurityException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        if (type != TEXT && type != ACK || !validSize(type, body.length))
            throw new IllegalArgumentException("Invalid message size or type.");
        sendRecord(type, id, body, null);
    }

    public void sendPhoto(UUID id, byte[] photo, IntConsumer progress)
            throws IOException, GeneralSecurityException {
        if (!validSize(PHOTO, photo.length) || !PhotoFormat.isSupported(photo))
            throw new IllegalArgumentException("Choose a JPEG or PNG up to 8 MiB.");
        sendRecord(PHOTO, id, photo, progress);
    }

    private synchronized void sendRecord(int type, UUID id, byte[] body, IntConsumer progress)
            throws IOException, GeneralSecurityException {
        if (nextOut == Long.MAX_VALUE) throw new IOException("Start a new session.");
        long seq = nextOut++;
        byte[] payload = ByteBuffer.allocate(ID_BYTES + body.length).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).put(body).array();
        byte[] sealed = crypt(Cipher.ENCRYPT_MODE, writeKey, seq, type, payload);
        output.writeInt(sealed.length);
        output.writeByte(type);
        output.writeLong(seq);
        for (int offset = 0; offset < sealed.length; ) {
            int size = Math.min(256 * 1024, sealed.length - offset);
            output.write(sealed, offset, size);
            offset += size;
            if (progress != null) progress.accept((int) (100L * offset / sealed.length));
        }
        output.flush();
    }

    public Message receive() throws IOException, GeneralSecurityException {
        int length = input.readInt();
        int type = input.readUnsignedByte();
        long seq = input.readLong();
        if (length < OVERHEAD || !validSize(type, length - OVERHEAD) ||
                seq != nextIn || seq == Long.MAX_VALUE)
            throw new IOException("Invalid message header.");
        byte[] sealed = new byte[length];
        input.readFully(sealed);
        byte[] clear = crypt(Cipher.DECRYPT_MODE, readKey, seq, type, sealed);
        ByteBuffer data = ByteBuffer.wrap(clear);
        UUID id = new UUID(data.getLong(), data.getLong());
        String text = "";
        byte[] photo = null;
        if (type == PHOTO) {
            photo = new byte[data.remaining()];
            data.get(photo);
            if (!PhotoFormat.isSupported(photo)) throw new IOException("Unsupported photo format.");
        } else {
            text = StandardCharsets.UTF_8.newDecoder().decode(data).toString();
        }
        nextIn++;
        return new Message(type, id, text, photo);
    }

    private static boolean validSize(int type, int size) {
        return switch (type) {
            case TEXT -> size > 0 && size <= MAX_TEXT_BYTES;
            case ACK -> size == 0;
            case PHOTO -> size > 0 && size <= MAX_PHOTO_BYTES;
            default -> false;
        };
    }

    @Override public void close() throws IOException { socket.close(); }
}
