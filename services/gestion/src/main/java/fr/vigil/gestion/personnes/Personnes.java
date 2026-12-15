package fr.vigil.gestion.personnes;

import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.securite.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Fait le lien entre la personne connectée (Vigil Sécurité) et sa fiche salarié.
 * Lien par l'identifiant OIDC ; à la première connexion, par l'e-mail professionnel (puis l'identifiant est mémorisé).
 * Une fiche « partie » ou « suspendue » ne peut plus rien faire ici, même avec un jeton encore valide.
 */
@Service
public class Personnes {
    public static final String UUID = "BIN_TO_UUID(u.uuid_public, 1)";
    private final JdbcTemplate jdbc;

    public Personnes(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Fiche(long id, String uuid, String matricule, String nom, String prenom, String email, String statutAd, Long idManager) {
        public String nomComplet() { return prenom + " " + nom; }
    }

    private List<Fiche> chercher(String where, Object arg) {
        return jdbc.query("SELECT u.id_user, " + UUID + ", u.matricule, u.nom, u.prenom, u.email, u.statut_ad, u.id_manager FROM utilisateur u WHERE " + where,
                (rs, i) -> new Fiche(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), (Long) rs.getObject(8, Long.class)), arg);
    }

    /** Fiche de la personne connectée, ou null si elle n'en a pas (compte technique sans fiche RH). */
    public Fiche ficheOuNull(Principal p) {
        List<Fiche> f = chercher("u.sub_oidc = ?", p.sub());
        if (f.isEmpty() && p.email() != null && !p.email().isBlank()) {
            // première connexion : lien par l'e-mail, mémorisé une fois pour toutes. Plusieurs requêtes simultanées
            // peuvent arriver ici ; seule compte la valeur finalement enregistrée (jamais un autre compte Vigil).
            f = chercher("u.email = ?", p.email().toLowerCase());
            if (!f.isEmpty()) {
                jdbc.update("UPDATE utilisateur SET sub_oidc = ? WHERE id_user = ? AND sub_oidc IS NULL", p.sub(), f.get(0).id());
                String lie = jdbc.queryForObject("SELECT sub_oidc FROM utilisateur WHERE id_user = ?", String.class, f.get(0).id());
                if (!p.sub().equals(lie)) f = List.of();
            }
        }
        if (f.isEmpty()) return null;
        Fiche fi = f.get(0);
        if ("parti".equals(fi.statutAd()) || "suspendu".equals(fi.statutAd())) {
            throw Refus.interdit("Ce compte n'a plus accès à Vigil Gestion.");
        }
        return fi;
    }

    /** Fiche obligatoire (pour toute action qui laisse une trace nominative). */
    public Fiche fiche(Principal p) {
        Fiche f = ficheOuNull(p);
        if (f == null) throw Refus.interdit("Aucune fiche salarié n'est liée à ce compte. Demandez aux RH de la créer avec votre e-mail.");
        return f;
    }

    public Fiche parUuid(String uuid) {
        if (uuid == null || !uuid.matches("^[0-9a-fA-F-]{36}$")) throw Refus.introuvable("Salarié");
        List<Fiche> f = chercher("u.uuid_public = UUID_TO_BIN(?, 1)", uuid);
        if (f.isEmpty()) throw Refus.introuvable("Salarié");
        return f.get(0);
    }

    public Fiche parMatricule(String matricule) {
        List<Fiche> f = chercher("u.matricule = ?", matricule);
        if (f.isEmpty()) throw Refus.introuvable("Salarié");
        return f.get(0);
    }

    public boolean estManagerDe(long idManager, long idUser) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM utilisateur WHERE id_user = ? AND id_manager = ?", Integer.class, idUser, idManager);
        return n != null && n > 0;
    }

    public List<Map<String, Object>> equipe(long idManager) {
        return jdbc.queryForList("SELECT " + UUID + " AS id, u.matricule, u.prenom, u.nom, u.poste, u.statut_ad FROM utilisateur u "
                + "WHERE u.id_manager = ? AND u.statut_ad <> 'parti' ORDER BY u.nom, u.prenom", idManager);
    }
}
