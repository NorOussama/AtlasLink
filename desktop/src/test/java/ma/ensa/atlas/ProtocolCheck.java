package ma.ensa.atlas;

import ma.ensa.atlas.desktop.Host;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import java.util.concurrent.*;

public final class ProtocolCheck {
    private static void require(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }
    private static void reject(Checked action, Class<? extends Exception> expected) throws Exception {
        try { action.run(); } catch (Exception error) {
            if (expected.isInstance(error)) return;
            throw error;
        }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }
    private interface Checked { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        byte[] keyBytes = new byte[32];
        for (int i = 0; i < keyBytes.length; i++) keyBytes[i] = (byte)i;
        SecretKeySpec key = new SecretKeySpec(keyBytes, "AES");
        byte[] plaintext = "AtlasLink test vector".getBytes(StandardCharsets.UTF_8);
        byte[] expected = HexFormat.of().parseHex(
                "a1197f7e645b3794af7f9b4a402091121e63b4e919a06d2b497a903e7c47faeff0abd58787");
        require(Arrays.equals(expected, Channel.crypt(Cipher.ENCRYPT_MODE, key, 7, Channel.TEXT, plaintext)),
                "Reference AES-GCM vector");
        reject(() -> Channel.crypt(Cipher.DECRYPT_MODE, key, 7, Channel.ACK, expected), AEADBadTagException.class);
        expected[expected.length - 1] ^= 1;
        reject(() -> Channel.crypt(Cipher.DECRYPT_MODE, key, 7, Channel.TEXT, expected), AEADBadTagException.class);
        System.out.println("PASS independent AES-GCM vector, header binding and invalid tag rejection");

        ExecutorService worker = Executors.newFixedThreadPool(2);
        try (Host host = new Host(InetAddress.getByName("127.0.0.1"))) {
            Future<Channel> server = worker.submit(() -> host.await());
            String link = host.invite.link();
            reject(() -> Invite.parse(link.replace("/v2/", "/v1/")), IllegalArgumentException.class);
            String[] parts = link.split("/");
            String replacement = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
            Invite wrongPin = Invite.parse(link.replace(parts[parts.length - 2], replacement));
            Invite wrongToken = Invite.parse(link.replace(parts[parts.length - 1], replacement));
            reject(() -> Pairing.join(wrongPin, resource -> {}), IOException.class);
            reject(() -> Pairing.join(wrongToken, resource -> {}), IOException.class);
            Invite valid = Invite.parse(link);
            try (Channel phone = Pairing.join(valid, resource -> {});
                 Channel pc = server.get(12, TimeUnit.SECONDS)) {
                require(!host.invite.consume(valid.token()), "Used invitation cannot be consumed again");
                exchange(phone, pc, "Bonjour de Tétouan 👋");
                exchange(pc, phone, "مرحبا من الحاسوب");
                exchange(phone, pc, "x".repeat(Channel.MAX_TEXT_BYTES));
                reject(() -> phone.send(Channel.TEXT, UUID.randomUUID(), "x".repeat(Channel.MAX_TEXT_BYTES+1)),
                        IllegalArgumentException.class);
                exchange(pc, phone, "Still connected");

                byte[] png = image("png");
                byte[] jpeg = image("jpeg");
                require(PhotoFormat.detect(png) == PhotoFormat.PNG && PhotoFormat.detect(jpeg) == PhotoFormat.JPEG,
                        "JPEG and PNG fixtures");
                require(png.length > 6_000_000, "Fixture must exceed socket and TLS buffers");
                byte[] sealedPhoto = Channel.crypt(Cipher.ENCRYPT_MODE, key, 8, Channel.PHOTO, jpeg);
                sealedPhoto[sealedPhoto.length - 1] ^= 1;
                reject(() -> Channel.crypt(Cipher.DECRYPT_MODE, key, 8, Channel.PHOTO, sealedPhoto),
                        AEADBadTagException.class);
                UUID fromPhone = UUID.randomUUID(), fromPc = UUID.randomUUID();
                AtomicInteger progress = new AtomicInteger();
                Future<?> phoneSend = worker.submit(() -> {
                    phone.sendPhoto(fromPhone, png, progress::set);
                    return null;
                });
                Future<?> pcSend = worker.submit(() -> {
                    pc.sendPhoto(fromPc, jpeg, percent -> {});
                    return null;
                });
                requirePhoto(phone.receive(), fromPc, jpeg);
                requirePhoto(pc.receive(), fromPhone, png);
                phoneSend.get(5, TimeUnit.SECONDS);
                pcSend.get(5, TimeUnit.SECONDS);
                require(progress.get() == 100, "Image send progress");
                pc.send(Channel.ACK, fromPhone, "");
                phone.send(Channel.ACK, fromPc, "");
                requireReceipt(phone.receive(), fromPhone);
                requireReceipt(pc.receive(), fromPc);
                reject(() -> pc.sendPhoto(UUID.randomUUID(), new byte[]{1, 2, 3}, n -> {}),
                        IllegalArgumentException.class);
                reject(() -> pc.sendPhoto(UUID.randomUUID(), Arrays.copyOf(png, Channel.MAX_PHOTO_BYTES + 1), n -> {}),
                        IllegalArgumentException.class);
                exchange(phone, pc, "Text still works after photos.");
            }
            System.out.println("PASS real loopback TLS pairing, pin and token checks, single use and bidirectional Unicode");
            System.out.println("PASS simultaneous PNG and JPEG transfers, byte equality, delivery receipts and photo limits");
        } finally { worker.shutdownNow(); }
        SessionRecoveryKt.checkSessionRecovery();
        AccountCheck.run();
    }
    private static void exchange(Channel from, Channel to, String text) throws Exception {
        UUID id = UUID.randomUUID();
        from.send(Channel.TEXT, id, text);
        Channel.Message m = to.receive();
        require(m.type == Channel.TEXT && id.equals(m.id) && text.equals(m.text), "Decrypted text mismatch");
        to.send(Channel.ACK, m.id, "");
        requireReceipt(from.receive(), id);
    }
    private static void requireReceipt(Channel.Message ack, UUID id) {
        require(ack.type == Channel.ACK && id.equals(ack.id), "Receipt mismatch");
    }
    private static void requirePhoto(Channel.Message photo, UUID id, byte[] expected) {
        require(photo.type == Channel.PHOTO && id.equals(photo.id) && Arrays.equals(expected, photo.photo),
                "Photo did not round-trip byte for byte");
    }
    private static byte[] image(String type) throws IOException {
        BufferedImage pixels = new BufferedImage(1536, 1536, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(99);
        for (int y = 0; y < pixels.getHeight(); y++) {
            for (int x = 0; x < pixels.getWidth(); x++) pixels.setRGB(x, y, random.nextInt(0x1000000));
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        require(ImageIO.write(pixels, type, output), "Image writer unavailable");
        return output.toByteArray();
    }
}
