package ma.ensa.atlas;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class AccountCheck {
    static void run() throws Exception {
        Path directory = Files.createTempDirectory("atlaslink-accounts-test");
        var workers = Executors.newFixedThreadPool(2);
        try {
            Path desktopProfile = directory.resolve("desktop");
            AccountStore desktop = new AccountStore(desktopProfile);
            AccountStore android = new AccountStore(directory.resolve("android"));
            char[] password = "Une phrase de test 42 🌿".toCharArray();
            char[] wrong = "Une autre phrase de test".toCharArray();
            var first = workers.submit(() -> createOnce(desktop, "demo", password));
            var second = workers.submit(() -> createOnce(new AccountStore(desktopProfile), "DEMO", password));
            require(first.get(10, TimeUnit.SECONDS) != second.get(10, TimeUnit.SECONDS),
                    "Exactly one concurrent creation succeeds for the same username");
            require("demo".equals(new AccountStore(desktopProfile).signIn("DEMO", password)),
                    "Sign in after reopening the same local store");
            require(desktop.signIn("demo", wrong) == null, "Incorrect password rejected");
            require(desktop.signIn("absent", password) == null, "Unknown username rejected");
            require(android.signIn("demo", password) == null, "Accounts belong to one local store");
            require("demo".equals(android.create("demo", wrong)), "Independent account on the other installation");
            require(android.signIn("demo", password) == null, "The second account has its own password");

            desktop.create("second", password);
            byte[] firstAccount = Files.readAllBytes(desktopProfile.resolve("user-demo.account"));
            byte[] secondAccount = Files.readAllBytes(desktopProfile.resolve("user-second.account"));
            require(!Arrays.equals(Arrays.copyOfRange(firstAccount, 4, 20),
                    Arrays.copyOfRange(secondAccount, 4, 20)), "A fresh salt for each account");
            require(!Arrays.equals(Arrays.copyOfRange(firstAccount, 20, 52),
                    Arrays.copyOfRange(secondAccount, 20, 52)), "Independent verifiers for a shared test password");
            try {
                desktop.create("../invalid", password);
                throw new AssertionError("Invalid username accepted");
            } catch (IllegalArgumentException expected) {
                require(desktop.signIn("../invalid", password) == null, "Invalid sign-in input rejected");
            }
            System.out.println("PASS local account persistence, wrong credentials, concurrent duplicate protection and per-account salts");
        } finally {
            workers.shutdownNow();
            try (var files = Files.walk(directory)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static boolean createOnce(AccountStore store, String username, char[] password) throws Exception {
        try {
            return "demo".equals(store.create(username, password));
        } catch (FileAlreadyExistsException ex) {
            return false;
        }
    }

    private static void require(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }
}
