package fr.vigil.gestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Cycle de vie du matériel : commande → stock → attribution → restitution → maintenance → rebut (code + visage). */
class ParcTest extends BaseIntegration {

    private String tech() throws Exception {
        return jeton("sub-technicien", "technicien@vigil-demo.fr", List.of("technicien"),
                Set.of("parc:read", "parc:write", "lic:read", "tickets:read", "tickets:work", "personnes:read", "moi:read", "tickets:open"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void cycleDeVieComplet() throws Exception {
        String t = tech();
        // commande de deux portables
        var cmd = appel(HttpMethod.POST, "/gestion/api/commandes", t, Map.of("numero", "CMD-T-" + System.nanoTime(), "fournisseur", "Dell",
                "date_commande", "2026-12-01", "montant_ht", "2280.00", "lignes", List.of(
                        Map.of("id_modele", 1, "num_serie", "SN-A-" + System.nanoTime()), Map.of("id_modele", 1, "num_serie", "SN-B-" + System.nanoTime()))), Map.class);
        assertThat(cmd.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        List<String> codes = (List<String>) cmd.getBody().get("codes");
        assertThat(codes).hasSize(2).allMatch(c -> c.matches("^EQ-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$"));
        String code = codes.get(0);
        // pas d'attribution avant réception
        String lea = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0005'", String.class);
        var refus = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/attribuer", t, Map.of("personne", lea, "etat_remise", "neuf", "bon_remise_signe", true), Map.class);
        assertThat(refus.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // réception
        var rec = appel(HttpMethod.POST, "/gestion/api/commandes/" + cmd.getBody().get("id") + "/reception", t, Map.of("emplacement", "Réserve"), Map.class);
        assertThat(rec.getStatusCode()).isEqualTo(HttpStatus.OK);
        // attribution, puis une seconde attribution est refusée
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/attribuer", t, Map.of("personne", lea, "etat_remise", "neuf", "bon_remise_signe", true), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/attribuer", t, Map.of("personne", lea, "etat_remise", "neuf", "bon_remise_signe", true), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // transition interdite (attribué → rebut) : refusée par la base elle-même
        String admin = VIGIL.connecter("sub-admin-parc", "admin@vigil-demo.fr", List.of("admin"), TOUT, List.of("pwd", "otp", "webauthn"));
        // restitution abîmée → maintenance
        var res = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/restituer", t, Map.of("etat", "abime", "commentaire", "Écran fissuré"), Map.class);
        assertThat(res.getBody().get("statut")).isEqualTo("maintenance");
        // rebut : permission dédiée
        var sansDroit = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", t, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"), Map.class);
        assertThat(sansDroit.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // rebut sans certificat
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        // rebut sans double validation
        var sansDv = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"), Map.class);
        assertThat(sansDv.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(sansDv.getHeaders().getFirst("X-Step-Up-Required")).isEqualTo("parc:dispose");
        // double validation pour une AUTRE cible : refusée
        String dvAutre = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "parc:dispose", codes.get(1), List.of("otp", "webauthn"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"),
                Map.class, "X-Step-Up", dvAutre).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // double validation sans visage : refusée
        String dvSansVisage = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "parc:dispose", code, List.of("otp"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"),
                Map.class, "X-Step-Up", dvSansVisage).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // la bonne : acceptée, puis inutilisable une seconde fois
        String dv = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "parc:dispose", code, List.of("otp", "totp", "webauthn"));
        var ok = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"),
                Map.class, "X-Step-Up", dv);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        var rejeu = appel(HttpMethod.POST, "/gestion/api/equipements/" + codes.get(1) + "/statut", admin, Map.of("statut", "maintenance"), Map.class, "X-Step-Up", dv);
        assertThat(rejeu.getStatusCode()).isEqualTo(HttpStatus.OK);   // la maintenance n'exige pas de double validation...
        String dv2 = dv;                                                  // ...mais le jeton déjà consommé ne sert plus pour un rebut
        assertThat(appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", admin, Map.of("statut", "rebut", "certificat_effacement", "CERT-1"),
                Map.class, "X-Step-Up", dv2).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // historique complet
        var fiche = appel(HttpMethod.GET, "/gestion/api/equipements/" + code, t, null, Map.class).getBody();
        assertThat((List<?>) fiche.get("historique")).hasSize(5);   // commande, en_stock, attribue, maintenance, rebut
        assertThat(fiche.get("statut")).isEqualTo("rebut");
    }

    @Test
    void transitionInterditeRefuseeParLaBase() throws Exception {
        String t = tech();
        String code = jdbc.queryForObject("SELECT code_court FROM equipement WHERE statut = 'perdu_vole' LIMIT 1", String.class);
        var r = appel(HttpMethod.POST, "/gestion/api/equipements/" + code + "/statut", t, Map.of("statut", "maintenance"), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) r.getBody().get("detail")).contains("cycle de vie");
    }

    @Test
    void etiquetteQrEtScan() throws Exception {
        String t = tech();
        String code = jdbc.queryForObject("SELECT code_court FROM equipement WHERE id_equip = 4", String.class);
        var svg = appel(HttpMethod.GET, "/gestion/api/equipements/" + code + "/etiquette.svg", t, null, String.class);
        assertThat(svg.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(svg.getBody()).startsWith("<svg").contains(code).doesNotContain("<script");
        String uuid = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_qr, 1) FROM equipement WHERE id_equip = 4", String.class);
        // une employée qui scanne SON écran : pas de numéro de série ni de détenteur, mais « c'est le mien »
        String lea = jeton("sub-lea", "employe@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        var scan = appel(HttpMethod.GET, "/gestion/api/q/" + uuid, lea, null, Map.class).getBody();
        assertThat(scan).containsEntry("le_mien", true).containsEntry("fiche", false).doesNotContainKeys("num_serie", "detenteur");
        // la fiche complète lui reste fermée
        assertThat(appel(HttpMethod.GET, "/gestion/api/equipements/" + code, lea, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @SuppressWarnings("unchecked")
    void syntheseEtGaranties() throws Exception {
        var s = appel(HttpMethod.GET, "/gestion/api/parc/synthese", tech(), null, Map.class).getBody();
        assertThat((Map<String, Object>) s.get("valeur")).containsKeys("achat_ht", "residuelle_ht");
        assertThat((List<?>) s.get("garanties_90j")).isNotEmpty();      // les Dell de 33 mois arrivent en fin de garantie
        assertThat(s).containsKeys("non_chiffres", "a_restituer", "par_statut");
    }
}
