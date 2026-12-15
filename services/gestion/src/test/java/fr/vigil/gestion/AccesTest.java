package fr.vigil.gestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.vigil.gestion.acces.Automatisation;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Arrivée et départ de bout en bout : quatre yeux, connecteur simulé, code d'activation, mot de passe scellé. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AccesTest extends BaseIntegration {
    @Autowired Automatisation auto;
    static final ObjectMapper JSON = new ObjectMapper();

    String rh() throws Exception {
        return jeton("", "rh@vigil-demo.fr", List.of("rh"), Set.of("moi:read", "tickets:open", "personnes:read", "personnes:write", "acces:request", "acces:read"));
    }

    String manager() throws Exception {
        return jeton("", "manager@vigil-demo.fr", List.of("manager"), Set.of("moi:read", "tickets:open", "acces:validate", "revue:decide", "personnes:read"));
    }

    String admin() throws Exception {
        return VIGIL.connecter("", "admin@vigil-demo.fr", List.of("admin"), TOUT, List.of("pwd", "otp", "webauthn"));
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> travail() {
        return appel(HttpMethod.GET, "/gestion/interne/travail", JETON_CONNECTEUR, null, Map.class).getBody();
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> premiereEtape() {
        List<Map<String, Object>> e = (List<Map<String, Object>>) travail().get("etapes");
        return e.isEmpty() ? null : e.get(0);
    }

    void rapporter(Map<String, Object> etape, String resultat) {
        assertThat(appel(HttpMethod.POST, "/gestion/interne/etapes/" + etape.get("id"), JETON_CONNECTEUR, Map.of("ok", true, "resultat", resultat), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    static String ouvrir(byte[] blob, String contexte) throws Exception {
        byte[] eph = Arrays.copyOfRange(blob, 2, 34);
        byte[] nonce = Arrays.copyOfRange(blob, 34, 46);
        byte[] spki = Arrays.copyOf(CONNECTEUR.getPublic().getEncoded(), CONNECTEUR.getPublic().getEncoded().length);
        System.arraycopy(eph, 0, spki, spki.length - 32, 32);
        var ephPub = java.security.KeyFactory.getInstance("XDH").generatePublic(new java.security.spec.X509EncodedKeySpec(spki));
        KeyAgreement ka = KeyAgreement.getInstance("X25519");
        ka.init(CONNECTEUR.getPrivate());
        ka.doPhase(ephPub, true);
        byte[] partage = ka.generateSecret();
        byte[] dest = CONNECTEUR.getPublic().getEncoded();
        byte[] sel = new byte[64];
        System.arraycopy(eph, 0, sel, 0, 32);
        System.arraycopy(dest, dest.length - 32, sel, 32, 32);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(sel, "HmacSHA256"));
        byte[] prk = mac.doFinal(partage);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update("vigil-vault-v1".getBytes());
        mac.update((byte) 1);
        byte[] cle = mac.doFinal();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cle, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(contexte.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(blob, 46, blob.length - 46), StandardCharsets.UTF_8);
    }

    static String ref;

    @Test
    @Order(1)
    @SuppressWarnings("unchecked")
    void arriveeDeBoutEnBout() throws Exception {
        String nora = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0010'", String.class);
        String cle = UUID.randomUUID().toString();
        Map<String, Object> corps = Map.of("type", "arrivee", "personne", nora, "profil", 1, "date_effet", java.time.LocalDate.now().toString(),
                "cle_idempotence", cle);
        var d = appel(HttpMethod.POST, "/gestion/api/demandes", rh(), corps, Map.class);
        assertThat(d.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        ref = (String) d.getBody().get("reference");
        // rejouer la même requête ne crée pas de doublon
        var rejeu = appel(HttpMethod.POST, "/gestion/api/demandes", rh(), corps, Map.class);
        assertThat(rejeu.getBody()).containsEntry("reference", ref).containsEntry("deja_existante", true);
        // la RH ne valide pas elle-même
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + ref + "/valider", rh(), null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // un autre manager que celui de Nora non plus
        String autreManager = jeton("", "rh@vigil-demo.fr", List.of("manager"), Set.of("acces:validate"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + ref + "/valider", autreManager, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // son manager valide ; pas de groupe sensible ⇒ directement « validée »
        var v = appel(HttpMethod.POST, "/gestion/api/demandes/" + ref + "/valider", manager(), null, Map.class);
        assertThat(v.getBody()).containsEntry("etat", "validee");
        // le connecteur sans jeton : refusé
        assertThat(appel(HttpMethod.GET, "/gestion/interne/travail", "mauvais-jeton-mauvais-jeton-mauvais-jeton", null, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        // planification + étapes locales
        auto.tourner();
        var e1 = premiereEtape();
        assertThat(e1).containsEntry("action", "creer_compte");
        Map<String, Object> p = (Map<String, Object>) e1.get("parametres");
        assertThat(p).containsEntry("login", "nora.haddad").containsEntry("mail", "nora.haddad@vigil-demo.fr")
                .containsEntry("ou", "OU=Commercial,OU=Employes,OU=Vigil,DC=vigil,DC=local");
        // le manager ne peut pas encore générer le code : le compte n'existe pas
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + ref + "/code", manager(), null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        rapporter(e1, "Compte créé (désactivé)");
        var e2 = premiereEtape();
        assertThat(e2).containsEntry("action", "ajouter_groupes");
        assertThat((List<String>) ((Map<String, Object>) e2.get("parametres")).get("groupes")).hasSize(4).noneMatch(g -> g.contains("Domain Admins"));
        rapporter(e2, "4 groupes ajoutés");
        auto.tourner();
        // matériel du pack réservé (portable + écran)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attribution a JOIN utilisateur u ON u.id_user = a.id_user WHERE u.matricule = 'A0010' AND a.date_fin IS NULL",
                Integer.class)).isEqualTo(2);
        // rien pour le connecteur tant que le code n'a pas servi
        assertThat(premiereEtape()).isNull();
        var code = appel(HttpMethod.POST, "/gestion/api/demandes/" + ref + "/code", manager(), null, Map.class).getBody();
        String leCode = (String) code.get("code");
        assertThat(leCode).matches("^[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$");
        assertThat(jdbc.queryForObject("SELECT empreinte FROM code_activation c JOIN utilisateur u ON u.id_user = c.id_user WHERE u.matricule = 'A0010'", String.class))
                .doesNotContain(leCode.replace("-", ""));
        auto.tourner();
        // activation publique : mauvais code, puis mot de passe trop faible, puis le bon
        assertThat(appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "nora.haddad", "code", "AAAA-BBBB", "mot_de_passe",
                "Un-Bon-Mot-De-Passe-2026"), Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var faible = appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "nora.haddad", "code", leCode, "mot_de_passe",
                "noraHaddad2026!"), Map.class);
        assertThat(faible.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat((String) faible.getBody().get("detail")).contains("nom");
        // un identifiant inconnu donne la même réponse qu'un mauvais code
        var inconnu = appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "personne.inconnue", "code", leCode, "mot_de_passe",
                "Un-Bon-Mot-De-Passe-2026"), Map.class);
        assertThat(inconnu.getBody().get("detail")).isEqualTo(appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "nora.haddad",
                "code", "CCCC-DDDD", "mot_de_passe", "Un-Bon-Mot-De-Passe-2026"), Map.class).getBody().get("detail"));
        var ok = appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "nora.haddad", "code", leCode.toLowerCase(), "mot_de_passe",
                "Ete-A-Lisbonne-2026"), Map.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        // le code ne resservira pas
        assertThat(appel(HttpMethod.POST, "/gestion/public/activation", null, Map.of("identifiant", "nora.haddad", "code", leCode, "mot_de_passe",
                "Ete-A-Lisbonne-2026"), Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        // le mot de passe n'est ni en base ni lisible par l'application : seul le connecteur l'ouvre
        var e3 = premiereEtape();
        assertThat(e3).containsEntry("action", "activer_compte");
        String clair = ouvrir(Base64.getDecoder().decode((String) e3.get("mot_de_passe_scelle")), (String) e3.get("contexte"));
        assertThat(JSON.readTree(clair).path("password").asText()).isEqualTo("Ete-A-Lisbonne-2026");
        assertThat(racine().queryForObject("SELECT COUNT(*) FROM vigil_gestion.log_audit WHERE details_json LIKE '%Lisbonne%'", Integer.class)).isZero();
        // ...et pas sous un autre contexte (une autre étape)
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ouvrir(Base64.getDecoder().decode((String) e3.get("mot_de_passe_scelle")), "etape:1:password"));
        rapporter(e3, "Compte activé");
        auto.tourner();
        var fin = appel(HttpMethod.GET, "/gestion/api/demandes/" + ref, rh(), null, Map.class).getBody();
        assertThat(fin).containsEntry("etat", "faite");
        assertThat(jdbc.queryForObject("SELECT statut_ad FROM utilisateur WHERE matricule = 'A0010'", String.class)).isEqualTo("actif");
    }

    @Test
    @Order(2)
    void quatreYeuxEtGroupesSensibles() throws Exception {
        // Julien (manager) a aussi le droit de demander : il ne peut pas valider SA demande
        String julien = jeton("", "manager@vigil-demo.fr", List.of("manager", "rh"), Set.of("acces:request", "acces:validate", "acces:read"));
        String lea = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0005'", String.class);
        var d = appel(HttpMethod.POST, "/gestion/api/demandes", julien, Map.of("type", "changement", "personne", lea, "profil", 4,
                "date_effet", java.time.LocalDate.now().plusDays(3).toString(), "cle_idempotence", UUID.randomUUID().toString()), Map.class);
        assertThat(d.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String r = (String) d.getBody().get("reference");
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + r + "/valider", julien, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // même en contournant l'application, la base refuse
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("UPDATE demande_acces SET id_valideur = id_demandeur WHERE reference = ?", r))
                .hasStackTraceContaining("ck_dem_quatre_yeux");
        // profil Comptable : groupe sensible (paie) ⇒ l'informatique doit approuver, avec code + visage
        jdbc.update("UPDATE demande_acces SET etat = 'refusee' WHERE reference = ?", r);
        var d2 = appel(HttpMethod.POST, "/gestion/api/demandes", rh(), Map.of("type", "changement", "personne", lea, "profil", 4,
                "date_effet", java.time.LocalDate.now().plusDays(3).toString(), "cle_idempotence", UUID.randomUUID().toString()), Map.class);
        String r2 = (String) d2.getBody().get("reference");
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + r2 + "/valider", manager(), null, Map.class).getBody()).containsEntry("etat", "a_approuver_it");
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + r2 + "/approuver", admin(), null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String dv = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "acces:approve", r2, List.of("otp", "webauthn"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/demandes/" + r2 + "/approuver", admin(), null, Map.class, "X-Step-Up", dv).getBody())
                .containsEntry("etat", "validee");
        // un profil contenant un groupe interdit est refusé
        var p = appel(HttpMethod.POST, "/gestion/api/profils", admin(), Map.of("libelle_poste", "Pirate", "id_dept", 1, "groupes", List.of(1, 11), "pack", List.of()), Map.class);
        assertThat(p.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // et un groupe privilégié ajouté au référentiel est marqué interdit d'office
        var g = appel(HttpMethod.POST, "/gestion/api/groupes", admin(), Map.of("dn", "CN=Enterprise Admins,CN=Users,DC=vigil,DC=local", "libelle", "EA",
                "sensible", false), Map.class);
        assertThat(g.getBody()).containsEntry("interdit", true);
        jdbc.update("UPDATE demande_acces SET etat = 'refusee' WHERE reference = ?", r2);
    }

    @Test
    @Order(3)
    @SuppressWarnings("unchecked")
    void departImmediat() throws Exception {
        String hugo = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0008'", String.class);
        String hugoJeton = jeton("", "hugo.garnier@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", hugoJeton, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        var d = appel(HttpMethod.POST, "/gestion/api/demandes", rh(), Map.of("type", "depart", "personne", hugo, "date_effet", java.time.LocalDate.now().toString(),
                "depart_immediat", true, "motif", "Fin de période d'essai", "cle_idempotence", UUID.randomUUID().toString()), Map.class);
        String r = (String) d.getBody().get("reference");
        assertThat(d.getBody()).containsEntry("etat", "a_approuver_it");
        String dv = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "acces:approve", r, List.of("otp", "webauthn"));
        var a = appel(HttpMethod.POST, "/gestion/api/demandes/" + r + "/approuver", admin(), null, Map.class, "X-Step-Up", dv);
        assertThat(a.getBody()).containsEntry("etat", "en_cours");      // planifié sans attendre
        for (String attendu : List.of("desactiver_compte", "changer_mot_de_passe", "retirer_groupes")) {
            var e = premiereEtape();
            assertThat(e).containsEntry("action", attendu);
            if ("retirer_groupes".equals(attendu)) {
                assertThat((List<String>) ((Map<String, Object>) e.get("parametres")).get("groupes")).anyMatch(x -> x.contains("GG-Compta-Paie"));
            }
            rapporter(e, "ok");
            if ("desactiver_compte".equals(attendu)) {
                // dès la désactivation, Hugo perd l'accès à Vigil Gestion même avec un jeton encore valide
                assertThat(appel(HttpMethod.GET, "/gestion/api/moi", hugoJeton, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            }
        }
        var fin = appel(HttpMethod.GET, "/gestion/api/demandes/" + r, rh(), null, Map.class).getBody();
        assertThat(fin).containsEntry("etat", "faite");
        assertThat(VIGIL.departs).anyMatch(x -> x.contains("hugo.garnier@vigil-demo.fr"));
        assertThat(jdbc.queryForObject("SELECT statut_ad FROM utilisateur WHERE matricule = 'A0008'", String.class)).isEqualTo("parti");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM affectation_licence a JOIN utilisateur u ON u.id_user = a.id_user WHERE u.matricule = 'A0008' "
                + "AND a.date_fin IS NULL", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM equipement e JOIN attribution a ON a.id_equip = e.id_equip AND a.date_fin IS NULL "
                + "JOIN utilisateur u ON u.id_user = a.id_user WHERE u.matricule = 'A0008' AND e.statut = 'attente_restitution'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ticket WHERE titre = ?", Integer.class, "Restitution du matériel — " + r)).isEqualTo(1);
    }

    @Test
    @Order(4)
    @SuppressWarnings("unchecked")
    void rapprochementEtRevue() throws Exception {
        var releve = Map.of("comptes", List.of(
                Map.of("login", "hugo.garnier", "actif", true, "groupes", List.of()),                               // parti mais actif
                Map.of("login", "compte.fantome", "actif", true, "groupes", List.of()),                             // orphelin
                Map.of("login", "lea.moreau", "actif", true, "groupes", List.of("CN=GG-Tous,OU=Groupes,OU=Vigil,DC=vigil,DC=local",
                        "CN=Domain Admins,CN=Users,DC=vigil,DC=local", "CN=GG-RH-Dossiers,OU=Groupes,OU=Vigil,DC=vigil,DC=local"))));
        var r = appel(HttpMethod.POST, "/gestion/interne/releve", JETON_CONNECTEUR, releve, Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        var ecarts = (List<Map<String, Object>>) (List<?>) appel(HttpMethod.GET, "/gestion/api/ecarts", admin(), null, List.class).getBody();
        assertThat(ecarts).extracting(e -> e.get("type_ecart")).contains("parti_mais_actif", "compte_orphelin", "groupe_interdit", "groupe_hors_profil",
                "compte_manquant");
        // le même relevé ne crée pas de doublons
        appel(HttpMethod.POST, "/gestion/interne/releve", JETON_CONNECTEUR, releve, Map.class);
        assertThat(appel(HttpMethod.GET, "/gestion/api/ecarts", admin(), null, List.class).getBody()).hasSize(ecarts.size());
        // revue : le manager de Léa décide de retirer l'accès aux dossiers RH ; le connecteur l'applique
        var rv = appel(HttpMethod.POST, "/gestion/api/revues", admin(), Map.of("libelle", "Revue T4", "echeance", java.time.LocalDate.now().plusDays(15).toString()), Map.class);
        long idRevue = ((Number) rv.getBody().get("id")).longValue();
        var lignes = (List<Map<String, Object>>) appel(HttpMethod.GET, "/gestion/api/revues/" + idRevue, manager(), null, Map.class).getBody().get("lignes");
        var ligneRh = lignes.stream().filter(l -> "Dossiers du personnel".equals(l.get("groupe"))).findFirst().orElseThrow();
        assertThat(ligneRh.get("dans_profil")).isIn(0, 0L, false);
        assertThat(appel(HttpMethod.POST, "/gestion/api/revues/" + idRevue + "/lignes/" + ligneRh.get("id"), manager(), Map.of("decision", "retirer"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        // un autre manager ne peut pas décider pour l'équipe de Julien
        String rhManager = jeton("", "rh@vigil-demo.fr", List.of("manager"), Set.of("revue:decide"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/revues/" + idRevue + "/lignes/" + ligneRh.get("id"), rhManager, Map.of("decision", "garder"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var retraits = (List<Map<String, Object>>) travail().get("retraits");
        assertThat(retraits).anySatisfy(x -> assertThat(x).containsEntry("login", "lea.moreau"));
        var ret = retraits.stream().filter(x -> "lea.moreau".equals(x.get("login"))).findFirst().orElseThrow();
        appel(HttpMethod.POST, "/gestion/interne/retraits/" + ret.get("id"), JETON_CONNECTEUR, Map.of("ok", true, "resultat", "retiré"), Map.class);
        assertThat((List<?>) travail().get("retraits")).noneMatch(x -> ((Map<String, Object>) x).get("id").equals(ret.get("id")));
    }

    @Test
    @Order(5)
    void journalIntactPuisFalsifie() throws Exception {
        String admin = admin();
        var v = appel(HttpMethod.GET, "/gestion/api/journal/verifier", admin, null, Map.class).getBody();
        assertThat(v).containsEntry("intact", true);
        assertThat(((Number) v.get("entrees")).intValue()).isGreaterThan(10);
        // un attaquant avec les droits racine désactive les déclencheurs... il ne peut pas : il ajoute une ligne à la main
        racine().update("INSERT INTO vigil_gestion.log_audit (acteur, action, entite_cible, hash_precedent, hash) VALUES ('pirate', 'faux', 'x', UNHEX(REPEAT('00',32)), UNHEX(REPEAT('11',32)))");
        var v2 = appel(HttpMethod.GET, "/gestion/api/journal/verifier", admin, null, Map.class).getBody();
        assertThat(v2).containsEntry("intact", false);
        assertThat(v2.get("rupture_a")).isNotNull();
    }
}
