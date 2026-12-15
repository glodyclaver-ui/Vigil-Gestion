package fr.vigil.gestion.acces;

import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.personnes.Personnes;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Revue des accès (chaque manager confirme les groupes de son équipe), écarts du rapprochement, journal. */
@RestController
@RequestMapping("/gestion/api")
public class RevueApi {
    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final Personnes personnes;
    private final Journal journal;
    private final StringRedisTemplate redis;

    public RevueApi(JdbcTemplate jdbc, Acces acces, Personnes personnes, Journal journal, StringRedisTemplate redis) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.personnes = personnes;
        this.journal = journal;
        this.redis = redis;
    }

    @GetMapping("/revues")
    public List<Map<String, Object>> revues() {
        acces.exigerUne("revue:manage", "revue:decide");
        return jdbc.queryForList("SELECT r.id_revue AS id, r.libelle, r.ouverte_le, r.echeance, r.cloturee_le, COUNT(l.id_ligne) AS lignes, "
                + "SUM(l.decision = 'a_faire') AS a_faire, SUM(l.decision = 'retirer') AS retraits, SUM(l.applique_le IS NOT NULL) AS appliques "
                + "FROM revue_acces r LEFT JOIN revue_ligne l ON l.id_revue = r.id_revue GROUP BY r.id_revue ORDER BY r.ouverte_le DESC");
    }

    public record NouvelleRevue(@NotBlank @Size(max = 80) String libelle, @NotNull LocalDate echeance) {}

    /** Ouvre une campagne : une ligne par salarié actif et par groupe détenu, confiée à son manager. */
    @PostMapping("/revues")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> ouvrir(@Valid @RequestBody NouvelleRevue b) {
        Principal p = acces.exiger("revue:manage");
        jdbc.update("INSERT INTO revue_acces (libelle, ouverte_le, echeance) VALUES (?,?,?)", Textes.propre(b.libelle(), 80), LocalDate.now(ZoneOffset.UTC), b.echeance());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        int n = jdbc.update("INSERT INTO revue_ligne (id_revue, id_user, id_groupe, id_reviseur) SELECT ?, gd.id_user, gd.id_groupe, u.id_manager "
                + "FROM groupe_detenu gd JOIN utilisateur u ON u.id_user = gd.id_user WHERE u.statut_ad = 'actif' AND u.id_manager IS NOT NULL", id);
        journal.ecrire(p.email(), "revue.ouverte", "revue_acces", id, Map.of("lignes", n));
        return Map.of("id", id, "lignes", n);
    }

    @GetMapping("/revues/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        Principal p = acces.exigerUne("revue:manage", "revue:decide");
        List<Object> args = new ArrayList<>(List.of(id));
        String filtre = "";
        if (!p.peut("revue:manage")) {
            filtre = " AND l.id_reviseur = ?";
            args.add(personnes.fiche(p).id());
        }
        Map<String, Object> r = new LinkedHashMap<>();
        List<Map<String, Object>> rv = jdbc.queryForList("SELECT id_revue AS id, libelle, ouverte_le, echeance, cloturee_le FROM revue_acces WHERE id_revue = ?", id);
        if (rv.isEmpty()) throw Refus.introuvable("Revue");
        r.putAll(rv.get(0));
        r.put("lignes", jdbc.queryForList("SELECT l.id_ligne AS id, CONCAT(u.prenom, ' ', u.nom) AS personne, u.poste, g.libelle AS groupe, g.sensible, "
                + "l.decision, l.decide_le, l.applique_le, l.resultat, CONCAT(m.prenom, ' ', m.nom) AS reviseur, "
                + "EXISTS (SELECT 1 FROM profil_groupe pg JOIN profil_metier pm ON pm.id_profil = pg.id_profil WHERE pm.libelle_poste = u.poste "
                + "AND pm.id_dept = u.id_dept AND pg.id_groupe = l.id_groupe) AS dans_profil FROM revue_ligne l JOIN utilisateur u ON u.id_user = l.id_user "
                + "JOIN groupe_annuaire g ON g.id_groupe = l.id_groupe JOIN utilisateur m ON m.id_user = l.id_reviseur WHERE l.id_revue = ?" + filtre
                + " ORDER BY u.nom, g.libelle", args.toArray()));
        return r;
    }

    public record Decision(@NotBlank @Pattern(regexp = "^(garder|retirer)$") String decision) {}

    @PostMapping("/revues/{id}/lignes/{ligne}")
    @Transactional
    public Map<String, Object> decider(@PathVariable long id, @PathVariable long ligne, @Valid @RequestBody Decision b) {
        Principal p = acces.exiger("revue:decide");
        var moi = personnes.fiche(p);
        int n = jdbc.update("UPDATE revue_ligne l JOIN revue_acces r ON r.id_revue = l.id_revue SET l.decision = ?, l.decide_le = UTC_TIMESTAMP() "
                + "WHERE l.id_ligne = ? AND l.id_revue = ? AND l.id_reviseur = ? AND r.cloturee_le IS NULL AND l.applique_le IS NULL", b.decision(), ligne, id, moi.id());
        if (n == 0) throw Refus.interdit("Cette ligne n'est pas à vous, ou la revue est close.");
        journal.ecrire(p.email(), "revue.decision", "revue_ligne", ligne, Map.of("decision", b.decision()));
        return Map.of("id", ligne, "decision", b.decision());
    }

    @PostMapping("/revues/{id}/cloturer")
    @Transactional
    public Map<String, Object> cloturer(@PathVariable long id) {
        Principal p = acces.exiger("revue:manage");
        int n = jdbc.update("UPDATE revue_acces SET cloturee_le = UTC_DATE() WHERE id_revue = ? AND cloturee_le IS NULL", id);
        if (n == 0) throw Refus.conflit("Revue introuvable ou déjà close.");
        Integer restantes = jdbc.queryForObject("SELECT COUNT(*) FROM revue_ligne WHERE id_revue = ? AND decision = 'a_faire'", Integer.class, id);
        journal.ecrire(p.email(), "revue.close", "revue_acces", id, Map.of("sans_decision", restantes));
        return Map.of("id", id, "sans_decision", restantes);
    }

    // ------------------------------------------------------------------ rapprochement
    @GetMapping("/ecarts")
    public List<Map<String, Object>> ecarts(@RequestParam(defaultValue = "true") boolean ouverts) {
        acces.exiger("acces:read");
        return jdbc.queryForList("SELECT e.id_ecart AS id, e.type_ecart, e.login_ad, CONCAT(u.prenom, ' ', u.nom) AS personne, e.detail, e.trouve_le, "
                + "e.traite_le, e.traite_par FROM ecart_rapprochement e LEFT JOIN utilisateur u ON u.id_user = e.id_user "
                + (ouverts ? "WHERE e.traite_le IS NULL " : "") + "ORDER BY FIELD(e.type_ecart, 'groupe_interdit', 'parti_mais_actif', 'compte_orphelin', "
                + "'groupe_hors_profil', 'compte_manquant'), e.trouve_le DESC LIMIT 500");
    }

    @PostMapping("/ecarts/{id}/traiter")
    @Transactional
    public Map<String, Object> traiter(@PathVariable long id) {
        Principal p = acces.exiger("acces:approve");
        int n = jdbc.update("UPDATE ecart_rapprochement SET traite_le = UTC_TIMESTAMP(), traite_par = ? WHERE id_ecart = ? AND traite_le IS NULL", p.email(), id);
        if (n == 0) throw Refus.introuvable("Écart");
        journal.ecrire(p.email(), "ecart.traite", "ecart_rapprochement", id, Map.of());
        return Map.of("id", id);
    }

    /** Demande au connecteur un relevé immédiat (sinon il en fait un toutes les 5 minutes). */
    @PostMapping("/annuaire/releve")
    public Map<String, Object> demanderReleve() {
        Principal p = acces.exiger("acces:read");
        redis.opsForValue().set("annuaire:releve_demande", "1", java.time.Duration.ofMinutes(10));
        journal.ecrire(p.email(), "annuaire.releve_demande", "annuaire", null, Map.of());
        return Map.of("demande", true);
    }

    @GetMapping("/annuaire/etat")
    public Map<String, Object> etatAnnuaire() {
        acces.exiger("acces:read");
        String vu = redis.opsForValue().get("annuaire:connecteur_vu");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("connecteur_vu_le", vu);
        r.put("dernier_releve", jdbc.queryForObject("SELECT MAX(releve_le) FROM groupe_detenu", Object.class));
        r.put("etapes_en_attente", jdbc.queryForObject("SELECT COUNT(*) FROM etape_automatisation e JOIN demande_acces d ON d.id_demande = e.id_demande "
                + "WHERE d.etat = 'en_cours' AND e.statut IN ('a_faire','echec')", Long.class));
        return r;
    }

    // ------------------------------------------------------------------ journal
    @GetMapping("/journal")
    public List<Journal.Entree> lireJournal(@RequestParam(defaultValue = "100") int limite, @RequestParam(required = false) String entite,
                                            @RequestParam(required = false) String cible) {
        acces.exiger("gestion:audit");
        if (entite != null && !entite.matches("^[a-z_]{1,60}$")) throw Refus.invalide("Entité invalide.");
        return journal.dernieres(limite, entite, cible);
    }

    @GetMapping("/journal/verifier")
    public Map<String, Object> verifierJournal() {
        Principal p = acces.exiger("gestion:audit");
        var r = journal.verifier();
        return r;
    }
}
