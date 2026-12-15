package fr.vigil.gestion.acces;

import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.personnes.Personnes;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.DoubleValidation;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Demandes d'arrivée, de changement et de départ, avec le circuit des quatre yeux :
 * les RH demandent, le manager de la personne valide, l'informatique approuve (code + visage) si un groupe
 * sensible est en jeu ou si le départ est immédiat. Personne ne valide ni n'approuve sa propre demande
 * (vérifié ici ET par la base).
 */
@RestController
@RequestMapping("/gestion/api/demandes")
public class DemandesApi {
    private static final char[] ALPHA = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom ALEA = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final DoubleValidation dv;
    private final Personnes personnes;
    private final Journal journal;
    private final Automatisation auto;
    private final byte[] cleCodes;
    private final org.springframework.transaction.support.TransactionTemplate tx;

    public DemandesApi(JdbcTemplate jdbc, Acces acces, DoubleValidation dv, Personnes personnes, Journal journal, Automatisation auto, VigilProperties props,
                       org.springframework.transaction.support.TransactionTemplate tx) {
        this.tx = tx;
        this.jdbc = jdbc;
        this.acces = acces;
        this.dv = dv;
        this.personnes = personnes;
        this.journal = journal;
        this.auto = auto;
        if (props.activationHmacKey() == null || props.activationHmacKey().length() < 32) {
            throw new IllegalStateException("ACTIVATION_HMAC_KEY manquante ou trop courte (32 caractères minimum).");
        }
        this.cleCodes = props.activationHmacKey().getBytes(StandardCharsets.UTF_8);
    }

    static String empreinte(byte[] cle, long idUser, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(cle, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((idUser + ":" + code.toUpperCase(Locale.ROOT).replace("-", "")).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String COLONNES = "SELECT d.reference, d.type_demande, d.etat, d.date_effet, d.depart_immediat, d.motif, d.cree_le, "
            + "BIN_TO_UUID(c.uuid_public, 1) AS personne_id, CONCAT(c.prenom, ' ', c.nom) AS personne, c.matricule, c.login_ad, "
            + "p.libelle_poste AS profil, dp.nom_dept AS service, CONCAT(r.prenom, ' ', r.nom) AS demandeur, CONCAT(v.prenom, ' ', v.nom) AS valideur, "
            + "CONCAT(a.prenom, ' ', a.nom) AS approbateur, CONCAT(m.prenom, ' ', m.nom) AS manager, BIN_TO_UUID(m.uuid_public, 1) AS manager_id, "
            + "(SELECT COUNT(*) FROM profil_groupe pg JOIN groupe_annuaire g ON g.id_groupe = pg.id_groupe WHERE pg.id_profil = d.id_profil_cible AND g.sensible) AS groupes_sensibles "
            + "FROM demande_acces d JOIN utilisateur c ON c.id_user = d.id_concerne LEFT JOIN profil_metier p ON p.id_profil = d.id_profil_cible "
            + "LEFT JOIN departement dp ON dp.id_dept = p.id_dept JOIN utilisateur r ON r.id_user = d.id_demandeur "
            + "LEFT JOIN utilisateur v ON v.id_user = d.id_valideur LEFT JOIN utilisateur a ON a.id_user = d.id_approbateur "
            + "LEFT JOIN utilisateur m ON m.id_user = c.id_manager ";

    @GetMapping
    public List<Map<String, Object>> liste(@RequestParam(required = false) String etat) {
        Principal p = acces.exigerUne("acces:read", "acces:request", "acces:validate");
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(COLONNES + "WHERE 1=1");
        if (!p.peut("acces:read") && !p.peut("acces:request")) {          // un manager ne voit que son équipe
            sql.append(" AND c.id_manager = ?");
            args.add(personnes.fiche(p).id());
        }
        if (etat != null && !etat.isBlank()) {
            if (!etat.matches("^(brouillon|a_valider|a_approuver_it|validee|en_cours|faite|en_erreur|refusee)$")) throw Refus.invalide("État inconnu.");
            sql.append(" AND d.etat = ?");
            args.add(etat);
        }
        sql.append(" ORDER BY FIELD(d.etat, 'en_erreur', 'a_approuver_it', 'a_valider', 'en_cours', 'validee', 'brouillon', 'faite', 'refusee'), d.date_effet LIMIT 500");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    record Ligne(long id, long concerne, long demandeur, Long valideur, String etat, String type, Long profil, boolean immediat, Long manager) {}

    private Ligne ligne(String ref, boolean verrou) {
        List<Ligne> l = jdbc.query("SELECT d.id_demande, d.id_concerne, d.id_demandeur, d.id_valideur, d.etat, d.type_demande, d.id_profil_cible, "
                + "d.depart_immediat, c.id_manager FROM demande_acces d JOIN utilisateur c ON c.id_user = d.id_concerne WHERE d.reference = ?"
                + (verrou ? " FOR UPDATE" : ""), (rs, i) -> new Ligne(rs.getLong(1), rs.getLong(2), rs.getLong(3), (Long) rs.getObject(4, Long.class),
                rs.getString(5), rs.getString(6), (Long) rs.getObject(7, Long.class), rs.getBoolean(8), (Long) rs.getObject(9, Long.class)), ref);
        if (l.isEmpty()) throw Refus.introuvable("Demande");
        return l.get(0);
    }

    @GetMapping("/{ref}")
    public Map<String, Object> detail(@PathVariable String ref) {
        Principal p = acces.exigerUne("acces:read", "acces:request", "acces:validate");
        Ligne l = ligne(ref, false);
        if (!p.peut("acces:read") && !p.peut("acces:request")) {
            var moi = personnes.fiche(p);
            if (l.manager() == null || l.manager() != moi.id()) throw Refus.introuvable("Demande");
        }
        Map<String, Object> r = new LinkedHashMap<>(jdbc.queryForMap(COLONNES + "WHERE d.id_demande = ?", l.id()));
        r.put("etapes", jdbc.queryForList("SELECT ordre, action, statut, tentatives, executee_le, resultat FROM etape_automatisation "
                + "WHERE id_demande = ? ORDER BY ordre", l.id()));
        if (l.profil() != null) {
            r.put("groupes", jdbc.queryForList("SELECT g.libelle, g.dn_groupe AS dn, g.sensible FROM profil_groupe pg JOIN groupe_annuaire g "
                    + "ON g.id_groupe = pg.id_groupe WHERE pg.id_profil = ? ORDER BY g.libelle", l.profil()));
        }
        r.put("code_genere", jdbc.queryForObject("SELECT COUNT(*) FROM code_activation WHERE id_user = ?", Integer.class, l.concerne()) > 0);
        return r;
    }

    public record NouvelleDemande(@NotBlank @Pattern(regexp = "^(arrivee|changement|depart)$") String type, @NotBlank String personne, Long profil,
                                  @NotNull LocalDate dateEffet, boolean departImmediat, @Size(max = 255) String motif,
                                  @NotBlank @Pattern(regexp = "^[0-9a-fA-F-]{36}$") String cleIdempotence) {}

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creer(@Valid @RequestBody NouvelleDemande b) {
        Principal p = acces.exiger("acces:request");
        var moi = personnes.fiche(p);
        // rejouer la même requête (double clic, réseau coupé) renvoie la demande existante
        List<String> deja = jdbc.queryForList("SELECT reference FROM demande_acces WHERE cle_idempotence = ?", String.class, b.cleIdempotence());
        if (!deja.isEmpty()) return Map.of("reference", deja.get(0), "deja_existante", true);
        var f = personnes.parUuid(b.personne());
        if (f.id() == moi.id()) throw Refus.conflit("Quatre yeux : on ne fait pas de demande pour soi-même.");
        if (b.departImmediat() && !"depart".equals(b.type())) throw Refus.invalide("Seul un départ peut être immédiat.");
        if ("depart".equals(b.type()) && b.profil() != null) throw Refus.invalide("Un départ ne cible aucun profil.");
        if (!"depart".equals(b.type())) {
            if (b.profil() == null) throw Refus.invalide("Choisissez le profil métier.");
            Boolean valide = jdbc.query("SELECT valide_par_it FROM profil_metier WHERE id_profil = ?", rs -> rs.next() ? rs.getBoolean(1) : null, b.profil());
            if (valide == null) throw Refus.invalide("Profil inconnu.");
            if (!valide) throw Refus.conflit("Ce profil n'a pas encore été validé par l'informatique.");
        }
        if (!b.departImmediat() && b.dateEffet().isBefore(LocalDate.now(ZoneOffset.UTC))) throw Refus.invalide("La date d'effet est passée.");
        if ("arrivee".equals(b.type()) && !"a_creer".equals(f.statutAd())) throw Refus.conflit("Cette personne a déjà un compte.");
        if (!"arrivee".equals(b.type()) && ("parti".equals(f.statutAd()) || "a_creer".equals(f.statutAd()))) throw Refus.conflit("Cette personne n'a pas de compte actif.");
        if (!"depart".equals(b.type()) && f.idManager() == null) throw Refus.conflit("Indiquez d'abord le manager de cette personne (il valide la demande).");
        Integer ouvertes = jdbc.queryForObject("SELECT COUNT(*) FROM demande_acces WHERE id_concerne = ? AND etat NOT IN ('faite','refusee')", Integer.class, f.id());
        if (ouvertes != null && ouvertes > 0) throw Refus.conflit("Une demande est déjà en cours pour cette personne.");

        String etat = b.departImmediat() ? "a_approuver_it" : "a_valider";
        LocalDate effet = b.departImmediat() ? LocalDate.now(ZoneOffset.UTC) : b.dateEffet();
        int annee = LocalDate.now(ZoneOffset.UTC).getYear();
        for (int essai = 0; ; essai++) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM demande_acces WHERE reference LIKE ?", Integer.class, "DA-" + annee + "-%");
            String ref = String.format("DA-%d-%04d", annee, (n == null ? 0 : n) + 1 + essai);
            try {
                jdbc.update("INSERT INTO demande_acces (reference, type_demande, etat, id_concerne, id_profil_cible, id_demandeur, date_effet, depart_immediat, "
                        + "motif, cle_idempotence) VALUES (?,?,?,?,?,?,?,?,?,?)", ref, b.type(), etat, f.id(), b.profil(), moi.id(), effet, b.departImmediat(),
                        Textes.propre(b.motif(), 255), b.cleIdempotence().toLowerCase(Locale.ROOT));
                journal.ecrire(p.email(), "demande.creee", "demande_acces", ref, Map.of("type", b.type(), "personne", f.matricule(), "immediat", b.departImmediat()));
                return Map.of("reference", ref, "etat", etat);
            } catch (DuplicateKeyException e) {
                if (essai > 5) throw e;
            }
        }
    }

    /** Validation par le manager de la personne concernée. */
    @PostMapping("/{ref}/valider")
    @Transactional
    public Map<String, Object> valider(@PathVariable String ref) {
        Principal p = acces.exiger("acces:validate");
        var moi = personnes.fiche(p);
        Ligne l = ligne(ref, true);
        if (!"a_valider".equals(l.etat())) throw Refus.conflit("Cette demande n'attend pas de validation.");
        if (l.manager() == null || l.manager() != moi.id()) throw Refus.interdit("Seul le manager de la personne valide cette demande.");
        if (l.demandeur() == moi.id()) throw Refus.conflit("Quatre yeux : on ne valide pas sa propre demande.");
        Integer sensibles = l.profil() == null ? 0 : jdbc.queryForObject("SELECT COUNT(*) FROM profil_groupe pg JOIN groupe_annuaire g ON g.id_groupe = pg.id_groupe "
                + "WHERE pg.id_profil = ? AND g.sensible", Integer.class, l.profil());
        String etat = sensibles != null && sensibles > 0 ? "a_approuver_it" : "validee";
        jdbc.update("UPDATE demande_acces SET etat = ?, id_valideur = ? WHERE id_demande = ?", etat, moi.id(), l.id());
        journal.ecrire(p.email(), "demande.validee", "demande_acces", ref, Map.of("suite", etat));
        return Map.of("reference", ref, "etat", etat);
    }

    /** Approbation par l'informatique : groupes sensibles ou départ immédiat. Action critique (code + visage). */
    @PostMapping("/{ref}/approuver")
    public Map<String, Object> approuver(@PathVariable String ref) {
        Map<String, Object> r = tx.execute(s -> approuverTx(ref));
        if (Boolean.TRUE.equals(r.get("immediat"))) {
            Ligne l = ligne(ref, false);
            auto.planifier(l.id());     // départ immédiat : on n'attend pas le prochain tour
            auto.avancer(l.id());
        }
        return Map.of("reference", ref, "etat", ligne(ref, false).etat());
    }

    private Map<String, Object> approuverTx(String ref) {
        Principal p = acces.exiger("acces:approve");
        var moi = personnes.fiche(p);
        Ligne l = ligne(ref, true);
        if (!"a_approuver_it".equals(l.etat())) throw Refus.conflit("Cette demande n'attend pas d'approbation.");
        if (l.demandeur() == moi.id()) throw Refus.conflit("Quatre yeux : on n'approuve pas sa propre demande.");
        if (l.valideur() != null && l.valideur() == moi.id()) throw Refus.conflit("Quatre yeux : le valideur ne peut pas aussi approuver.");
        if (l.concerne() == moi.id()) throw Refus.conflit("On n'approuve pas une demande qui vous concerne.");
        dv.consommer(p, "acces:approve", ref);
        jdbc.update("UPDATE demande_acces SET etat = 'validee', id_approbateur = ? WHERE id_demande = ?", moi.id(), l.id());
        journal.ecrire(p.email(), "demande.approuvee", "demande_acces", ref, Map.of("immediat", l.immediat()));
        return Map.of("immediat", l.immediat());
    }

    public record Refuser(@NotBlank @Size(max = 255) String motif) {}

    @PostMapping("/{ref}/refuser")
    @Transactional
    public Map<String, Object> refuser(@PathVariable String ref, @Valid @RequestBody Refuser b) {
        Principal p = acces.exigerUne("acces:validate", "acces:approve");
        var moi = personnes.fiche(p);
        Ligne l = ligne(ref, true);
        boolean manager = "a_valider".equals(l.etat()) && l.manager() != null && l.manager() == moi.id() && p.peut("acces:validate");
        boolean it = "a_approuver_it".equals(l.etat()) && p.peut("acces:approve");
        if (!manager && !it) throw Refus.interdit("Vous ne pouvez pas refuser cette demande à ce stade.");
        jdbc.update("UPDATE demande_acces SET etat = 'refusee', motif = ? WHERE id_demande = ?", Textes.propre(b.motif(), 255), l.id());
        journal.ecrire(p.email(), "demande.refusee", "demande_acces", ref, Map.of("motif", Textes.propre(b.motif(), 255)));
        return Map.of("reference", ref, "etat", "refusee");
    }

    /** Relancer une demande en erreur après correction (remet les tentatives de l'étape bloquée à zéro). */
    @PostMapping("/{ref}/relancer")
    @Transactional
    public Map<String, Object> relancer(@PathVariable String ref) {
        Principal p = acces.exiger("acces:approve");
        Ligne l = ligne(ref, true);
        if (!"en_erreur".equals(l.etat())) throw Refus.conflit("Cette demande n'est pas en erreur.");
        jdbc.update("UPDATE etape_automatisation SET statut = 'a_faire', tentatives = 0 WHERE id_demande = ? AND statut = 'echec'", l.id());
        jdbc.update("UPDATE demande_acces SET etat = 'en_cours' WHERE id_demande = ?", l.id());
        journal.ecrire(p.email(), "demande.relancee", "demande_acces", ref, Map.of());
        return Map.of("reference", ref, "etat", "en_cours");
    }

    /**
     * Code d'activation remis en main propre par le manager au nouvel arrivant (D16). Affiché UNE fois ;
     * seule son empreinte (HMAC) est gardée. 5 essais, valable 7 jours après la date d'arrivée.
     */
    @PostMapping("/{ref}/code")
    @Transactional
    public Map<String, Object> code(@PathVariable String ref) {
        Principal p = acces.exiger("acces:validate");
        var moi = personnes.fiche(p);
        Ligne l = ligne(ref, true);
        if (!"arrivee".equals(l.type()) || !"en_cours".equals(l.etat())) throw Refus.conflit("Le code se génère pour une arrivée en cours.");
        if (l.manager() == null || l.manager() != moi.id()) throw Refus.interdit("Seul le manager du nouvel arrivant génère son code.");
        Integer compteCree = jdbc.queryForObject("SELECT COUNT(*) FROM etape_automatisation WHERE id_demande = ? AND action = 'creer_compte' AND statut = 'faite'",
                Integer.class, l.id());
        if (compteCree == null || compteCree == 0) throw Refus.conflit("Le compte n'est pas encore créé dans l'annuaire : patientez.");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == 4) s.append('-');
            s.append(ALPHA[ALEA.nextInt(ALPHA.length)]);
        }
        String code = s.toString();
        LocalDate effet = jdbc.queryForObject("SELECT date_effet FROM demande_acces WHERE id_demande = ?", LocalDate.class, l.id());
        LocalDate base = effet.isAfter(LocalDate.now(ZoneOffset.UTC)) ? effet : LocalDate.now(ZoneOffset.UTC);
        LocalDateTime expire = base.plusDays(7).atTime(23, 59);
        jdbc.update("INSERT INTO code_activation (id_user, empreinte, expire_le) VALUES (?,?,?) ON DUPLICATE KEY UPDATE empreinte = VALUES(empreinte), "
                + "expire_le = VALUES(expire_le), essais = 0, utilise_le = NULL", l.concerne(), empreinte(cleCodes, l.concerne(), code), expire);
        journal.ecrire(p.email(), "activation.code_genere", "demande_acces", ref, Map.of());
        String login = jdbc.queryForObject("SELECT login_ad FROM utilisateur WHERE id_user = ?", String.class, l.concerne());
        return Map.of("code", code, "identifiant", login, "expire_le", expire.toString());
    }
}
