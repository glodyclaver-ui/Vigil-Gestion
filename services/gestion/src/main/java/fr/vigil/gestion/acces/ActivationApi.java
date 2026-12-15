package fr.vigil.gestion.acces;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.commun.Client;
import fr.vigil.gestion.commun.Coffre;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.journal.Journal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * Premier jour : le nouvel arrivant n'a encore aucun compte. Il prouve son identité avec le code que
 * son manager lui a remis en main propre, et choisit son mot de passe de session Windows.
 * <ul>
 *   <li>Le mot de passe est SCELLÉ immédiatement pour le connecteur (clé publique X25519) : l'application
 *       ne peut pas le relire, il ne touche jamais la base, et ne vit que 30 min dans Redis.</li>
 *   <li>5 essais par code, puis le code est détruit ; 10 essais par adresse IP et par heure.</li>
 *   <li>Même réponse que l'identifiant existe ou non (pas d'énumération).</li>
 * </ul>
 */
@RestController
@RequestMapping("/gestion/public")
public class ActivationApi {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final Coffre coffre;
    private final Client client;
    private final Journal journal;
    private final ObjectMapper json;
    private final byte[] cleCodes;

    public ActivationApi(JdbcTemplate jdbc, TransactionTemplate tx, StringRedisTemplate redis, Coffre coffre, Client client, Journal journal,
                         ObjectMapper json, VigilProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.redis = redis;
        this.coffre = coffre;
        this.client = client;
        this.journal = journal;
        this.json = json;
        this.cleCodes = props.activationHmacKey().getBytes(StandardCharsets.UTF_8);
    }

    public record Activation(@NotBlank @Pattern(regexp = "^[a-z0-9.]{3,20}$") String identifiant,
                             @NotBlank @Pattern(regexp = "^[2-9A-Za-z]{4}-?[2-9A-Za-z]{4}$") String code,
                             @NotBlank @Size(min = 12, max = 128) String motDePasse) {}

    static List<String> politique(String mdp, String identifiant, String prenom, String nom) {
        List<String> e = new ArrayList<>();
        if (mdp.length() < 12) e.add("12 caractères minimum.");
        int classes = 0;
        if (mdp.matches(".*[a-z].*")) classes++;
        if (mdp.matches(".*[A-Z].*")) classes++;
        if (mdp.matches(".*[0-9].*")) classes++;
        if (mdp.matches(".*[^A-Za-z0-9].*")) classes++;
        if (classes < 3) e.add("Mélangez au moins trois types : minuscules, majuscules, chiffres, symboles.");
        String bas = mdp.toLowerCase(Locale.ROOT);
        for (String interdit : new String[]{identifiant, prenom, nom}) {
            if (interdit != null && interdit.length() >= 3 && bas.contains(Automatisation.sansAccents(interdit))) {
                e.add("Le mot de passe ne doit contenir ni votre nom ni votre identifiant.");
                break;
            }
        }
        return e;
    }

    @PostMapping("/activation")
    public Map<String, Object> activer(@Valid @RequestBody Activation b) {
        if (!coffre.disponible()) throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Activation indisponible (connecteur non configuré).");
        String ip = Objects.requireNonNullElse(client.ip(), "?");
        Long essaisIp = redis.opsForValue().increment("activation:ip:" + ip);
        if (essaisIp != null && essaisIp == 1) redis.expire("activation:ip:" + ip, Duration.ofHours(1));
        if (essaisIp != null && essaisIp > 10) throw new Refus(HttpStatus.TOO_MANY_REQUESTS, "Trop d'essais depuis cet appareil. Réessayez dans une heure.");

        Refus generique = Refus.invalide("Identifiant ou code incorrect, ou code expiré. Demandez un nouveau code à votre manager.");
        Map<String, Object> r = tx.execute(s -> {
            List<Map<String, Object>> l = jdbc.queryForList("SELECT u.id_user, u.prenom, u.nom, c.empreinte, c.expire_le, c.essais, c.utilise_le "
                    + "FROM utilisateur u JOIN code_activation c ON c.id_user = u.id_user WHERE u.login_ad = ? FOR UPDATE", b.identifiant());
            if (l.isEmpty()) return Map.of("refus", "generique");
            var m = l.get(0);
            long idUser = ((Number) m.get("id_user")).longValue();
            int essais = ((Number) m.get("essais")).intValue();
            LocalDateTime expire = (LocalDateTime) m.get("expire_le");
            if (m.get("utilise_le") != null || essais >= 5 || expire.isBefore(LocalDateTime.now(ZoneOffset.UTC))) return Map.of("refus", "generique");
            byte[] attendu = ((String) m.get("empreinte")).getBytes(StandardCharsets.US_ASCII);
            byte[] fourni = DemandesApi.empreinte(cleCodes, idUser, b.code()).getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(attendu, fourni)) {
                jdbc.update("UPDATE code_activation SET essais = essais + 1 WHERE id_user = ?", idUser);
                if (essais + 1 >= 5) journal.ecrire("public", "activation.code_bloque", "utilisateur", b.identifiant(), Map.of());
                return Map.of("refus", "generique");
            }
            List<String> erreurs = politique(b.motDePasse(), b.identifiant(), (String) m.get("prenom"), (String) m.get("nom"));
            if (!erreurs.isEmpty()) return Map.of("refus", "politique", "erreurs", erreurs);
            List<Long> etapes = jdbc.queryForList("SELECT e.id_etape FROM etape_automatisation e JOIN demande_acces d ON d.id_demande = e.id_demande "
                    + "WHERE d.id_concerne = ? AND d.etat = 'en_cours' AND e.action = 'activer_compte' AND e.statut <> 'faite'", Long.class, idUser);
            if (etapes.isEmpty()) return Map.of("refus", "generique");
            long idEtape = etapes.get(0);
            String scelle;
            try {
                scelle = Base64.getEncoder().encodeToString(coffre.sceller(json.writeValueAsString(Map.of("password", b.motDePasse())),
                        "etape:" + idEtape + ":password"));
            } catch (Exception e) {
                throw new IllegalStateException("Scellement impossible");
            }
            redis.opsForValue().set("activation:" + idEtape, scelle, Duration.ofMinutes(30));
            jdbc.update("UPDATE code_activation SET utilise_le = UTC_TIMESTAMP() WHERE id_user = ?", idUser);
            journal.ecrire("public", "activation.code_accepte", "utilisateur", b.identifiant(), Map.of());
            return Map.of("ok", true);
        });
        if ("generique".equals(r.get("refus"))) throw generique;
        if ("politique".equals(r.get("refus"))) throw Refus.invalide(String.join(" ", (List<String>) r.get("erreurs")));
        return Map.of("detail", "Code accepté. Votre compte est activé dans moins d'une minute : vous pourrez alors ouvrir votre session avec ce mot de passe.");
    }
}
