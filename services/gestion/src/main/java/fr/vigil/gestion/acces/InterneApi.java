package fr.vigil.gestion.acces;

import com.fasterxml.jackson.databind.JsonNode;
import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.journal.Journal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * API réservée au connecteur d'annuaire. Jamais exposée par le proxy public (Caddy ne route pas
 * /gestion/interne) ; en plus, jeton de service comparé en temps constant.
 * Le connecteur TIRE son travail : l'application n'ouvre aucune connexion vers l'annuaire et ne connaît
 * aucun identifiant de l'annuaire.
 */
@RestController
@RequestMapping("/gestion/interne")
public class InterneApi {
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final Automatisation auto;
    private final Rapprochement rapprochement;
    private final Journal journal;
    private final byte[] jeton;

    public InterneApi(JdbcTemplate jdbc, StringRedisTemplate redis, Automatisation auto, Rapprochement rapprochement, Journal journal, VigilProperties props) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.auto = auto;
        this.rapprochement = rapprochement;
        this.journal = journal;
        String t = props.connectorToken();
        this.jeton = t == null || t.length() < 32 ? null : t.getBytes(StandardCharsets.UTF_8);
    }

    private void verifier(HttpServletRequest req) {
        String auth = req.getHeader("Authorization");
        if (jeton == null || auth == null || !auth.startsWith("Bearer ")
                || !MessageDigest.isEqual(jeton, auth.substring(7).strip().getBytes(StandardCharsets.UTF_8))) {
            throw new Refus(HttpStatus.UNAUTHORIZED, "Connecteur non reconnu.");
        }
    }

    @GetMapping("/travail")
    public Map<String, Object> travail(HttpServletRequest req) {
        verifier(req);
        redis.opsForValue().set("annuaire:connecteur_vu", java.time.Instant.now().toString(), java.time.Duration.ofDays(30));
        List<Map<String, Object>> etapes = new ArrayList<>();
        for (Long id : jdbc.queryForList("SELECT id_demande FROM demande_acces WHERE etat = 'en_cours' ORDER BY depart_immediat DESC, date_effet", Long.class)) {
            var e = auto.etapeAnnuaire(id);
            if (e == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            m.put("action", e.action());
            m.put("parametres", e.params());
            if ("activer_compte".equals(e.action())) {
                String scelle = redis.opsForValue().get("activation:" + e.id());
                if (scelle == null) continue;          // le nouvel arrivant n'a pas encore saisi son code
                m.put("mot_de_passe_scelle", scelle);
                m.put("contexte", "etape:" + e.id() + ":password");
            }
            etapes.add(m);
        }
        List<Map<String, Object>> retraits = jdbc.queryForList("SELECT l.id_ligne AS id, u.login_ad AS login, g.dn_groupe AS groupe FROM revue_ligne l "
                + "JOIN utilisateur u ON u.id_user = l.id_user JOIN groupe_annuaire g ON g.id_groupe = l.id_groupe "
                + "WHERE l.decision = 'retirer' AND l.applique_le IS NULL AND u.login_ad IS NOT NULL LIMIT 100");
        boolean releve = Boolean.TRUE.equals(redis.delete("annuaire:releve_demande"));
        return Map.of("etapes", etapes, "retraits", retraits, "releve_demande", releve,
                "groupes_geres", jdbc.queryForList("SELECT dn_groupe FROM groupe_annuaire WHERE interdit = FALSE", String.class),
                "ous", jdbc.queryForList("SELECT DISTINCT ou_ldap FROM departement", String.class));
    }

    public record Compte(@NotNull Boolean ok, @Size(max = 500) String resultat) {}

    @PostMapping("/etapes/{id}")
    public Map<String, Object> resultat(@PathVariable long id, @Valid @RequestBody Compte b, HttpServletRequest req) {
        verifier(req);
        String statut = jdbc.query("SELECT statut FROM etape_automatisation WHERE id_etape = ?", rs -> rs.next() ? rs.getString(1) : null, id);
        if (statut == null) throw Refus.introuvable("Étape");
        if ("faite".equals(statut)) return Map.of("deja", true);
        auto.marquer(id, b.ok(), b.resultat());
        if (b.ok()) redis.delete("activation:" + id);    // le scellé n'a plus d'usage
        Long demande = jdbc.queryForObject("SELECT id_demande FROM etape_automatisation WHERE id_etape = ?", Long.class, id);
        auto.avancer(demande);
        return Map.of("ok", true);
    }

    @PostMapping("/retraits/{id}")
    @Transactional
    public Map<String, Object> retrait(@PathVariable long id, @Valid @RequestBody Compte b, HttpServletRequest req) {
        verifier(req);
        int n = jdbc.update("UPDATE revue_ligne SET applique_le = IF(?, UTC_TIMESTAMP(), NULL), resultat = ? WHERE id_ligne = ? AND applique_le IS NULL",
                b.ok(), b.resultat(), id);
        if (n > 0 && b.ok()) {
            jdbc.update("DELETE gd FROM groupe_detenu gd JOIN revue_ligne l ON l.id_user = gd.id_user AND l.id_groupe = gd.id_groupe WHERE l.id_ligne = ?", id);
            journal.ecrire(Automatisation.ACTEUR, "revue.retrait_applique", "revue_ligne", id, Map.of());
        }
        return Map.of("ok", true);
    }

    @PostMapping("/releve")
    public Map<String, Object> releve(@RequestBody JsonNode corps, HttpServletRequest req) {
        verifier(req);
        if (!corps.path("comptes").isArray() || corps.path("comptes").size() > 50000) throw Refus.invalide("Relevé invalide.");
        return rapprochement.integrer(corps.path("comptes"));
    }
}
