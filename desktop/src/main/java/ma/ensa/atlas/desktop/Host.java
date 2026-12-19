package ma.ensa.atlas.desktop;

import ma.ensa.atlas.*;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import javax.net.ssl.*;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.*;

public final class Host implements Closeable {
    private final SSLServerSocket listener;
    public final Invite invite;
    private SSLSocket pending;

    public static List<InetAddress> interfaces() throws SocketException {
        List<InetAddress> choices = new ArrayList<>();
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!nic.isUp() || nic.isLoopback()) continue;
            for (InetAddress ip : Collections.list(nic.getInetAddresses()))
                if (ip instanceof Inet4Address && !ip.isLoopbackAddress()) choices.add(ip);
        }
        choices.sort(Comparator.comparing((InetAddress ip) -> !ip.isSiteLocalAddress())
                .thenComparing(InetAddress::getHostAddress));
        return choices;
    }
    public Host(InetAddress address) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = gen.generateKeyPair();
        X500Name subject = new X500Name("CN=AtlasLink local session");
        long now = System.currentTimeMillis();
        var builder = new JcaX509v3CertificateBuilder(subject, new BigInteger(120, new SecureRandom()).setBit(0),
                new Date(now - 300_000), new Date(now + 86_400_000), subject, pair.getPublic());
        X509Certificate cert = new JcaX509CertificateConverter().getCertificate(builder.build(
                new JcaContentSignerBuilder("SHA256withECDSA").build(pair.getPrivate())));
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        char[] password = new char[0];
        store.setKeyEntry("session", pair.getPrivate(), password, new X509Certificate[]{cert});
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(store, password);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(km.getKeyManagers(), null, null);
        listener = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 4, address);
        listener.setSoTimeout(500);
        listener.setEnabledProtocols(new String[]{"TLSv1.3"});
        invite = Invite.create(address, listener.getLocalPort(), Pairing.digest(cert));
    }
    public Channel await() throws IOException {
        while (!invite.expired()) {
            SSLSocket socket;
            try { socket = (SSLSocket)listener.accept(); }
            catch (SocketTimeoutException ex) { continue; }
            try {
                synchronized (this) {
                    if (listener.isClosed()) throw new IOException("Session closed.");
                    pending = socket;
                }
                return Pairing.accept(socket, invite);
            } catch (IOException ex) {
                socket.close();
                if (listener.isClosed()) throw ex;
            } finally {
                synchronized (this) { pending = null; }
            }
        }
        throw new IOException("Invitation expired. Create a new one.");
    }
    @Override public synchronized void close() throws IOException {
        listener.close();
        if (pending != null) pending.close();
    }
}
