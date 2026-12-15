package fr.vigil.gestion.commun;

import fr.vigil.gestion.VigilProperties;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Coffre vers le connecteur d'annuaire (même format que le coffre de Vigil Réseau) :
 * b"V1" | clé publique éphémère X25519 (32 o) | nonce (12 o) | AES-256-GCM(texte, contexte en donnée associée).
 * L'application n'a QUE la clé publique : elle scelle le mot de passe choisi par le nouvel arrivant,
 * elle ne peut jamais le relire. Seul le connecteur (clé privée) l'ouvre, au moment de l'écrire dans l'annuaire.
 */
@Component
public class Coffre {
    private static final SecureRandom ALEA = new SecureRandom();
    private final PublicKey destinataire;
    private final byte[] destinataireBrut;

    public Coffre(VigilProperties props) {
        String b64 = props.connectorPublicKeyB64();
        if (b64 == null || b64.isBlank()) {
            destinataire = null;
            destinataireBrut = null;
            return;
        }
        try {
            String pem = new String(Base64.getDecoder().decode(b64.strip()), StandardCharsets.US_ASCII)
                    .replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(pem);
            destinataire = KeyFactory.getInstance("XDH").generatePublic(new X509EncodedKeySpec(der));
            destinataireBrut = Arrays.copyOfRange(der, der.length - 32, der.length);
        } catch (Exception e) {
            throw new IllegalStateException("CONNECTOR_PUBLIC_KEY_PEM_B64 invalide (clé X25519 attendue).", e);
        }
    }

    public boolean disponible() { return destinataire != null; }

    static byte[] hkdf(byte[] ikm, byte[] sel, byte[] info, int longueur) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(sel.length == 0 ? new byte[32] : sel, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[longueur];
        byte[] t = new byte[0];
        int pos = 0;
        for (int i = 1; pos < longueur; i++) {
            mac.update(t);
            mac.update(info);
            mac.update((byte) i);
            t = mac.doFinal();
            int n = Math.min(t.length, longueur - pos);
            System.arraycopy(t, 0, out, pos, n);
            pos += n;
        }
        return out;
    }

    public byte[] sceller(String jsonTexte, String contexte) {
        if (destinataire == null) throw new IllegalStateException("Clé publique du connecteur absente.");
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("X25519");
            KeyPair eph = g.generateKeyPair();
            byte[] ephDer = eph.getPublic().getEncoded();
            byte[] ephBrut = Arrays.copyOfRange(ephDer, ephDer.length - 32, ephDer.length);
            KeyAgreement ka = KeyAgreement.getInstance("X25519");
            ka.init(eph.getPrivate());
            ka.doPhase(destinataire, true);
            byte[] partage = ka.generateSecret();
            byte[] sel = new byte[64];
            System.arraycopy(ephBrut, 0, sel, 0, 32);
            System.arraycopy(destinataireBrut, 0, sel, 32, 32);
            byte[] cle = hkdf(partage, sel, "vigil-vault-v1".getBytes(StandardCharsets.US_ASCII), 32);
            byte[] nonce = new byte[12];
            ALEA.nextBytes(nonce);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cle, "AES"), new GCMParameterSpec(128, nonce));
            c.updateAAD(contexte.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(jsonTexte.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[2 + 32 + 12 + ct.length];
            out[0] = 'V';
            out[1] = '1';
            System.arraycopy(ephBrut, 0, out, 2, 32);
            System.arraycopy(nonce, 0, out, 34, 12);
            System.arraycopy(ct, 0, out, 46, ct.length);
            Arrays.fill(cle, (byte) 0);
            Arrays.fill(partage, (byte) 0);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Scellement impossible.", e);
        }
    }
}
