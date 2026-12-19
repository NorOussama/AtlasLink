package ma.ensa.atlas;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/** Password verifiers for accounts belonging to one AtlasLink installation. */
public final class AccountStore {
    private static final int FORMAT = 1;
    private static final int ITERATIONS = 600_000;
    private static final int SALT_BYTES = 16;
    private static final int VERIFIER_BYTES = 32;
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{2,31}");
    private static final Object CREATE_LOCK = new Object();
    private final Path directory;

    public AccountStore(Path directory) {
        this.directory = directory;
    }

    public String create(String username, char[] password) throws IOException, GeneralSecurityException {
        String name = normalizeUsername(username);
        if (!USERNAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Use 3–32 letters, digits, dots, underscores or hyphens. Start with a letter or digit.");
        }
        if (!validLength(password)) {
            throw new IllegalArgumentException("Use a password with 15–128 characters.");
        }

        Path account = accountPath(name);
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] verifier = derive(password, salt);
        try {
            // Serialize creation even when two Windows app processes share this profile.
            synchronized (CREATE_LOCK) {
                Files.createDirectories(directory);
                try (var channel = FileChannel.open(directory.resolve("accounts.lock"),
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     var lock = channel.lock()) {
                    if (Files.exists(account)) throw new FileAlreadyExistsException(name);
                    Path temporary = Files.createTempFile(directory, "account-", ".tmp");
                    try {
                        try (var output = new DataOutputStream(Files.newOutputStream(temporary))) {
                            output.writeInt(FORMAT);
                            output.write(salt);
                            output.write(verifier);
                        }
                        Files.move(temporary, account, StandardCopyOption.ATOMIC_MOVE);
                    } finally {
                        Files.deleteIfExists(temporary);
                    }
                }
            }
        } finally {
            Arrays.fill(verifier, (byte) 0);
        }
        return name;
    }

    public String signIn(String username, char[] password) throws IOException, GeneralSecurityException {
        String name = normalizeUsername(username);
        if (!USERNAME.matcher(name).matches() || !validLength(password)) return null;
        byte[] salt = new byte[SALT_BYTES];
        byte[] verifier = new byte[VERIFIER_BYTES];
        try {
            try (var input = new DataInputStream(Files.newInputStream(accountPath(name)))) {
                if (input.readInt() != FORMAT) throw new IOException("Unsupported account file version.");
                input.readFully(salt);
                input.readFully(verifier);
                if (input.read() != -1) throw new IOException("Invalid account file.");
            } catch (NoSuchFileException ex) {
                return null;
            }
            byte[] candidate = derive(password, salt);
            try {
                return MessageDigest.isEqual(verifier, candidate) ? name : null;
            } finally {
                Arrays.fill(candidate, (byte) 0);
            }
        } finally {
            Arrays.fill(verifier, (byte) 0);
        }
    }

    private Path accountPath(String name) {
        return directory.resolve("user-" + name + ".account");
    }

    private static String normalizeUsername(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean validLength(char[] password) {
        if (password.length > 256) return false;
        int length = Character.codePointCount(password, 0, password.length);
        return length >= 15 && length <= 128;
    }

    private static byte[] derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, VERIFIER_BYTES * Byte.SIZE);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
