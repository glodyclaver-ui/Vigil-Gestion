package fr.vigil.gestion.commun;

import fr.vigil.gestion.VigilProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Clés produit des licences : AES-256-GCM, nonce aléatoire, identifiant de licence en donnée associée
 * (une clé chiffrée ne peut pas être recopiée sur une autre licence). L'identifiant de la clé de
 * chiffrement (empreinte courte) est stocké avec, pour permettre une rotation.
 */
@Component
public class ChiffrementLicence {
    private static final SecureRandom ALEA = new SecureRandom();
    private final byte[] cle;
    private final String idCle;

    public ChiffrementLicence(VigilProperties props) {
        String b64 = props.licenceKeyB64();
        if (b64 == null || b64.isBlank()) throw new IllegalStateException("LICENCE_KEY_B64 manquante.");
        cle = Base64.getDecoder().decode(b64.strip());
        if (cle.length != 32) throw new IllegalStateException("LICENCE_KEY_B64 doit faire 32 octets (AES-256).");
        try {
            idCle = "k-" + HexFormat.of().formatHex(Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(cle), 6));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String idCle() { return idCle; }

    public byte[] chiffrer(String texte, long idLicence) {
        try {
            byte[] nonce = new byte[12];
            ALEA.nextBytes(nonce);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cle, "AES"), new GCMParameterSpec(128, nonce));
            c.updateAAD(("licence:" + idLicence).getBytes(StandardCharsets.US_ASCII));
            byte[] ct = c.doFinal(texte.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[12 + ct.length];
            System.arraycopy(nonce, 0, out, 0, 12);
            System.arraycopy(ct, 0, out, 12, ct.length);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Chiffrement impossible.", e);
        }
    }

    public String dechiffrer(byte[] blob, String idCleStocke, long idLicence) {
        if (!idCle.equals(idCleStocke)) throw new IllegalStateException("Clé de chiffrement inconnue : " + idCleStocke);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cle, "AES"), new GCMParameterSpec(128, blob, 0, 12));
            c.updateAAD(("licence:" + idLicence).getBytes(StandardCharsets.US_ASCII));
            return new String(c.doFinal(blob, 12, blob.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Clé produit altérée ou déplacée.", e);
        }
    }
}
