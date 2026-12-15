package fr.vigil.gestion.acces;

import com.fasterxml.jackson.databind.JsonNode;
import fr.vigil.gestion.journal.Journal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rapprochement quotidien annuaire ↔ RH. Le connecteur envoie l'état réel des comptes (actif ou non,
 * groupes) ; on le compare à ce que les RH et les profils disent. Chaque écart est consigné et reste
 * ouvert jusqu'à son traitement. Rien n'est corrigé automatiquement : une personne décide.
 */
@Service
public class Rapprochement {
    private final JdbcTemplate jdbc;
    private final Journal journal;

    public Rapprochement(JdbcTemplate jdbc, Journal journal) {
        this.jdbc = jdbc;
        this.journal = journal;
    }

    private void ecart(String type, String login, Long idUser, String detail, LocalDateTime maintenant, int[] nouveaux) {
        Integer deja = jdbc.queryForObject("SELECT COUNT(*) FROM ecart_rapprochement WHERE type_ecart = ? AND login_ad = ? AND detail = ? AND traite_le IS NULL",
                Integer.class, type, login, detail);
        if (deja != null && deja > 0) return;
        jdbc.update("INSERT INTO ecart_rapprochement (type_ecart, login_ad, id_user, detail, trouve_le) VALUES (?,?,?,?,?)", type, login, idUser, detail, maintenant);
        nouveaux[0]++;
    }

    @Transactional
    public Map<String, Object> integrer(JsonNode comptes) {
        LocalDateTime maintenant = LocalDateTime.now(ZoneOffset.UTC);
        int[] nouveaux = {0};
        Map<String, Long> groupes = new HashMap<>();
        Map<String, Boolean> interdits = new HashMap<>();
        jdbc.query("SELECT id_groupe, LOWER(dn_groupe), interdit FROM groupe_annuaire", rs -> {
            groupes.put(rs.getString(2), rs.getLong(1));
            interdits.put(rs.getString(2), rs.getBoolean(3));
        });
        Set<String> vus = new HashSet<>();
        for (JsonNode c : comptes) {
            String login = c.path("login").asText("").toLowerCase(Locale.ROOT);
            if (!login.matches("^[a-z0-9._-]{1,64}$")) continue;
            vus.add(login);
            boolean actif = c.path("actif").asBoolean(false);
            List<Map<String, Object>> u = jdbc.queryForList("SELECT u.id_user, u.statut_ad, u.date_sortie, p.id_profil FROM utilisateur u "
                    + "LEFT JOIN profil_metier p ON p.libelle_poste = u.poste AND p.id_dept = u.id_dept WHERE u.login_ad = ?", login);
            List<String> dns = new ArrayList<>();
            Map<String, String> original = new HashMap<>();
            c.path("groupes").forEach(g -> {
                dns.add(g.asText().toLowerCase(Locale.ROOT));
                original.put(g.asText().toLowerCase(Locale.ROOT), g.asText().length() > 200 ? g.asText().substring(0, 200) : g.asText());
            });
            for (String dn : dns) {
                if (GroupesInterdits.interdit(dn) || Boolean.TRUE.equals(interdits.get(dn))) {
                    ecart("groupe_interdit", login, u.isEmpty() ? null : ((Number) u.get(0).get("id_user")).longValue(), "Membre de " + original.get(dn), maintenant, nouveaux);
                }
            }
            if (u.isEmpty()) {
                if (actif) ecart("compte_orphelin", login, null, "Compte actif sans fiche RH", maintenant, nouveaux);
                continue;
            }
            long idUser = ((Number) u.get(0).get("id_user")).longValue();
            String statut = (String) u.get(0).get("statut_ad");
            if (actif && ("parti".equals(statut) || "suspendu".equals(statut))) {
                ecart("parti_mais_actif", login, idUser, "Compte encore actif alors que la personne est partie", maintenant, nouveaux);
            }
            // groupes réellement détenus (pour la revue des accès et les départs)
            jdbc.update("DELETE FROM groupe_detenu WHERE id_user = ?", idUser);
            for (String dn : dns) {
                Long g = groupes.get(dn);
                if (g != null) jdbc.update("INSERT INTO groupe_detenu (id_user, id_groupe, releve_le) VALUES (?,?,?)", idUser, g, maintenant);
            }
            Object profil = u.get(0).get("id_profil");
            if (profil != null && "actif".equals(statut)) {
                Set<String> attendus = new HashSet<>(jdbc.queryForList("SELECT LOWER(g.dn_groupe) FROM profil_groupe pg JOIN groupe_annuaire g "
                        + "ON g.id_groupe = pg.id_groupe WHERE pg.id_profil = ?", String.class, profil));
                for (String dn : dns) {
                    if (groupes.containsKey(dn) && !attendus.contains(dn) && !Boolean.TRUE.equals(interdits.get(dn))) {
                        ecart("groupe_hors_profil", login, idUser, "Membre de " + original.get(dn) + " (hors profil)", maintenant, nouveaux);
                    }
                }
            }
        }
        for (Map<String, Object> m : jdbc.queryForList("SELECT id_user, login_ad FROM utilisateur WHERE login_ad IS NOT NULL AND statut_ad IN ('actif','desactive')")) {
            String login = ((String) m.get("login_ad")).toLowerCase(Locale.ROOT);
            if (!vus.contains(login)) ecart("compte_manquant", login, ((Number) m.get("id_user")).longValue(), "Fiche RH active sans compte dans l'annuaire", maintenant, nouveaux);
        }
        journal.ecrire(Automatisation.ACTEUR, "rapprochement", "annuaire", null, Map.of("comptes", comptes.size(), "nouveaux_ecarts", nouveaux[0]));
        return Map.of("comptes", comptes.size(), "nouveaux_ecarts", nouveaux[0]);
    }
}
