package fr.vigil.gestion.tickets;

import fr.vigil.gestion.VigilProperties;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pièces jointes des tickets : le type est déterminé par le CONTENU (octets magiques), jamais par le nom
 * ou l'en-tête envoyé. Les images sont décodées puis ré-encodées (ce qui retire tout contenu caché),
 * le texte doit être de l'UTF-8 valide. Les PDF ne sont rendus téléchargeables qu'après analyse
 * antivirus (ClamAV, profil « antivirus ») ; sans antivirus, ils restent « en attente ».
 * Stockage hors du dossier web, sous un nom aléatoire.
 */
@Component
public class PiecesJointes {
    private static final Logger LOG = LoggerFactory.getLogger(PiecesJointes.class);
    public record Analyse(String mime, byte[] contenu, String etat) {}

    private final Path dossier;
    private final String clamav;

    public PiecesJointes(VigilProperties props) {
        this.dossier = Path.of(props.piecesDir() == null ? "/data/pieces" : props.piecesDir());
        this.clamav = props.clamavHost() == null ? "" : props.clamavHost().strip();
    }

    static String typeReel(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return "image/jpeg";
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return "application/pdf";
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b));
            for (byte x : b) if (x == 0) return null;
            return "text/plain";
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Contrôle et assainit le fichier. Renvoie null si le type n'est pas accepté. */
    public Analyse analyser(byte[] brut) {
        String mime = typeReel(brut);
        if (mime == null) return null;
        try {
            switch (mime) {
                case "image/png", "image/jpeg" -> {
                    BufferedImage img = ImageIO.read(new ByteArrayInputStream(brut));
                    if (img == null || img.getWidth() > 10000 || img.getHeight() > 10000) return null;
                    BufferedImage propre = new BufferedImage(img.getWidth(), img.getHeight(),
                            "image/png".equals(mime) ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                    propre.getGraphics().drawImage(img, 0, 0, null);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    ImageIO.write(propre, "image/png".equals(mime) ? "png" : "jpg", out);
                    return new Analyse(mime, out.toByteArray(), antivirus(out.toByteArray(), "saine"));
                }
                case "text/plain" -> {
                    return new Analyse(mime, brut, antivirus(brut, "saine"));
                }
                default -> {
                    return new Analyse(mime, brut, antivirus(brut, "en_attente"));
                }
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Analyse clamd (protocole INSTREAM). Sans antivirus configuré : état par défaut. */
    String antivirus(byte[] contenu, String parDefaut) {
        if (clamav.isEmpty()) return parDefaut;
        String[] hp = clamav.split(":");
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(hp[0], hp.length > 1 ? Integer.parseInt(hp[1]) : 3310), 3000);
            s.setSoTimeout(30000);
            OutputStream o = s.getOutputStream();
            o.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < contenu.length; i += 8192) {
                int n = Math.min(8192, contenu.length - i);
                o.write(ByteBuffer.allocate(4).putInt(n).array());
                o.write(contenu, i, n);
            }
            o.write(new byte[4]);
            o.flush();
            InputStream in = s.getInputStream();
            String rep = new String(in.readAllBytes(), StandardCharsets.US_ASCII).trim();
            if (rep.endsWith("OK\0") || rep.endsWith("OK")) return "saine";
            if (rep.contains("FOUND")) return "infectee";
            return "en_attente";
        } catch (Exception e) {
            LOG.warn("Antivirus injoignable : la pièce reste en attente d'analyse.");
            return "en_attente";
        }
    }

    public String enregistrer(byte[] contenu) throws java.io.IOException {
        Files.createDirectories(dossier);
        String nom = UUID.randomUUID().toString();
        Files.write(dossier.resolve(nom), contenu, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        return nom;
    }

    public byte[] lire(String nomStockage) throws java.io.IOException {
        if (!nomStockage.matches("^[0-9a-f-]{36}$")) throw new java.io.IOException("nom invalide");
        return Files.readAllBytes(dossier.resolve(nomStockage));
    }
}
