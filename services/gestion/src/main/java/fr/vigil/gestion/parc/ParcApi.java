package fr.vigil.gestion.parc;

import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.commun.Qr;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.personnes.Personnes;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.DoubleValidation;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Parc : modèles, commandes, équipements, attributions, étiquettes QR, garanties et valeur. */
@RestController
@RequestMapping("/gestion/api")
public class ParcApi {
    static final Set<String> STATUTS = Set.of("commande", "en_stock", "attribue", "attente_restitution", "maintenance", "perdu_vole", "rebut");
    static final Set<String> ETATS = Set.of("neuf", "bon", "use", "abime");
    static final Set<String> TYPES = Set.of("portable", "fixe", "ecran", "serveur", "imprimante", "telephone", "reseau", "autre");

    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final DoubleValidation dv;
    private final Personnes personnes;
    private final Parc parc;
    private final Journal journal;
    private final String urlPublique;

    public ParcApi(JdbcTemplate jdbc, Acces acces, DoubleValidation dv, Personnes personnes, Parc parc, Journal journal, VigilProperties props) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.dv = dv;
        this.personnes = personnes;
        this.parc = parc;
        this.journal = journal;
        this.urlPublique = props.publicUrl().replaceAll("/+$", "");
    }

    // ------------------------------------------------------------------ modèles
    @GetMapping("/modeles")
    public List<Map<String, Object>> modeles() {
        acces.exigerUne("parc:read", "acces:read");
        return jdbc.queryForList("SELECT m.id_modele AS id, m.fabricant, m.reference, m.type_materiel, m.duree_garantie_mois, "
                + "(SELECT COUNT(*) FROM equipement e WHERE e.id_modele = m.id_modele AND e.statut = 'en_stock') AS en_stock "
                + "FROM modele m ORDER BY m.fabricant, m.reference");
    }

    public record NouveauModele(@NotBlank @Size(max = 60) String fabricant, @NotBlank @Size(max = 80) String reference,
                                @NotBlank String typeMateriel, @Min(0) @Max(120) int dureeGarantieMois) {}

    @PostMapping("/modeles")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creerModele(@Valid @RequestBody NouveauModele b) {
        Principal p = acces.exiger("parc:write");
        if (!TYPES.contains(b.typeMateriel())) throw Refus.invalide("Type de matériel inconnu.");
        jdbc.update("INSERT INTO modele (fabricant, reference, type_materiel, duree_garantie_mois) VALUES (?,?,?,?)",
                Textes.propre(b.fabricant(), 60), Textes.propre(b.reference(), 80), b.typeMateriel(), b.dureeGarantieMois());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        journal.ecrire(p.email(), "modele.cree", "modele", id, Map.of("fabricant", b.fabricant(), "reference", b.reference()));
        return Map.of("id", id);
    }

    // ------------------------------------------------------------------ commandes
    @GetMapping("/commandes")
    public List<Map<String, Object>> commandes() {
        acces.exiger("parc:read");
        return jdbc.queryForList("SELECT c.id_commande AS id, c.numero, c.fournisseur, c.date_commande, c.montant_ht, "
                + "COUNT(e.id_equip) AS nb_equipements, SUM(e.statut = 'commande') AS a_recevoir "
                + "FROM commande c LEFT JOIN equipement e ON e.id_commande = c.id_commande GROUP BY c.id_commande ORDER BY c.date_commande DESC");
    }

    public record LigneCommande(@NotNull Long idModele, @NotBlank @Size(max = 60) @Pattern(regexp = "^[A-Za-z0-9._/-]+$") String numSerie) {}

    public record NouvelleCommande(@NotBlank @Size(max = 30) @Pattern(regexp = "^[A-Za-z0-9._/-]+$") String numero,
                                   @NotBlank @Size(max = 120) String fournisseur, @NotNull LocalDate dateCommande,
                                   @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal montantHt,
                                   @NotEmpty @Size(max = 200) List<@Valid LigneCommande> lignes) {}

    /** Une commande crée ses équipements au statut « commande » (prix réparti, garantie calculée depuis le modèle). */
    @PostMapping("/commandes")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creerCommande(@Valid @RequestBody NouvelleCommande b) {
        Principal p = acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        jdbc.update("INSERT INTO commande (numero, fournisseur, date_commande, montant_ht) VALUES (?,?,?,?)",
                b.numero(), Textes.propre(b.fournisseur(), 120), b.dateCommande(), b.montantHt());
        Long idCommande = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        BigDecimal prix = b.montantHt().divide(BigDecimal.valueOf(b.lignes().size()), 2, java.math.RoundingMode.HALF_UP);
        List<String> codes = new ArrayList<>();
        for (LigneCommande l : b.lignes()) {
            codes.add(insererEquipement(l.idModele(), l.numSerie(), idCommande, b.dateCommande(), prix, "commande", null, auteur));
        }
        journal.ecrire(p.email(), "commande.creee", "commande", idCommande, Map.of("numero", b.numero(), "equipements", codes.size()));
        return Map.of("id", idCommande, "codes", codes);
    }

    /** Réception : les équipements commandés passent en stock (avec leur emplacement). */
    @PostMapping("/commandes/{id}/reception")
    @Transactional
    public Map<String, Object> reception(@PathVariable long id, @RequestBody(required = false) Map<String, String> b) {
        Principal p = acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        String emplacement = b == null ? null : Textes.propre(b.get("emplacement"), 120);
        List<String> codes = jdbc.queryForList("SELECT code_court FROM equipement WHERE id_commande = ? AND statut = 'commande' FOR UPDATE", String.class, id);
        if (codes.isEmpty()) throw Refus.conflit("Rien à recevoir pour cette commande.");
        for (String c : codes) {
            parc.changerStatut(parc.parCode(c), "en_stock", auteur, "Réception de commande", null);
            if (emplacement != null) jdbc.update("UPDATE equipement SET emplacement = ? WHERE code_court = ?", emplacement, c);
        }
        journal.ecrire(p.email(), "commande.recue", "commande", id, Map.of("equipements", codes.size()));
        return Map.of("recus", codes);
    }

    private String insererEquipement(long idModele, String numSerie, Long idCommande, LocalDate dateAchat, BigDecimal prix, String statut,
                                     String emplacement, long auteur) {
        Integer garantie = jdbc.query("SELECT duree_garantie_mois FROM modele WHERE id_modele = ?", rs -> rs.next() ? rs.getInt(1) : null, idModele);
        if (garantie == null) throw Refus.invalide("Modèle inconnu.");
        for (int essai = 0; essai < 5; essai++) {
            String code = Codes.nouveau();
            try {
                jdbc.update("INSERT INTO equipement (code_court, num_serie, id_modele, id_commande, statut, date_achat, fin_garantie, prix_achat_ht, emplacement) "
                        + "VALUES (?,?,?,?,?,?,?,?,?)", code, numSerie, idModele, idCommande, statut, dateAchat, dateAchat.plusMonths(garantie), prix, emplacement);
                Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
                jdbc.update("INSERT INTO historique_statut (id_equip, ancien_statut, nouveau_statut, par_user, motif) VALUES (?,?,?,?,?)",
                        id, null, statut, auteur, idCommande == null ? "Entrée au parc" : "Commande");
                return code;
            } catch (DuplicateKeyException e) {
                String m = String.valueOf(e.getMostSpecificCause().getMessage());
                if (m.contains("uq_equip_serie")) throw Refus.conflit("Le numéro de série " + numSerie + " est déjà au parc.");
                // collision de code court (rarissime) : on retire un code
            }
        }
        throw new IllegalStateException("Impossible de générer un code court unique.");
    }

    // ------------------------------------------------------------------ équipements
    public record NouvelEquipement(@NotNull Long idModele, @NotBlank @Size(max = 60) @Pattern(regexp = "^[A-Za-z0-9._/-]+$") String numSerie,
                                   @NotNull LocalDate dateAchat, @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal prixAchatHt,
                                   @Size(max = 120) String emplacement, @Size(max = 63) @Pattern(regexp = "^$|^[A-Za-z0-9-]+$") String hostname,
                                   boolean disqueChiffre) {}

    @PostMapping("/equipements")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creerEquipement(@Valid @RequestBody NouvelEquipement b) {
        Principal p = acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        String code = insererEquipement(b.idModele(), b.numSerie(), null, b.dateAchat(), b.prixAchatHt(), "en_stock", Textes.propre(b.emplacement(), 120), auteur);
        jdbc.update("UPDATE equipement SET hostname = NULLIF(?, ''), disque_chiffre = ? WHERE code_court = ?", b.hostname(), b.disqueChiffre(), code);
        journal.ecrire(p.email(), "equipement.cree", "equipement", code, Map.of("num_serie", b.numSerie()));
        return Map.of("code", code);
    }

    @GetMapping("/equipements")
    public List<Map<String, Object>> equipements(@RequestParam(required = false) String statut, @RequestParam(required = false) String q,
                                                 @RequestParam(required = false) String type, @RequestParam(required = false) Integer garantieJours) {
        acces.exiger("parc:read");
        StringBuilder sql = new StringBuilder("SELECT e.code_court AS code, e.num_serie, e.hostname, e.statut, e.emplacement, e.fin_garantie, "
                + "e.disque_chiffre, m.fabricant, m.reference, m.type_materiel, v.valeur_residuelle_ht, "
                + "CONCAT(u.prenom, ' ', u.nom) AS detenteur, BIN_TO_UUID(u.uuid_public, 1) AS detenteur_id, e.vu_sur_reseau, e.vu_le "
                + "FROM equipement e JOIN modele m ON m.id_modele = e.id_modele LEFT JOIN v_equipement_valeur v ON v.id_equip = e.id_equip "
                + "LEFT JOIN attribution a ON a.id_equip = e.id_equip AND a.date_fin IS NULL LEFT JOIN utilisateur u ON u.id_user = a.id_user WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (statut != null && !statut.isBlank()) {
            if (!STATUTS.contains(statut)) throw Refus.invalide("Statut inconnu.");
            sql.append(" AND e.statut = ?");
            args.add(statut);
        } else {
            sql.append(" AND e.statut <> 'rebut'");
        }
        if (type != null && !type.isBlank()) {
            if (!TYPES.contains(type)) throw Refus.invalide("Type inconnu.");
            sql.append(" AND m.type_materiel = ?");
            args.add(type);
        }
        if (garantieJours != null) {
            sql.append(" AND e.fin_garantie BETWEEN CURRENT_DATE AND DATE_ADD(CURRENT_DATE, INTERVAL ? DAY)");
            args.add(Math.max(0, Math.min(garantieJours, 3650)));
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + Textes.propre(q, 60).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            sql.append(" AND (e.code_court LIKE ? OR e.num_serie LIKE ? OR e.hostname LIKE ? OR m.reference LIKE ? OR u.nom LIKE ?)");
            for (int i = 0; i < 5; i++) args.add(like);
        }
        sql.append(" ORDER BY e.id_equip DESC LIMIT 1000");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    @GetMapping("/equipements/{code}")
    public Map<String, Object> equipement(@PathVariable String code) {
        acces.exiger("parc:read");
        var e = parc.parCode(code);
        Map<String, Object> r = new LinkedHashMap<>(jdbc.queryForMap("SELECT e.code_court AS code, BIN_TO_UUID(e.uuid_qr, 1) AS uuid, e.num_serie, e.hostname, "
                + "e.statut, e.date_achat, e.fin_garantie, e.prix_achat_ht, e.duree_amortissement_mois, e.emplacement, e.disque_chiffre, "
                + "e.vu_sur_reseau, e.vu_le, m.id_modele, m.fabricant, m.reference, m.type_materiel, c.numero AS commande, c.fournisseur, "
                + "v.valeur_residuelle_ht, v.jours_avant_fin_garantie FROM equipement e JOIN modele m ON m.id_modele = e.id_modele "
                + "LEFT JOIN commande c ON c.id_commande = e.id_commande LEFT JOIN v_equipement_valeur v ON v.id_equip = e.id_equip WHERE e.id_equip = ?", e.id()));
        r.put("attributions", jdbc.queryForList("SELECT CONCAT(u.prenom, ' ', u.nom) AS personne, BIN_TO_UUID(u.uuid_public, 1) AS personne_id, "
                + "a.date_debut, a.date_fin, a.etat_remise, a.bon_remise_signe, a.commentaire FROM attribution a JOIN utilisateur u ON u.id_user = a.id_user "
                + "WHERE a.id_equip = ? ORDER BY a.date_debut DESC, a.id_attrib DESC", e.id()));
        r.put("historique", jdbc.queryForList("SELECT h.ancien_statut, h.nouveau_statut, h.le, h.motif, h.certificat_effacement, "
                + "CONCAT(u.prenom, ' ', u.nom) AS par FROM historique_statut h JOIN utilisateur u ON u.id_user = h.par_user "
                + "WHERE h.id_equip = ? ORDER BY h.id_histo DESC", e.id()));
        r.put("licences", jdbc.queryForList("SELECT a.id_affectation AS id, l.logiciel, a.date_debut FROM affectation_licence a "
                + "JOIN licence l ON l.id_lic = a.id_lic WHERE a.id_equip = ? AND a.date_fin IS NULL", e.id()));
        r.put("tickets", jdbc.queryForList("SELECT id_ticket AS id, titre, priorite, statut, date_creation FROM ticket WHERE id_equip = ? "
                + "ORDER BY date_creation DESC LIMIT 20", e.id()));
        return r;
    }

    public record Attribuer(@NotBlank String personne, @NotBlank String etatRemise, boolean bonRemiseSigne, @Size(max = 255) String commentaire) {}

    @PostMapping("/equipements/{code}/attribuer")
    @Transactional
    public Map<String, Object> attribuer(@PathVariable String code, @Valid @RequestBody Attribuer b) {
        Principal p = acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        if (!ETATS.contains(b.etatRemise())) throw Refus.invalide("État inconnu.");
        var e = parc.parCode(code);
        var benef = personnes.parUuid(b.personne());
        if ("parti".equals(benef.statutAd())) throw Refus.conflit("Cette personne a quitté l'entreprise.");
        parc.attribuer(e, benef.id(), auteur, b.etatRemise(), b.bonRemiseSigne(), Textes.propre(b.commentaire(), 255));
        journal.ecrire(p.email(), "equipement.attribue", "equipement", code, Map.of("a", benef.matricule()));
        return Map.of("code", code, "statut", "attribue");
    }

    public record Restituer(@NotBlank String etat, @Size(max = 255) String commentaire) {}

    @PostMapping("/equipements/{code}/restituer")
    @Transactional
    public Map<String, Object> restituer(@PathVariable String code, @Valid @RequestBody Restituer b) {
        Principal p = acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        if (!ETATS.contains(b.etat())) throw Refus.invalide("État inconnu.");
        var e = parc.parCode(code);
        parc.restituer(e, auteur, b.etat(), Textes.propre(b.commentaire(), 255));
        // les licences « par poste » restent sur la machine ; rien à libérer ici
        journal.ecrire(p.email(), "equipement.restitue", "equipement", code, Map.of("etat", b.etat()));
        return Map.of("code", code, "statut", parc.parCode(code).statut());
    }

    public record Statut(@NotBlank String statut, @Size(max = 255) String motif, @Size(max = 120) String certificatEffacement) {}

    /** Changement de statut. La mise au rebut exige le certificat d'effacement ET la double validation (code + visage). */
    @PostMapping("/equipements/{code}/statut")
    @Transactional
    public Map<String, Object> statut(@PathVariable String code, @Valid @RequestBody Statut b) {
        if (!STATUTS.contains(b.statut())) throw Refus.invalide("Statut inconnu.");
        Principal p = "rebut".equals(b.statut()) ? acces.exiger("parc:dispose") : acces.exiger("parc:write");
        long auteur = personnes.fiche(p).id();
        var e = parc.parCode(code);
        if ("attribue".equals(b.statut())) throw Refus.invalide("Pour attribuer, utilisez « Attribuer » (il faut un bénéficiaire).");
        if ("attribue".equals(e.statut()) && !"perdu_vole".equals(b.statut()) && !"maintenance".equals(b.statut())) {
            throw Refus.conflit("Équipement attribué : faites d'abord la restitution.");
        }
        if ("rebut".equals(b.statut())) {
            if (b.certificatEffacement() == null || b.certificatEffacement().isBlank()) {
                throw Refus.invalide("Pas de mise au rebut sans certificat d'effacement des disques.");
            }
            dv.consommer(p, "parc:dispose", code);
        }
        if ("attribue".equals(e.statut())) {
            jdbc.update("UPDATE attribution SET date_fin = ?, commentaire = ? WHERE id_equip = ? AND date_fin IS NULL",
                    LocalDate.now(), "perdu_vole".equals(b.statut()) ? "Déclaré perdu ou volé" : "Mis en maintenance", e.id());
        }
        parc.changerStatut(e, b.statut(), auteur, Textes.propre(b.motif(), 255), Textes.propre(b.certificatEffacement(), 120));
        if ("rebut".equals(b.statut())) {
            jdbc.update("UPDATE affectation_licence SET date_fin = ? WHERE id_equip = ? AND date_fin IS NULL", LocalDate.now(), e.id());
        }
        Map<String, Object> d = new HashMap<>();
        d.put("de", e.statut());
        d.put("vers", b.statut());
        if (b.certificatEffacement() != null) d.put("certificat", b.certificatEffacement());
        journal.ecrire(p.email(), "equipement.statut", "equipement", code, d);
        return Map.of("code", code, "statut", b.statut());
    }

    /** Étiquette : QR vers l'adresse de scan (identifiant aléatoire, pas le numéro de série) + code court lisible. */
    @GetMapping(value = "/equipements/{code}/etiquette.svg", produces = "image/svg+xml")
    public ResponseEntity<String> etiquette(@PathVariable String code) {
        acces.exiger("parc:read");
        var e = parc.parCode(code);
        String svg = Qr.svg(urlPublique + "/#/q/" + e.uuid(), e.code());
        return ResponseEntity.ok().contentType(MediaType.valueOf("image/svg+xml"))
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
                .header("Cache-Control", "no-store").body(svg);
    }

    /**
     * Scan d'un QR. Un technicien voit la fiche ; n'importe quel salarié connecté voit seulement de quoi
     * signaler un problème (modèle, et si c'est le sien) — jamais le détenteur ni le numéro de série.
     */
    @GetMapping("/q/{uuid}")
    public Map<String, Object> scan(@PathVariable String uuid) {
        Principal p = acces.moi();
        var e = parc.parUuid(uuid);
        if (p.peut("parc:read")) return Map.of("code", e.code(), "fiche", true);
        var moi = personnes.fiche(p);
        Map<String, Object> r = new LinkedHashMap<>(jdbc.queryForMap("SELECT e.code_court AS code, m.fabricant, m.reference, m.type_materiel "
                + "FROM equipement e JOIN modele m ON m.id_modele = e.id_modele WHERE e.id_equip = ?", e.id()));
        Integer mien = jdbc.queryForObject("SELECT COUNT(*) FROM attribution WHERE id_equip = ? AND id_user = ? AND date_fin IS NULL", Integer.class, e.id(), moi.id());
        r.put("fiche", false);
        r.put("le_mien", mien != null && mien > 0);
        return r;
    }

    // ------------------------------------------------------------------ tableau de bord
    @GetMapping("/parc/synthese")
    public Map<String, Object> synthese() {
        acces.exiger("parc:read");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("par_statut", jdbc.queryForList("SELECT statut, COUNT(*) AS n FROM equipement GROUP BY statut"));
        r.put("par_type", jdbc.queryForList("SELECT m.type_materiel, COUNT(*) AS n FROM equipement e JOIN modele m ON m.id_modele = e.id_modele "
                + "WHERE e.statut <> 'rebut' GROUP BY m.type_materiel ORDER BY n DESC"));
        r.put("valeur", jdbc.queryForMap("SELECT COALESCE(SUM(prix_achat_ht), 0) AS achat_ht, COALESCE(SUM(valeur_residuelle_ht), 0) AS residuelle_ht, "
                + "COUNT(*) AS nb FROM v_equipement_valeur"));
        r.put("garanties_90j", jdbc.queryForList("SELECT e.code_court AS code, m.fabricant, m.reference, e.fin_garantie, e.statut "
                + "FROM equipement e JOIN modele m ON m.id_modele = e.id_modele WHERE e.statut NOT IN ('rebut','perdu_vole') "
                + "AND e.fin_garantie BETWEEN CURRENT_DATE AND DATE_ADD(CURRENT_DATE, INTERVAL 90 DAY) ORDER BY e.fin_garantie"));
        r.put("a_restituer", jdbc.queryForList("SELECT e.code_court AS code, m.reference, CONCAT(u.prenom, ' ', u.nom) AS personne, u.date_sortie "
                + "FROM equipement e JOIN modele m ON m.id_modele = e.id_modele JOIN attribution a ON a.id_equip = e.id_equip AND a.date_fin IS NULL "
                + "JOIN utilisateur u ON u.id_user = a.id_user WHERE e.statut = 'attente_restitution' ORDER BY u.date_sortie"));
        r.put("non_chiffres", jdbc.queryForObject("SELECT COUNT(*) FROM equipement e JOIN modele m ON m.id_modele = e.id_modele "
                + "WHERE e.statut = 'attribue' AND m.type_materiel IN ('portable','fixe') AND e.disque_chiffre = FALSE", Long.class));
        return r;
    }
}
