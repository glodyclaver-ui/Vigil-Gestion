package fr.vigil.gestion.personnes;

import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Fiches salariés (RH), départements et « ma fiche ». */
@RestController
@RequestMapping("/gestion/api")
public class PersonnesApi {
    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final Personnes personnes;
    private final Journal journal;

    public PersonnesApi(JdbcTemplate jdbc, Acces acces, Personnes personnes, Journal journal) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.personnes = personnes;
        this.journal = journal;
    }

    @GetMapping("/moi")
    public Map<String, Object> moi() {
        Principal p = acces.moi();
        var f = personnes.ficheOuNull(p);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("email", p.email());
        r.put("roles", p.roles());
        r.put("permissions", p.permissions().stream().sorted().toList());
        r.put("amr", p.amr());
        if (f != null) {
            r.put("fiche", jdbc.queryForMap("SELECT " + Personnes.UUID + " AS id, u.matricule, u.prenom, u.nom, u.email, u.poste, u.statut_ad, "
                    + "d.nom_dept AS departement, CONCAT(m.prenom, ' ', m.nom) AS manager FROM utilisateur u JOIN departement d ON d.id_dept = u.id_dept "
                    + "LEFT JOIN utilisateur m ON m.id_user = u.id_manager WHERE u.id_user = ?", f.id()));
            r.put("equipe", personnes.equipe(f.id()));
            r.put("equipements", jdbc.queryForList("SELECT e.code_court, m.fabricant, m.reference, m.type_materiel, a.date_debut "
                    + "FROM attribution a JOIN equipement e ON e.id_equip = a.id_equip JOIN modele m ON m.id_modele = e.id_modele "
                    + "WHERE a.id_user = ? AND a.date_fin IS NULL ORDER BY a.date_debut", f.id()));
            r.put("licences", jdbc.queryForList("SELECT l.logiciel, a.date_debut FROM affectation_licence a JOIN licence l ON l.id_lic = a.id_lic "
                    + "WHERE a.date_fin IS NULL AND (a.id_user = ? OR a.id_equip IN (SELECT id_equip FROM attribution WHERE id_user = ? AND date_fin IS NULL)) "
                    + "ORDER BY l.logiciel", f.id(), f.id()));
        } else {
            r.put("fiche", null);
        }
        return r;
    }

    @GetMapping("/departements")
    public List<Map<String, Object>> departements() {
        acces.exigerUne("personnes:read", "parc:read", "acces:read");
        return jdbc.queryForList("SELECT id_dept AS id, nom_dept AS nom, centre_cout, ou_ldap FROM departement ORDER BY nom_dept");
    }

    @GetMapping("/personnes")
    public List<Map<String, Object>> liste(@RequestParam(required = false) String q, @RequestParam(required = false) Long dept,
                                           @RequestParam(defaultValue = "false") boolean partis) {
        acces.exigerUne("personnes:read", "parc:write");
        StringBuilder sql = new StringBuilder("SELECT " + Personnes.UUID + " AS id, u.matricule, u.prenom, u.nom, u.email, u.login_ad, u.poste, "
                + "u.statut_ad, u.date_entree, u.date_sortie, d.nom_dept AS departement, CONCAT(m.prenom, ' ', m.nom) AS manager, "
                + "(SELECT COUNT(*) FROM attribution a WHERE a.id_user = u.id_user AND a.date_fin IS NULL) AS nb_equipements "
                + "FROM utilisateur u JOIN departement d ON d.id_dept = u.id_dept LEFT JOIN utilisateur m ON m.id_user = u.id_manager WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (!partis) sql.append(" AND u.statut_ad <> 'parti'");
        if (dept != null) {
            sql.append(" AND u.id_dept = ?");
            args.add(dept);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + Textes.propre(q, 60).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            sql.append(" AND (u.nom LIKE ? OR u.prenom LIKE ? OR u.matricule LIKE ? OR u.email LIKE ?)");
            for (int i = 0; i < 4; i++) args.add(like);
        }
        sql.append(" ORDER BY u.nom, u.prenom LIMIT 500");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    @GetMapping("/personnes/{id}")
    public Map<String, Object> detail(@PathVariable String id) {
        Principal p = acces.moi();
        var f = personnes.parUuid(id);
        var moi = personnes.ficheOuNull(p);
        boolean sonManager = moi != null && f.idManager() != null && f.idManager() == moi.id();
        if (!p.peut("personnes:read") && !sonManager && (moi == null || moi.id() != f.id())) throw Refus.interdit("Permission refusée.");
        Map<String, Object> r = new LinkedHashMap<>(jdbc.queryForMap("SELECT " + Personnes.UUID + " AS id, u.matricule, u.prenom, u.nom, u.email, u.login_ad, "
                + "u.poste, u.statut_ad, u.date_entree, u.date_sortie, d.id_dept, d.nom_dept AS departement, "
                + "CONCAT(m.prenom, ' ', m.nom) AS manager, BIN_TO_UUID(m.uuid_public, 1) AS manager_id FROM utilisateur u "
                + "JOIN departement d ON d.id_dept = u.id_dept LEFT JOIN utilisateur m ON m.id_user = u.id_manager WHERE u.id_user = ?", f.id()));
        r.put("equipements", jdbc.queryForList("SELECT e.code_court, m.fabricant, m.reference, a.date_debut, a.etat_remise, a.bon_remise_signe "
                + "FROM attribution a JOIN equipement e ON e.id_equip = a.id_equip JOIN modele m ON m.id_modele = e.id_modele "
                + "WHERE a.id_user = ? AND a.date_fin IS NULL", f.id()));
        r.put("groupes", jdbc.queryForList("SELECT g.libelle, g.dn_groupe, g.sensible FROM groupe_detenu gd JOIN groupe_annuaire g ON g.id_groupe = gd.id_groupe "
                + "WHERE gd.id_user = ? ORDER BY g.libelle", f.id()));
        r.put("demandes", jdbc.queryForList("SELECT reference, type_demande, etat, date_effet FROM demande_acces WHERE id_concerne = ? ORDER BY cree_le DESC", f.id()));
        return r;
    }

    public record NouvelleFiche(
            @NotBlank @Pattern(regexp = "^[A-Z0-9-]{3,20}$", message = "lettres majuscules, chiffres et tirets") String matricule,
            @NotBlank @Size(max = 80) String nom,
            @NotBlank @Size(max = 80) String prenom,
            @NotBlank @Size(max = 80) String poste,
            @NotNull Long idDept,
            String manager,
            @NotNull LocalDate dateEntree) {}

    @PostMapping("/personnes")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creer(@Valid @RequestBody NouvelleFiche b) {
        Principal p = acces.exiger("personnes:write");
        Long idManager = null;
        if (b.manager() != null && !b.manager().isBlank()) idManager = personnes.parUuid(b.manager()).id();
        jdbc.update("INSERT INTO utilisateur (matricule, nom, prenom, poste, id_dept, id_manager, date_entree) VALUES (?,?,?,?,?,?,?)",
                b.matricule(), Textes.propre(b.nom(), 80), Textes.propre(b.prenom(), 80), Textes.propre(b.poste(), 80), b.idDept(), idManager, b.dateEntree());
        var f = personnes.parMatricule(b.matricule());
        journal.ecrire(p.email(), "personne.creee", "utilisateur", f.uuid(), Map.of("matricule", b.matricule()));
        return Map.of("id", f.uuid(), "matricule", f.matricule());
    }
}
