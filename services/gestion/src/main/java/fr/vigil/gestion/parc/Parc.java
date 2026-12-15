package fr.vigil.gestion.parc;

import fr.vigil.gestion.commun.Refus;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Opérations du cycle de vie, utilisées par l'API et par l'automatisation des arrivées/départs. */
@Service
public class Parc {
    private final JdbcTemplate jdbc;

    public Parc(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Equip(long id, String code, String uuid, String statut) {}

    public Equip parCode(String code) {
        if (!Codes.valide(code)) throw Refus.introuvable("Équipement");
        List<Equip> l = jdbc.query("SELECT id_equip, code_court, BIN_TO_UUID(uuid_qr, 1), statut FROM equipement WHERE code_court = ?",
                (rs, i) -> new Equip(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), code);
        if (l.isEmpty()) throw Refus.introuvable("Équipement");
        return l.get(0);
    }

    public Equip parUuid(String uuid) {
        if (uuid == null || !uuid.matches("^[0-9a-fA-F-]{36}$")) throw Refus.introuvable("Équipement");
        List<Equip> l = jdbc.query("SELECT id_equip, code_court, BIN_TO_UUID(uuid_qr, 1), statut FROM equipement WHERE uuid_qr = UUID_TO_BIN(?, 1)",
                (rs, i) -> new Equip(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), uuid);
        if (l.isEmpty()) throw Refus.introuvable("Équipement");
        return l.get(0);
    }

    /** Changement de statut + historique. Les transitions permises sont vérifiées par la base (déclencheur). */
    public void changerStatut(Equip e, String nouveau, long parUser, String motif, String certificat) {
        jdbc.update("UPDATE equipement SET statut = ? WHERE id_equip = ?", nouveau, e.id());
        jdbc.update("INSERT INTO historique_statut (id_equip, ancien_statut, nouveau_statut, par_user, motif, certificat_effacement) VALUES (?,?,?,?,?,?)",
                e.id(), e.statut(), nouveau, parUser, motif, certificat);
    }

    public void attribuer(Equip e, long idUser, long parUser, String etat, boolean bonSigne, String commentaire) {
        if (!"en_stock".equals(e.statut()) && !"maintenance".equals(e.statut())) {
            throw Refus.conflit("Seul un équipement en stock (ou sortant de maintenance) peut être attribué.");
        }
        jdbc.update("INSERT INTO attribution (id_equip, id_user, date_debut, etat_remise, bon_remise_signe, commentaire) VALUES (?,?,?,?,?,?)",
                e.id(), idUser, LocalDate.now(), etat, bonSigne, commentaire);
        changerStatut(e, "attribue", parUser, "Attribution", null);
    }

    /** Ferme l'attribution ouverte. Le nouvel état dépend de l'état constaté au retour. */
    public void restituer(Equip e, long parUser, String etat, String commentaire) {
        int n = jdbc.update("UPDATE attribution SET date_fin = ?, commentaire = COALESCE(?, commentaire) WHERE id_equip = ? AND date_fin IS NULL",
                LocalDate.now(), commentaire, e.id());
        if (n == 0) throw Refus.conflit("Cet équipement n'est attribué à personne.");
        String nouveau = "abime".equals(etat) ? "maintenance" : "en_stock";
        if ("attente_restitution".equals(e.statut()) && "maintenance".equals(nouveau)) {
            changerStatut(e, "en_stock", parUser, "Restitution (" + etat + ")", null);
            changerStatut(new Equip(e.id(), e.code(), e.uuid(), "en_stock"), "maintenance", parUser, "Rendu abîmé", null);
            return;
        }
        changerStatut(e, nouveau, parUser, "Restitution (" + etat + ")", null);
    }

    /** Départ : tout ce que la personne détient passe « en attente de restitution ». Renvoie les codes concernés. */
    public List<String> marquerARestituer(long idUser, long parUser) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT e.id_equip, e.code_court, BIN_TO_UUID(e.uuid_qr, 1) u, e.statut FROM attribution a "
                + "JOIN equipement e ON e.id_equip = a.id_equip WHERE a.id_user = ? AND a.date_fin IS NULL AND e.statut = 'attribue'", idUser);
        for (var m : l) {
            changerStatut(new Equip(((Number) m.get("id_equip")).longValue(), (String) m.get("code_court"), (String) m.get("u"), "attribue"),
                    "attente_restitution", parUser, "Départ du salarié", null);
        }
        return l.stream().map(m -> (String) m.get("code_court")).toList();
    }

    /** Arrivée : réserve un équipement en stock de chaque modèle du pack. Renvoie ce qui a été attribué et ce qui manque. */
    public Map<String, List<String>> reserverPack(List<Long> modeles, long idUser, long parUser) {
        List<String> faits = new java.util.ArrayList<>();
        List<String> manquants = new java.util.ArrayList<>();
        for (Long idModele : modeles) {
            List<Equip> dispo = jdbc.query("SELECT id_equip, code_court, BIN_TO_UUID(uuid_qr, 1), statut FROM equipement WHERE id_modele = ? "
                    + "AND statut = 'en_stock' ORDER BY fin_garantie DESC LIMIT 1 FOR UPDATE",
                    (rs, i) -> new Equip(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), idModele);
            if (dispo.isEmpty()) {
                manquants.add(jdbc.queryForObject("SELECT CONCAT(fabricant, ' ', reference) FROM modele WHERE id_modele = ?", String.class, idModele));
                continue;
            }
            attribuer(dispo.get(0), idUser, parUser, "neuf", false, "Pack d'arrivée");
            faits.add(dispo.get(0).code());
        }
        return Map.of("attribues", faits, "manquants", manquants);
    }
}
