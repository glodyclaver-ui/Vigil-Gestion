package fr.vigil.gestion.acces;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.DoubleValidation;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Groupes de l'annuaire et profils métier (poste + service ⇒ groupes + pack matériel).
 * Modifier un profil le remet « à valider » : l'informatique le revalide (code + visage) avant tout usage.
 */
@RestController
@RequestMapping("/gestion/api")
public class ProfilsApi {
    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final DoubleValidation dv;
    private final Journal journal;
    private final ObjectMapper json;

    public ProfilsApi(JdbcTemplate jdbc, Acces acces, DoubleValidation dv, Journal journal, ObjectMapper json) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.dv = dv;
        this.journal = journal;
        this.json = json;
    }

    @GetMapping("/groupes")
    public List<Map<String, Object>> groupes() {
        acces.exigerUne("acces:read", "profils:write");
        return jdbc.queryForList("SELECT g.id_groupe AS id, g.dn_groupe AS dn, g.libelle, g.sensible, g.interdit, "
                + "(SELECT COUNT(*) FROM groupe_detenu d WHERE d.id_groupe = g.id_groupe) AS membres FROM groupe_annuaire g ORDER BY g.interdit, g.libelle");
    }

    public record NouveauGroupe(@NotBlank @Size(max = 255) @Pattern(regexp = "^CN=[^,=]+(,(OU|CN|DC)=[^,=]+)+$", flags = Pattern.Flag.CASE_INSENSITIVE) String dn,
                                @NotBlank @Size(max = 120) String libelle, boolean sensible) {}

    @PostMapping("/groupes")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creerGroupe(@Valid @RequestBody NouveauGroupe b) {
        Principal p = acces.exiger("profils:write");
        boolean interdit = GroupesInterdits.interdit(b.dn());
        jdbc.update("INSERT INTO groupe_annuaire (dn_groupe, libelle, sensible, interdit) VALUES (?,?,?,?)", b.dn().strip(), Textes.propre(b.libelle(), 120),
                b.sensible(), interdit);
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        journal.ecrire(p.email(), "groupe.cree", "groupe_annuaire", id, Map.of("dn", b.dn(), "interdit", interdit));
        return Map.of("id", id, "interdit", interdit);
    }

    @GetMapping("/profils")
    public List<Map<String, Object>> profils() {
        acces.exigerUne("acces:read", "profils:write", "acces:request");
        List<Map<String, Object>> l = jdbc.queryForList("SELECT p.id_profil AS id, p.libelle_poste, p.id_dept, d.nom_dept AS departement, p.pack_materiel, "
                + "p.valide_par_it FROM profil_metier p JOIN departement d ON d.id_dept = p.id_dept ORDER BY d.nom_dept, p.libelle_poste");
        for (var m : l) {
            long id = ((Number) m.get("id")).longValue();
            m.put("groupes", jdbc.queryForList("SELECT g.id_groupe AS id, g.libelle, g.dn_groupe AS dn, g.sensible FROM profil_groupe pg "
                    + "JOIN groupe_annuaire g ON g.id_groupe = pg.id_groupe WHERE pg.id_profil = ? ORDER BY g.libelle", id));
            m.put("pack", lirePack(m.remove("pack_materiel")));
        }
        return l;
    }

    List<Long> lirePack(Object brut) {
        try {
            if (brut == null) return List.of();
            List<Long> r = new ArrayList<>();
            json.readTree(brut.toString()).forEach(n -> r.add(n.asLong()));
            return r;
        } catch (Exception e) {
            return List.of();
        }
    }

    public record Profil(@NotBlank @Size(max = 80) String libellePoste, @NotNull Long idDept, @NotNull @Size(max = 40) List<Long> groupes,
                         @NotNull @Size(max = 10) List<Long> pack) {}

    @PostMapping("/profils")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> creer(@Valid @RequestBody Profil b) throws Exception {
        Principal p = acces.exiger("profils:write");
        jdbc.update("INSERT INTO profil_metier (libelle_poste, id_dept, pack_materiel, valide_par_it) VALUES (?,?,CAST(? AS JSON),FALSE)",
                Textes.propre(b.libellePoste(), 80), b.idDept(), json.writeValueAsString(b.pack()));
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        poserGroupes(id, b.groupes());
        journal.ecrire(p.email(), "profil.cree", "profil_metier", id, Map.of("poste", b.libellePoste(), "groupes", b.groupes().size()));
        return Map.of("id", id, "valide_par_it", false);
    }

    @PutMapping("/profils/{id}")
    @Transactional
    public Map<String, Object> modifier(@PathVariable long id, @Valid @RequestBody Profil b) throws Exception {
        Principal p = acces.exiger("profils:write");
        int n = jdbc.update("UPDATE profil_metier SET libelle_poste = ?, id_dept = ?, pack_materiel = CAST(? AS JSON), valide_par_it = FALSE WHERE id_profil = ?",
                Textes.propre(b.libellePoste(), 80), b.idDept(), json.writeValueAsString(b.pack()), id);
        if (n == 0) throw Refus.introuvable("Profil");
        jdbc.update("DELETE FROM profil_groupe WHERE id_profil = ?", id);
        poserGroupes(id, b.groupes());
        journal.ecrire(p.email(), "profil.modifie", "profil_metier", id, Map.of("groupes", b.groupes().size()));
        return Map.of("id", id, "valide_par_it", false);
    }

    private void poserGroupes(long idProfil, List<Long> groupes) {
        for (Long g : new LinkedHashSet<>(groupes)) {
            List<Map<String, Object>> l = jdbc.queryForList("SELECT dn_groupe, interdit FROM groupe_annuaire WHERE id_groupe = ?", g);
            if (l.isEmpty()) throw Refus.invalide("Groupe inconnu : " + g);
            if (Boolean.TRUE.equals(l.get(0).get("interdit")) || GroupesInterdits.interdit((String) l.get(0).get("dn_groupe"))) {
                throw Refus.conflit("Ce groupe est interdit : il ne peut jamais être accordé.");
            }
            jdbc.update("INSERT INTO profil_groupe (id_profil, id_groupe) VALUES (?,?)", idProfil, g);
        }
    }

    /** Validation par l'informatique : action critique (code + visage). */
    @PostMapping("/profils/{id}/valider")
    @Transactional
    public Map<String, Object> valider(@PathVariable long id) {
        Principal p = acces.exiger("profils:validate");
        Integer existe = jdbc.queryForObject("SELECT COUNT(*) FROM profil_metier WHERE id_profil = ?", Integer.class, id);
        if (existe == null || existe == 0) throw Refus.introuvable("Profil");
        dv.consommer(p, "profils:validate", String.valueOf(id));
        jdbc.update("UPDATE profil_metier SET valide_par_it = TRUE WHERE id_profil = ?", id);
        journal.ecrire(p.email(), "profil.valide", "profil_metier", id, Map.of());
        return Map.of("id", id, "valide_par_it", true);
    }
}
