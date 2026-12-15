package fr.vigil.gestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class LicencesTicketsTest extends BaseIntegration {

    @Test
    @SuppressWarnings("unchecked")
    void sieges_cleChiffree_revelationCritique() throws Exception {
        String admin = VIGIL.connecter("sub-admin-lic", "admin@vigil-demo.fr", List.of("admin"), TOUT, List.of("pwd", "otp", "webauthn"));
        var cree = appel(HttpMethod.POST, "/gestion/api/licences", admin, Map.of("logiciel", "Visio Pro", "type_licence", "perpetuelle",
                "mode_attribution", "par_personne", "nb_postes_max", 1, "cle_produit", "ABCDE-12345-FGHIJ-67890"), Map.class);
        assertThat(cree.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = ((Number) cree.getBody().get("id")).longValue();
        // la clé n'est jamais en clair dans la base
        byte[] stocke = jdbc.queryForObject("SELECT cle_produit_chiffree FROM licence WHERE id_lic = ?", byte[].class, id);
        assertThat(new String(stocke, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("ABCDE");
        // un siège, deux personnes : la seconde est refusée
        String lea = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0005'", String.class);
        String hugo = jdbc.queryForObject("SELECT BIN_TO_UUID(uuid_public, 1) FROM utilisateur WHERE matricule = 'A0008'", String.class);
        assertThat(appel(HttpMethod.POST, "/gestion/api/licences/" + id + "/affectations", admin, Map.of("personne", lea), Map.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var plein = appel(HttpMethod.POST, "/gestion/api/licences/" + id + "/affectations", admin, Map.of("personne", hugo), Map.class);
        assertThat(plein.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // révéler la clé : double validation obligatoire
        assertThat(appel(HttpMethod.POST, "/gestion/api/licences/" + id + "/cle", admin, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String dv = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "lic:reveal", String.valueOf(id), List.of("otp", "webauthn"));
        var cle = appel(HttpMethod.POST, "/gestion/api/licences/" + id + "/cle", admin, null, Map.class, "X-Step-Up", dv);
        assertThat(cle.getBody()).containsEntry("cle_produit", "ABCDE-12345-FGHIJ-67890");
        assertThat(cle.getHeaders().getCacheControl()).contains("no-store");
        // une clé chiffrée recopiée sur une autre licence est illisible (identifiant en donnée associée)
        racine().update("UPDATE vigil_gestion.licence SET cle_produit_chiffree = ?, id_cle_chiffrement = (SELECT k FROM (SELECT id_cle_chiffrement k FROM vigil_gestion.licence WHERE id_lic = ?) x) WHERE id_lic = 2", stocke, id);
        String dv2 = VIGIL.doubleValidation("sub-admin@vigil-demo.fr", "lic:reveal", "2", List.of("otp", "webauthn"));
        assertThat(appel(HttpMethod.POST, "/gestion/api/licences/2/cle", admin, null, Map.class, "X-Step-Up", dv2).getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        racine().update("UPDATE vigil_gestion.licence SET cle_produit_chiffree = NULL, id_cle_chiffrement = NULL WHERE id_lic = 2");
        // conformité
        var liste = (List<Map<String, Object>>) (List<?>) appel(HttpMethod.GET, "/gestion/api/licences", admin, null, List.class).getBody();
        assertThat(liste).anySatisfy(l -> assertThat(l.get("conformite")).isEqualTo("echeance_proche"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ticketsVisibilite_sla_piecesJointes() throws Exception {
        String camille = jeton("sub-camille", "camille.lefevre@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        String hugo = jeton("sub-paul", "paul.durand@vigil-demo.fr", List.of("employe"), Set.of("moi:read", "tickets:open"));
        String tech = jeton("sub-tech-t", "technicien@vigil-demo.fr", List.of("technicien"), Set.of("tickets:read", "tickets:work", "tickets:open", "parc:read"));
        var t = appel(HttpMethod.POST, "/gestion/api/tickets", camille, Map.of("titre", "Clavier <b>HS</b>", "description", "<script>alert(1)</script> touches mortes",
                "priorite", "critique"), Map.class);
        assertThat(t.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = ((Number) t.getBody().get("id")).longValue();
        // SLA critique : 4 h
        var d = appel(HttpMethod.GET, "/gestion/api/tickets/" + id, camille, null, Map.class).getBody();
        assertThat(((Number) d.get("minutes_restantes")).intValue()).isBetween(235, 240);
        // stocké tel quel (texte), jamais interprété : l'interface l'affiche avec textContent
        assertThat(d.get("description")).isEqualTo("<script>alert(1)</script> touches mortes");
        // un autre salarié ne le voit pas (et ne sait même pas qu'il existe)
        assertThat(appel(HttpMethod.GET, "/gestion/api/tickets/" + id, hugo, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat((List<?>) appel(HttpMethod.GET, "/gestion/api/tickets", hugo, null, List.class).getBody())
                .noneMatch(x -> ((Map<String, Object>) x).get("id").equals((int) id));
        // le demandeur ne fait pas avancer le ticket lui-même
        assertThat(appel(HttpMethod.POST, "/gestion/api/tickets/" + id + "/statut", camille, Map.of("statut", "resolu"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(appel(HttpMethod.POST, "/gestion/api/tickets/" + id + "/prendre", tech, null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        // pièce jointe : un exécutable déguisé en PNG est refusé
        assertThat(joindre(camille, id, "photo.png", new byte[]{'M', 'Z', (byte) 0x90, 0, 3, 0}).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        // une vraie image est ré-encodée et téléchargeable, en pièce jointe
        var img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        var pj = joindre(camille, id, "../../etc/passwd.png", out.toByteArray());
        assertThat(pj.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(pj.getBody()).containsEntry("analyse_av", "saine");
        var dl = appel(HttpMethod.GET, "/gestion/api/tickets/" + id + "/pieces/" + pj.getBody().get("id"), tech, null, byte[].class);
        assertThat(dl.getHeaders().getFirst("Content-Disposition")).startsWith("attachment").doesNotContain("/");
        // un PDF sans antivirus configuré reste bloqué
        var pdf = joindre(camille, id, "devis.pdf", "%PDF-1.4\n%%EOF".getBytes());
        assertThat(pdf.getBody()).containsEntry("analyse_av", "en_attente");
        assertThat(appel(HttpMethod.GET, "/gestion/api/tickets/" + id + "/pieces/" + pdf.getBody().get("id"), tech, null, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        // résolu par le support, puis clos par le demandeur
        assertThat(appel(HttpMethod.POST, "/gestion/api/tickets/" + id + "/statut", tech, Map.of("statut", "resolu", "commentaire", "Clavier remplacé"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(appel(HttpMethod.POST, "/gestion/api/tickets/" + id + "/statut", camille, Map.of("statut", "clos"), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> joindre(String jeton, long id, String nom, byte[] contenu) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jeton);
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        var corps = new LinkedMultiValueMap<String, Object>();
        corps.add("fichier", new ByteArrayResource(contenu) {
            @Override
            public String getFilename() { return nom; }
        });
        return http.exchange("/gestion/api/tickets/" + id + "/pieces", HttpMethod.POST, new HttpEntity<>(corps, h), Map.class);
    }
}
