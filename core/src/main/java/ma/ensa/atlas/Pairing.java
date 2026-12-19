package ma.ensa.atlas;

import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.function.Consumer;

public final class Pairing {
    static final int VERSION = 0x414C4B32;
    private static final int TIMEOUT_MS = 7000;
    private Pairing() {}

    public static byte[] digest(X509Certificate certificate) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
    }
    private static void negotiate(SSLSocket socket) throws IOException {
        socket.setSoTimeout(TIMEOUT_MS);
        socket.setEnabledProtocols(new String[]{"TLSv1.3"});
        socket.startHandshake();
    }
    public static Channel join(Invite invite, Consumer<Closeable> track)
            throws IOException, GeneralSecurityException {
        X509TrustManager pinned = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Client certificate unsupported.");
            }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing host identity.");
                chain[0].checkValidity();
                try {
                    if (!invite.matchesCertificate(digest(chain[0])))
                        throw new CertificateException("The host does not match the invitation.");
                } catch (GeneralSecurityException ex) { throw new CertificateException("Unverified host.", ex); }
            }
        };
        SSLContext tls = SSLContext.getInstance("TLSv1.3");
        tls.init(null, new TrustManager[]{pinned}, null);
        SSLSocket socket = (SSLSocket)tls.getSocketFactory().createSocket();
        try {
            track.accept(socket);
            socket.connect(new InetSocketAddress(invite.address, invite.port), TIMEOUT_MS);
            negotiate(socket);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            out.writeInt(VERSION); out.write(invite.token()); out.flush();
            if (in.readUnsignedByte() != 1) throw new IOException("Invitation expired or already used.");
            byte[] toPhone = new byte[32], toHost = new byte[32];
            in.readFully(toPhone); in.readFully(toHost);
            socket.setSoTimeout(0);
            return channel(socket, in, out, toHost, toPhone);
        } catch (IOException | RuntimeException ex) { socket.close(); throw ex; }
    }
    public static Channel accept(SSLSocket socket, Invite invite) throws IOException {
        try {
            negotiate(socket);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            if (in.readInt() != VERSION) throw new IOException("Unsupported protocol.");
            byte[] token = new byte[32]; in.readFully(token);
            if (!invite.consume(token)) {
                out.writeByte(0); out.flush(); throw new IOException("Invitation refused.");
            }
            SecureRandom random = new SecureRandom();
            byte[] toPhone = new byte[32], toHost = new byte[32];
            random.nextBytes(toPhone); random.nextBytes(toHost);
            out.writeByte(1); out.write(toPhone); out.write(toHost); out.flush();
            socket.setSoTimeout(0);
            return channel(socket, in, out, toPhone, toHost);
        } catch (IOException | RuntimeException ex) { socket.close(); throw ex; }
    }
    private static Channel channel(SSLSocket socket, DataInputStream in, DataOutputStream out,
                                   byte[] write, byte[] read) {
        Channel result = new Channel(socket, in, out, write, read);
        Arrays.fill(write, (byte)0); Arrays.fill(read, (byte)0);
        return result;
    }
}
