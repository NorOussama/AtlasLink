# AtlasLink

AtlasLink lets a Windows PC and an Android phone exchange text messages and photos over local Wi-Fi. Scan a one-time QR code to pair the devices. They communicate directly, so the phone can host the Wi-Fi hotspot and run AtlasLink at the same time.

**Version 0.4** · Applied Cryptography and Protocol Security · ENSA Tétouan, GSTR3

## How a photo travels between devices

The sender encrypts the original JPEG or PNG file with **AES-256-GCM** before writing it to a **TLS 1.3** connection. The receiver checks the message sequence and authentication tag before displaying the photo. The app scales the preview for the screen and keeps the original file bytes for saving.

| Step | What happens | Source |
| --- | --- | --- |
| Create an invitation | The PC generates a temporary certificate. The QR code contains the PC’s IPv4 address, port, SHA-256 certificate fingerprint, and a single-use token. | [Host.java](desktop/src/main/java/ma/ensa/atlas/desktop/Host.java) · [Invite.java](core/src/main/java/ma/ensa/atlas/Invite.java) |
| Pair the devices | Android checks the certificate against the scanned fingerprint during the TLS handshake. The PC verifies the token, generates two random 256-bit keys, and sends them over TLS. Each direction uses its own key. | [Pairing.java](core/src/main/java/ma/ensa/atlas/Pairing.java#L25-L80) |
| Encrypt the message | A counter supplies a unique 96-bit nonce for each encryption under a given key. AES-GCM encrypts the message ID and content. It authenticates the protocol version, message type, and sequence number as associated data. | [Channel.crypt](core/src/main/java/ma/ensa/atlas/Channel.java#L51-L59) · [Channel.sendRecord](core/src/main/java/ma/ensa/atlas/Channel.java#L74-L91) |
| Verify and deliver | The receiver checks the expected sequence number and verifies the 128-bit tag during decryption. The receiving app sends an encrypted delivery receipt. | [Channel.receive](core/src/main/java/ma/ensa/atlas/Channel.java#L93-L116) · [Session.kt](ui/Session.kt) |

## Try the encryption test with Java

With **JDK 17** installed, open PowerShell in the repository root and run the following commands. This test works offline without an Android SDK or a phone.

```powershell
javac -encoding UTF-8 -d .verification -sourcepath core/src/main/java VerificationLocale.java
java -cp .verification ma.ensa.atlas.VerificationLocale
```

[VerificationLocale.java](VerificationLocale.java) calls the app’s send and receive methods using in-memory streams. Look for three **PASS** lines in the French test output.

1. The ciphertext and tag match an independently calculated AES-256-GCM reference.
2. The receiver recovers the original message, `Bonjour`, and its identifier.
3. The receiver rejects the message after the test flips one bit of the tag.

The test uses fixed keys for repeatable results. AtlasLink generates fresh keys when the devices pair.

## Build and run

The project uses Java 17, Kotlin, and Compose. The repository includes the Gradle 8.9 wrapper.

For the full build, install **JDK 17**, **Android SDK Platform 35**, **Build Tools 35.0.0**, and **Platform Tools**. Set `ANDROID_HOME` to the SDK directory or open the folder containing `settings.gradle` in Android Studio. The first build downloads dependencies.

Run these commands from the repository root in PowerShell.

| Task | Command |
| --- | --- |
| Run the protocol tests on the PC | `.\gradlew.bat :desktop:protocolCheck` |
| Build the Android debug APK | `.\gradlew.bat :android:assembleDebug` |
| Launch the Windows app | `.\gradlew.bat :desktop:run` |

The first two tasks should finish with `BUILD SUCCESSFUL`. Install the APK from `android/build/outputs/apk/debug/` on a phone running **Android 10 or later**. You can also run the `android` module directly on a connected phone from Android Studio.

The Windows entry point is [Main.kt](desktop/src/main/kotlin/Main.kt). Android starts in [MainActivity.kt](android/src/main/kotlin/ma/ensa/atlas/androidapp/MainActivity.kt). Both apps use the [shared Compose screens](ui).

## Pair the devices and send a photo

1. Connect both devices to the same private Wi-Fi network, or connect the PC to the phone’s hotspot.
2. On each device, choose **Continue as guest** or sign in to a local account. The two devices maintain separate accounts.
3. On Windows, run `ipconfig` and find the Wi-Fi adapter’s IPv4 address. Select that address in AtlasLink, then click **Create invitation**.
4. On Android, tap **Scan invitation**, allow camera access, and scan the QR code within two minutes. Keep the code private while the invitation is valid.
5. Once both devices show **Paired**, send a message and a photo. **Delivered** means the receiving app acknowledged the transfer. Open the received photo and select **Save photo** to save the original file.
6. Open **Details** to see the negotiated TLS version and cipher suite. Select **End** to close the session. Create a fresh invitation to reconnect.

## Verify the results

| Question | How to check |
| --- | --- |
| Is the network traffic encrypted? | Start a Wireshark capture on the PC’s Wi-Fi adapter before pairing. Look for the phone’s Client Hello, the PC’s Server Hello, and subsequent TLS records. This shows the transport layer. |
| Does AtlasLink also encrypt data before TLS? | Run the in-memory Java test above. It exercises the application’s AES-GCM code independently of the TLS connection. |
| Did the saved photo change? | Compare the SHA-256 digest of the original file on Windows with the digest of the saved file on Android. Use the file itself, since the app can resize the preview. |

The Gradle protocol suite runs [ProtocolCheck.java](desktop/src/test/java/ma/ensa/atlas/ProtocolCheck.java) over local loopback connections. It checks pairing, one-time invitations, altered headers and tags, two-way transfers, file equality, and delivery receipts. It also runs [session recovery](desktop/src/test/kotlin/ma/ensa/atlas/SessionRecovery.kt) and [local account tests](desktop/src/test/java/ma/ensa/atlas/AccountCheck.java).

## Scope and limits

- A session connects one PC and one phone over IPv4. Keep the initial QR code private. Session key distribution relies on TLS and the certificate fingerprint in the QR code.
- Text messages can contain up to 16 KiB of UTF-8 data. Each JPEG or PNG can be up to 8 MiB, 70 megapixels, and 16,384 pixels per side.
- Chat history stays in memory. Photos you save manually remain on the device after the session ends.
- [Local accounts](core/src/main/java/ma/ensa/atlas/AccountStore.java) use a separate random salt per account and a password verifier derived with 600,000 iterations of PBKDF2-HMAC-SHA256.
