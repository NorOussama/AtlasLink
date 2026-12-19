package ma.ensa.atlas;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

public final class Invite {
    public static final int LIFETIME_SECONDS = 120;
    public final InetAddress address;
    public final int port;
    private final byte[] fingerprint;
    private final byte[] token;
    private final long issued = System.nanoTime();
    private boolean consumed;

    private Invite(InetAddress address, int port, byte[] fingerprint, byte[] token) {
        if (!(address instanceof Inet4Address) || port < 1 || port > 65535 ||
                fingerprint.length != 32 || token.length != 32) throw new IllegalArgumentException();
        this.address = address;
        this.port = port;
        this.fingerprint = fingerprint.clone();
        this.token = token.clone();
    }
    public static Invite create(InetAddress ip, int port, byte[] fingerprint) {
        byte[] token = new byte[32];
        new SecureRandom().nextBytes(token);
        return new Invite(ip, port, fingerprint, token);
    }
    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public String link() {
        return "atlaslink://pair/v2/" + address.getHostAddress() + "/" + port + "/" +
                encode(fingerprint) + "/" + encode(token);
    }
    public static Invite parse(String text) {
        try {
            if (text.length() > 240) throw new IllegalArgumentException();
            URI uri = URI.create(text.trim());
            String[] parts = uri.getRawPath().split("/", -1);
            if (!"atlaslink".equals(uri.getScheme()) || !"pair".equals(uri.getRawAuthority()) ||
                    uri.getRawQuery() != null || uri.getRawFragment() != null ||
                    parts.length != 6 || !"v2".equals(parts[1])) throw new IllegalArgumentException();
            String[] numbers = parts[2].split("\\.", -1);
            if (numbers.length != 4) throw new IllegalArgumentException();
            byte[] ip = new byte[4];
            for (int i = 0; i < ip.length; i++) {
                if (!numbers[i].matches("[0-9]{1,3}")) throw new IllegalArgumentException();
                int value = Integer.parseInt(numbers[i]);
                if (value > 255) throw new IllegalArgumentException();
                ip[i] = (byte)value;
            }
            Invite parsed = new Invite(InetAddress.getByAddress(ip), Integer.parseInt(parts[3]),
                    Base64.getUrlDecoder().decode(parts[4]), Base64.getUrlDecoder().decode(parts[5]));
            if (!parsed.link().equals(text.trim())) throw new IllegalArgumentException();
            return parsed;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Scan a new invitation from AtlasLink on Windows.");
        }
    }
    public boolean expired() {
        return System.nanoTime() - issued >= LIFETIME_SECONDS * 1_000_000_000L;
    }
    public synchronized boolean consume(byte[] presented) {
        if (expired() || consumed || !MessageDigest.isEqual(token, presented)) return false;
        consumed = true;
        return true;
    }
    byte[] token() { return token.clone(); }
    boolean matchesCertificate(byte[] hash) { return MessageDigest.isEqual(fingerprint, hash); }
}
