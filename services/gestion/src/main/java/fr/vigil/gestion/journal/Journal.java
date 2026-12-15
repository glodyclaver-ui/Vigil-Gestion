package fr.vigil.gestion.journal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.commun.Client;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Journal immuable : chaque entrée porte HMAC(clé, hash précédent ‖ contenu). Modifier, supprimer ou
 * insérer une ligne casse la chaîne ; la base interdit en plus UPDATE et DELETE (déclencheurs + droits).
 * Jamais de secret dans les détails.
 */
@Component
public class Journal {
    private static final DateTimeFormatter HORO = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC);
    private static final ObjectMapper CANON = JsonMapper.builder().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    private final JdbcTemplate jdbc;
    private final Client client;
    private final byte[] cle;

    public Journal(JdbcTemplate jdbc, Client client, VigilProperties props) {
        this.jdbc = jdbc;
        this.client = client;
        if (props.auditHmacKey() == null || props.auditHmacKey().length() < 32) {
            throw new IllegalStateException("AUDIT_HMAC_KEY manquante ou trop courte (32 caractères minimum).");
        }
        this.cle = props.auditHmacKey().getBytes(StandardCharsets.UTF_8);
    }

    static String canonique(JsonNode n) {
        try {
            if (n == null || n.isNull() || n.isMissingNode()) return "";
            Object arbre = CANON.treeToValue(n, Object.class);
            return CANON.writeValueAsString(arbre);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] hmac(byte[] precedent, String horodatage, String acteur, String action, String entite, String idCible,
                        String details, String ip, String appareil) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(cle, "HmacSHA256"));
            mac.update(precedent);
            String contenu = String.join("\u001f", horodatage, acteur, action, entite, nz(idCible), details, nz(ip), nz(appareil));
            return mac.doFinal(contenu.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    /** Ajoute une entrée dans la transaction en cours (l'action et sa trace réussissent ou échouent ensemble). */
    @Transactional(propagation = Propagation.REQUIRED)
    public void ecrire(String acteur, String action, String entite, Object idCible, Map<String, ?> details) {
        byte[] precedent = jdbc.queryForObject("SELECT dernier_hash FROM journal_tete WHERE id = 1 FOR UPDATE", byte[].class);
        String horo = HORO.format(Instant.now().truncatedTo(ChronoUnit.MICROS));
        String ip = client.ip();
        String appareil = client.appareil();
        String id = idCible == null ? null : String.valueOf(idCible);
        String detailsJson = details == null ? null : canonique(CANON.valueToTree(new TreeMap<>(details)));
        byte[] h = hmac(precedent, horo, acteur, action, entite, id, detailsJson == null ? "" : detailsJson, ip, appareil);
        byte[] ipBin = null;
        try {
            if (ip != null) ipBin = InetAddress.getByName(ip).getAddress();
        } catch (Exception ignore) {
            ipBin = null;
        }
        jdbc.update("""
                INSERT INTO log_audit (horodatage, acteur, action, entite_cible, id_cible, details_json, adresse_ip, appareil, hash_precedent, hash)
                VALUES (?, ?, ?, ?, ?, CAST(? AS JSON), ?, ?, ?, ?)""",
                horo, acteur, action, entite, id, detailsJson, ipBin, appareil, precedent, h);
        jdbc.update("UPDATE journal_tete SET dernier_hash = ?, nb = nb + 1 WHERE id = 1", (Object) h);
    }

    public record Entree(long id, String horodatage, String acteur, String action, String entite, String idCible,
                         JsonNode details, String ip, String appareil) {}

    public List<Entree> dernieres(int limite, String entite, String idCible) {
        String sql = "SELECT id_log, DATE_FORMAT(horodatage, '%Y-%m-%d %H:%i:%s.%f') h, acteur, action, entite_cible, id_cible, "
                + "details_json, adresse_ip, appareil FROM log_audit"
                + (entite != null ? " WHERE entite_cible = ?" + (idCible != null ? " AND id_cible = ?" : "") : "")
                + " ORDER BY id_log DESC LIMIT ?";
        List<Object> args = new ArrayList<>();
        if (entite != null) {
            args.add(entite);
            if (idCible != null) args.add(idCible);
        }
        args.add(Math.max(1, Math.min(limite, 500)));
        return jdbc.query(sql, (rs, i) -> new Entree(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), lire(rs.getString(7)), ipTexte(rs.getBytes(8)), rs.getString(9)), args.toArray());
    }

    private static JsonNode lire(String s) {
        try {
            return s == null ? null : CANON.readTree(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String ipTexte(byte[] b) {
        try {
            return b == null ? null : InetAddress.getByAddress(b).getHostAddress();
        } catch (Exception e) {
            return null;
        }
    }

    /** Recalcule toute la chaîne. Renvoie le nombre d'entrées vérifiées et la première rupture éventuelle. */
    public Map<String, Object> verifier() {
        byte[][] precedent = {new byte[32]};
        long[] n = {0};
        Long[] rupture = {null};
        jdbc.query("SELECT id_log, DATE_FORMAT(horodatage, '%Y-%m-%d %H:%i:%s.%f'), acteur, action, entite_cible, id_cible, details_json, "
                + "adresse_ip, appareil, hash_precedent, hash FROM log_audit ORDER BY id_log", rs -> {
            if (rupture[0] != null) return;
            JsonNode d = lire(rs.getString(7));
            String details = d == null ? "" : canonique(d);
            byte[] attendu = hmac(precedent[0], rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                    details, ipTexte(rs.getBytes(8)), rs.getString(9));
            if (!java.util.Arrays.equals(precedent[0], rs.getBytes(10)) || !java.security.MessageDigest.isEqual(attendu, rs.getBytes(11))) {
                rupture[0] = rs.getLong(1);
                return;
            }
            precedent[0] = attendu;
            n[0]++;
        });
        byte[] tete = jdbc.queryForObject("SELECT dernier_hash FROM journal_tete WHERE id = 1", byte[].class);
        boolean teteOk = rupture[0] == null && java.util.Arrays.equals(tete, precedent[0]);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("intact", rupture[0] == null && teteOk);
        r.put("entrees", n[0]);
        r.put("rupture_a", rupture[0]);
        r.put("dernier_hash", HexFormat.of().formatHex(precedent[0]));
        return r;
    }
}
