package ma.ensa.atlas;

import java.io.*;
import java.util.*;
import javax.crypto.AEADBadTagException;
import javax.net.ssl.*;
import java.nio.charset.StandardCharsets;

/**
 * Vérification pédagogique indépendante du transport TLS, pour AtlasLink 0.4.
 * Placer ce fichier à côté de gradlew.bat, en dehors des dossiers src.
 * Dans PowerShell, avec un JDK 17, exécuter les deux commandes suivantes.
 *
 * javac -encoding UTF-8 -d .verification -sourcepath core/src/main/java VerificationLocale.java
 * java -cp .verification ma.ensa.atlas.VerificationLocale
 *
 * Le test compile les classes du projet sans les modifier. Aucune connexion
 * réseau ni installation d'Android n'est nécessaire pour cet essai.
 */
public class VerificationLocale {
    // Données fictives et reproductibles, réservées à ce test local.
    static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final String TEXTE = "Bonjour";
    static final byte[] CLE = new byte[32];
    static final byte[] RETOUR = new byte[32];

    // Le constructeur de Channel demande un socket. Il reste déconnecté.
    // Les flux de données passent uniquement par la mémoire.
    static Channel canal(byte[] entree, OutputStream sortie, byte[] ecriture,
                         byte[] lecture) throws Exception {
        SSLSocket socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
        return new Channel(socket, new DataInputStream(new ByteArrayInputStream(entree)),
                new DataOutputStream(sortie), ecriture, lecture);
    }
    static Channel.Message lire(byte[] trame) throws Exception {
        try (Channel c = canal(trame, OutputStream.nullOutputStream(), RETOUR, CLE)) {
            return c.receive();
        }
    }
    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 32; i++) {
            CLE[i] = (byte) (32 + i);
            RETOUR[i] = (byte) (64 + i);
        }
        var memoire = new ByteArrayOutputStream();
        try (Channel c = canal(new byte[0], memoire, CLE, RETOUR)) {
            c.send(Channel.TEXT, ID, TEXTE);
        }
        byte[] trame = memoire.toByteArray();
        var in = new DataInputStream(new ByteArrayInputStream(trame));
        int taille = in.readInt();
        int type = in.readUnsignedByte();
        long seq = in.readLong();
        byte[] sealed = in.readNBytes(taille);
        if (type != Channel.TEXT || seq != 0 || taille != 16 + TEXTE.getBytes(StandardCharsets.UTF_8).length + 16
                || sealed.length != taille || in.available() != 0) throw new AssertionError("Format");
        var hex = HexFormat.of();
        System.out.println("Message de test       " + TEXTE);
        System.out.println("Type et séquence       " + type + " et " + seq);
        System.out.println("ID et texte chiffrés   " + hex.formatHex(sealed, 0, taille - 16));
        System.out.println("Tag de 128 bits        " + hex.formatHex(sealed, taille - 16, taille));
        // Calcul indépendant avec la bibliothèque cryptography de Python.
        // Entrées fixes de ce test seulement. Ne jamais utiliser ces clés en production.
        // Nonce de 12 octets à zéro pour seq = 0. AAD = ALK2, type 1 et seq = 0.
        String reference = "e32ee159945f6459c859e44266bf0f612e5b196cce5c77479b72939d549ad8608d22e02ac40ac3";
        if (!Arrays.equals(sealed, hex.parseHex(reference))) throw new AssertionError("Vecteur AES-GCM");
        System.out.println("PASS  Le chiffré et le tag correspondent à la référence AES-256-GCM.");
        var message = lire(trame);
        if (!TEXTE.equals(message.text) || !ID.equals(message.id)) throw new AssertionError("Réception");
        System.out.println("PASS  Message déchiffré et identifiant corrects. Texte reçu = " + message.text);
        trame[trame.length - 1] ^= 1;
        try {
            lire(trame);
            throw new AssertionError("Une trame modifiée a été acceptée.");
        } catch (AEADBadTagException attendu) {
            System.out.println("PASS  Un bit du tag a changé. Réception refusée avec " + attendu.getClass().getSimpleName());
        }
    }
}
