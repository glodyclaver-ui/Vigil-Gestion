package fr.vigil.gestion.licences;

import fr.vigil.gestion.commun.ChiffrementLicence;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.parc.Parc;
import fr.vigil.gestion.personnes.Personnes;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.DoubleValidation;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Licences : sièges utilisés / achetés, échéances, affectation à une personne ou à un poste.
 * La clé produit est chiffrée (AES-256-GCM) ; la révéler est une action critique (code + visage), journalisée.
 */
@RestController
@RequestMapping("/gestion/api/licences")
public class LicencesApi {
    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final DoubleValidation dv;
    private final Personnes personnes;
    private final Parc parc;
    private final ChiffrementLicence chiffrement;
    private final Journal journal;

    public LicencesApi(JdbcTemplate jdbc, Acces acces, DoubleValidation dv, Personnes personnes, Parc parc,
                       ChiffrementLicence chiffrement, Journal journal) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.dv = dv;
        this.personnes = personnes;
        this.parc = parc;
        this.chiffrement = chiffrement;
        this.journal = journal;
    }

    @GetMapping
    public List<Map<String, Object>> liste() {
        acces.exiger("lic:read");
        return jdbc.queryForList("SELECT l.id_lic AS id, l.logiciel, l.type_licence, l.mode_attribution, l.nb_postes_max, l.cout_annuel_ht, "
                + "l.date_expiration, (l.cle_produit_chiffree IS NOT NULL) AS a_une_cle, v.postes_utilises, v.ecart, v.jours_avant_echeance, "
                + "CASE WHEN v.ecart > 0 THEN 'depassement' WHEN v.jours_avant_echeance < 0 THEN 'expiree' "
                + "WHEN v.jours_avant_echeance <= 60 THEN 'echeance_proche' WHEN v.postes_utilises < l.nb_postes_max * 0.7 THEN 'sous_utilisee' "
                + "ELSE 'conforme' END AS conformite FROM licence l JOIN v_licence_utilisation v ON v.id_lic = l.id_lic ORDER BY l.logiciel");
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        acces.exiger("lic:read");
        List<Map<String, Object>> l = jdbc.queryForList("SELECT l.id_lic AS id, l.logiciel, l.type_licence, l.mode_attribution, l.nb_postes_max, "
                + "l.cout_annuel_ht, l.date_expiration, (l.cle_produit_chiffree IS NOT NULL) AS a_une_cle, v.postes_utilises, v.ecart "
                + "FROM licence l JOIN v_licence_utilisation v ON v.id_lic = l.id_lic WHERE l.id_lic = ?", id);
        if (l.isEmpty()) throw Refus.introuvable("Licence");
        Map<String, Object> r = new LinkedHashMap<>(l.get(0));
        r.put("affectations", jdbc.queryForList("SELECT a.id_affectation AS id, a.date_debut, e.code_court AS equipement, "
                + "CONCAT(u.prenom, ' ', u.nom) AS personne, BIN_TO_UUID(u.uuid_public, 1) AS personne_id, u.statut_ad "
                + "FROM affectation_licence a LEFT JOIN equipement e ON e.id_equip = a.id_equip LEFT JOIN utilisateur u ON u.id_user = a.id_user "
                + "WHERE a.id_lic = ? AND a.date_fin IS NULL ORDER BY a.date_debut", id));
        return r;
    }

    public record NouvelleLicence(@NotBlank @Size(max = 120) String logiciel, @NotBlank @Pattern(regexp = "^(abonnement|perpetuelle)$") String typeLicence,
                                  @NotBlank @Pattern(regexp = "^(par_personne|par_poste)$") String modeAttribution,
                                  @Min(1) @Max(1000000) int nbPostesMax, @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal coutAnnuelHt,
                                  LocalDate dateExpiration, @Size(max = 200) String cleProduit) {}

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creer(@Valid @RequestBody NouvelleLicence b) {
        Principal p = acces.exiger("lic:write");
        if ("abonnement".equals(b.typeLicence()) && b.dateExpiration() == null) throw Refus.invalide("Un abonnement a une date d'échéance.");
        jdbc.update("INSERT INTO licence (logiciel, type_licence, mode_attribution, nb_postes_max, cout_annuel_ht, date_expiration) VALUES (?,?,?,?,?,?)",
                Textes.propre(b.logiciel(), 120), b.typeLicence(), b.modeAttribution(), b.nbPostesMax(), b.coutAnnuelHt(), b.dateExpiration());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        if (b.cleProduit() != null && !b.cleProduit().isBlank()) {
            jdbc.update("UPDATE licence SET cle_produit_chiffree = ?, id_cle_chiffrement = ? WHERE id_lic = ?",
                    chiffrement.chiffrer(b.cleProduit().strip(), id), chiffrement.idCle(), id);
        }
        journal.ecrire(p.email(), "licence.creee", "licence", id, Map.of("logiciel", b.logiciel(), "postes", b.nbPostesMax()));
        return Map.of("id", id);
    }

    public record Modif(@Min(1) @Max(1000000) Integer nbPostesMax, LocalDate dateExpiration,
                        @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal coutAnnuelHt) {}

    /** Renouvellement ou achat de sièges. */
    @PatchMapping("/{id}")
    @Transactional
    public Map<String, Object> modifier(@PathVariable long id, @Valid @RequestBody Modif b) {
        Principal p = acces.exiger("lic:write");
        int n = jdbc.update("UPDATE licence SET nb_postes_max = COALESCE(?, nb_postes_max), date_expiration = COALESCE(?, date_expiration), "
                + "cout_annuel_ht = COALESCE(?, cout_annuel_ht) WHERE id_lic = ?", b.nbPostesMax(), b.dateExpiration(), b.coutAnnuelHt(), id);
        if (n == 0) throw Refus.introuvable("Licence");
        Map<String, Object> d = new HashMap<>();
        if (b.nbPostesMax() != null) d.put("postes", b.nbPostesMax());
        if (b.dateExpiration() != null) d.put("expiration", b.dateExpiration().toString());
        journal.ecrire(p.email(), "licence.modifiee", "licence", id, d);
        return Map.of("id", id);
    }

    public record Affecter(String personne, String equipement) {}

    /** Affecte un siège. Refuse au-delà du nombre acheté (pas de dépassement silencieux). */
    @PostMapping("/{id}/affectations")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> affecter(@PathVariable long id, @RequestBody Affecter b) {
        Principal p = acces.exiger("lic:write");
        Map<String, Object> l = jdbc.query("SELECT mode_attribution, nb_postes_max, date_expiration FROM licence WHERE id_lic = ? FOR UPDATE",
                rs -> rs.next() ? Map.of("mode", rs.getString(1), "max", rs.getInt(2)) : null, id);
        if (l == null) throw Refus.introuvable("Licence");
        Integer utilises = jdbc.queryForObject("SELECT COUNT(*) FROM affectation_licence WHERE id_lic = ? AND date_fin IS NULL", Integer.class, id);
        if (utilises != null && utilises >= (Integer) l.get("max")) throw Refus.conflit("Plus aucun siège disponible : achetez des sièges avant d'affecter.");
        Long idUser = null;
        Long idEquip = null;
        String cible;
        if ("par_personne".equals(l.get("mode"))) {
            if (b.personne() == null) throw Refus.invalide("Cette licence s'affecte à une personne.");
            var f = personnes.parUuid(b.personne());
            if ("parti".equals(f.statutAd())) throw Refus.conflit("Cette personne a quitté l'entreprise.");
            idUser = f.id();
            cible = f.matricule();
        } else {
            if (b.equipement() == null) throw Refus.invalide("Cette licence s'affecte à un poste.");
            var e = parc.parCode(b.equipement());
            idEquip = e.id();
            cible = e.code();
        }
        Integer deja = jdbc.queryForObject("SELECT COUNT(*) FROM affectation_licence WHERE id_lic = ? AND date_fin IS NULL AND (id_user <=> ? AND id_equip <=> ?)",
                Integer.class, id, idUser, idEquip);
        if (deja != null && deja > 0) throw Refus.conflit("Déjà affectée.");
        jdbc.update("INSERT INTO affectation_licence (id_lic, id_equip, id_user, date_debut) VALUES (?,?,?,?)", id, idEquip, idUser, LocalDate.now());
        journal.ecrire(p.email(), "licence.affectee", "licence", id, Map.of("a", cible));
        return Map.of("id", jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
    }

    @DeleteMapping("/{id}/affectations/{aff}")
    @Transactional
    public Map<String, Object> liberer(@PathVariable long id, @PathVariable long aff) {
        Principal p = acces.exiger("lic:write");
        int n = jdbc.update("UPDATE affectation_licence SET date_fin = ? WHERE id_affectation = ? AND id_lic = ? AND date_fin IS NULL", LocalDate.now(), aff, id);
        if (n == 0) throw Refus.introuvable("Affectation");
        journal.ecrire(p.email(), "licence.liberee", "licence", id, Map.of("affectation", aff));
        return Map.of("libere", true);
    }

    /** Révéler la clé produit : permission dédiée + double validation (code + visage) + journal. */
    @PostMapping("/{id}/cle")
    @Transactional
    public Map<String, Object> reveler(@PathVariable long id) {
        Principal p = acces.exiger("lic:reveal");
        Map<String, Object> l = jdbc.query("SELECT cle_produit_chiffree, id_cle_chiffrement FROM licence WHERE id_lic = ?",
                rs -> rs.next() ? (rs.getBytes(1) == null ? Map.of() : Map.of("blob", rs.getBytes(1), "kid", rs.getString(2))) : null, id);
        if (l == null) throw Refus.introuvable("Licence");
        if (l.isEmpty()) throw Refus.conflit("Aucune clé produit enregistrée.");
        dv.consommer(p, "lic:reveal", String.valueOf(id));
        String cle = chiffrement.dechiffrer((byte[]) l.get("blob"), (String) l.get("kid"), id);
        journal.ecrire(p.email(), "licence.cle_revelee", "licence", id, Map.of());
        return Map.of("cle_produit", cle);
    }
}
