package fr.vigil.gestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jwt.JWTClaimsSet;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Jetons, droits relus à chaque requête, visage exigé des administrateurs, double validation, base verrouillée. */
class SecuriteTest extends BaseIntegration {
    @org.springframework.beans.factory.annotation.Autowired fr.vigil.gestion.journal.Journal journal;

    @Test
    void sansJetonOnEstRefuse() {
        var r = appel(HttpMethod.GET, "/gestion/api/moi", null, null, Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(r.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("Bearer");
    }

    @Test
    void jetonValideDonneLaFiche() throws Exception {
        String t = jeton("sub-employe", "employe@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        var r = appel(HttpMethod.GET, "/gestion/api/moi", t, null, Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map<?, ?>) r.getBody().get("fiche")).get("matricule")).isEqualTo("A0005");
        assertThat((List<?>) r.getBody().get("equipements")).hasSize(2);
        // les en-têtes de sécurité sont posés
        assertThat(r.getHeaders().getFirst("Strict-Transport-Security")).isNull();   // HSTS seulement en HTTPS (posé par Caddy)
        assertThat(r.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void premiereConnexionSimultaneeLieToujoursLaFiche() throws Exception {
        // l'accueil envoie plusieurs requêtes en même temps : toutes doivent trouver la fiche (lien par e-mail)
        String t = jeton("", "ines.roux@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        var res = pool.invokeAll(java.util.Collections.nCopies(6, (java.util.concurrent.Callable<Object>) () ->
                appel(HttpMethod.GET, "/gestion/api/moi", t, null, Map.class).getBody().get("fiche")));
        pool.shutdown();
        for (var f : res) assertThat(f.get()).isNotNull();
        // un AUTRE compte Vigil avec le même e-mail n'hérite pas de la fiche
        String autre = VIGIL.connecter("", "ines.roux@vigil-demo.fr", List.of("employe"), Set.of("moi:read"), List.of("pwd", "otp"));
        VIGIL.personnes.get(autre).put("id", "sub-usurpateur");
        String usurpe = VIGIL.signer(VIGIL.cle, new JWTClaimsSet.Builder().subject("sub-usurpateur").issuer(FauxVigil.EMETTEUR).audience("vigil")
                .issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + 60000)).build());
        VIGIL.personnes.put(usurpe, VIGIL.personnes.get(autre));
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", usurpe, null, Map.class).getBody().get("fiche")).isNull();
    }

    @Test
    void jetonsForgesRefuses() throws Exception {
        Date now = new Date();
        var c = new JWTClaimsSet.Builder().subject("sub-x").issuer(FauxVigil.EMETTEUR).audience("vigil").issueTime(now)
                .expirationTime(new Date(now.getTime() + 60000)).build();
        // 1. signé par une autre clé (même kid)
        String faux = VIGIL.signer(VIGIL.autreCle, c);
        VIGIL.personnes.put(faux, Map.of("id", "sub-x", "email", "x@x", "roles", List.of(), "permissions", List.of("parc:read"), "amr", List.of()));
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", faux, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // 2. « alg: none »
        String sansSignature = new com.nimbusds.jwt.PlainJWT(c).serialize();
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", sansSignature, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // 3. mauvaise audience (un jeton de double validation n'ouvre pas une session)
        String dv = VIGIL.doubleValidation("sub-employe@vigil-demo.fr", "x", "", List.of("otp", "webauthn"));
        VIGIL.personnes.put(dv, Map.of("id", "sub-employe@vigil-demo.fr", "email", "employe@vigil-demo.fr", "roles", List.of(), "permissions", List.of(), "amr", List.of()));
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", dv, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // 4. expiré
        String vieux = VIGIL.signer(VIGIL.cle, new JWTClaimsSet.Builder().subject("sub-x").issuer(FauxVigil.EMETTEUR).audience("vigil")
                .issueTime(new Date(now.getTime() - 3_600_000)).expirationTime(new Date(now.getTime() - 60_000)).build());
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", vieux, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // 5. mauvais émetteur
        String autre = VIGIL.signer(VIGIL.cle, new JWTClaimsSet.Builder().subject("sub-x").issuer("https://ailleurs").audience("vigil")
                .issueTime(now).expirationTime(new Date(now.getTime() + 60000)).build());
        assertThat(appel(HttpMethod.GET, "/gestion/api/moi", autre, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void droitsRelusAChaqueRequete() throws Exception {
        String t = jeton("sub-tech", "technicien@vigil-demo.fr", List.of("technicien"), Set.of("parc:read"));
        assertThat(appel(HttpMethod.GET, "/gestion/api/equipements", t, null, List.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        VIGIL.personnes.get(t).put("permissions", List.of());           // rôle retiré dans Vigil Sécurité
        assertThat(appel(HttpMethod.GET, "/gestion/api/equipements", t, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        VIGIL.personnes.remove(t);                                       // session fermée
        assertThat(appel(HttpMethod.GET, "/gestion/api/equipements", t, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void administrateurSansVisageRefuse() throws Exception {
        String t = VIGIL.connecter("sub-admin", "admin@vigil-demo.fr", List.of("admin"), TOUT, List.of("pwd", "otp"));
        var r = appel(HttpMethod.GET, "/gestion/api/equipements", t, null, Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(r.getHeaders().getFirst("X-Passkey-Required")).isEqualTo("1");
    }

    @Test
    void ficheParticulierePasLesAutres() throws Exception {
        String t = jeton("sub-employe2", "camille.lefevre@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        String julien = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0004'", String.class);
        assertThat(appel(HttpMethod.GET, "/gestion/api/personnes/" + julien, t, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(appel(HttpMethod.GET, "/gestion/api/personnes", t, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void injectionSqlSansEffet() throws Exception {
        String t = jeton("sub-tech2", "technicien@vigil-demo.fr", List.of("technicien"), Set.of("parc:read", "personnes:read"));
        var r = appel(HttpMethod.GET, "/gestion/api/equipements?q=' OR '1'='1", t, null, List.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody()).isEmpty();
        var r2 = appel(HttpMethod.GET, "/gestion/api/personnes?q=%25' UNION SELECT 1,2,3 -- ", t, null, List.class);
        assertThat(r2.getBody()).isEmpty();
        assertThat(appel(HttpMethod.GET, "/gestion/api/equipements?statut=rebut' OR 1=1 --", t, null, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void champInconnuRefuse() throws Exception {
        String t = jeton("sub-tech3", "technicien@vigil-demo.fr", List.of("technicien"), Set.of("tickets:open"));
        var r = appel(HttpMethod.POST, "/gestion/api/tickets", t, Map.of("titre", "x", "description", "y", "priorite", "mineure", "id_createur", 1), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void leCompteApplicatifNePeutNiModifierLeJournalNiLeSchema() {
        assertThatThrownBy(() -> jdbc.update("UPDATE log_audit SET acteur = 'x'")).hasStackTraceContaining("denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM log_audit")).hasStackTraceContaining("denied");
        assertThatThrownBy(() -> jdbc.execute("DROP TABLE ticket")).hasStackTraceContaining("denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM equipement")).hasStackTraceContaining("denied");
        // même la racine ne peut pas réécrire le journal (déclencheurs)
        journal.ecrire("test", "test.securite", "test", 1, Map.of("a", 1));
        assertThatThrownBy(() -> racine().update("UPDATE vigil_gestion.log_audit SET acteur = 'x'")).hasStackTraceContaining("ajout seul");
    }
}
