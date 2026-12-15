package fr.vigil.gestion;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.Ed25519Signer;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Vigil Sécurité simulé pour les tests : JWKS, /auth/me (droits relus à chaque requête), départ interne. */
public class FauxVigil {
    public static final String EMETTEUR = "https://vigil.test";
    public final OctetKeyPair cle;
    public final OctetKeyPair autreCle;        // clé d'un attaquant (même kid)
    private final HttpServer serveur;
    public final Map<String, Map<String, Object>> personnes = new ConcurrentHashMap<>();   // jeton → réponse /auth/me
    public final List<String> departs = Collections.synchronizedList(new ArrayList<>());
    public final String cleInterne = "cle-interne-de-test-0123456789abcdef0123456789";

    public FauxVigil() throws Exception {
        cle = new OctetKeyPairGenerator(Curve.Ed25519).keyID("k1").generate();
        autreCle = new OctetKeyPairGenerator(Curve.Ed25519).keyID("k1").generate();
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/.well-known/jwks.json", ex -> {
            byte[] b = new JWKSet(cle.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        serveur.createContext("/auth/me", ex -> {
            String a = ex.getRequestHeaders().getFirst("Authorization");
            var me = a == null ? null : personnes.get(a.substring(7));
            if (me == null) {
                ex.sendResponseHeaders(401, -1);
                ex.close();
                return;
            }
            byte[] b = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(me);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        serveur.createContext("/auth/internal/offboard", ex -> {
            // comme uvicorn : une demande de passage en HTTP/2 en clair (h2c) est refusée
            if (ex.getRequestHeaders().containsKey("Upgrade")) {
                ex.sendResponseHeaders(400, -1);
                ex.close();
                return;
            }
            if (!cleInterne.equals(ex.getRequestHeaders().getFirst("X-Internal-Key"))) {
                ex.sendResponseHeaders(403, -1);
                ex.close();
                return;
            }
            departs.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = "{\"sessions_fermees\":2}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        serveur.start();
    }

    public String url() { return "http://127.0.0.1:" + serveur.getAddress().getPort(); }

    public String signer(OctetKeyPair k, JWTClaimsSet c) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.EdDSA).keyID(k.getKeyID()).type(JOSEObjectType.JWT).build(), c);
        jwt.sign(new Ed25519Signer(k));
        return jwt.serialize();
    }

    /** Jeton d'accès + droits côté « Vigil Sécurité ». */
    public String connecter(String subIgnore, String email, List<String> roles, Set<String> permissions, List<String> amr) throws Exception {
        String sub = "sub-" + email;   // une personne = un identifiant, comme dans Vigil Sécurité
        Date now = new Date();
        String t = signer(cle, new JWTClaimsSet.Builder().subject(sub).issuer(EMETTEUR).audience("vigil").issueTime(now)
                .expirationTime(new Date(now.getTime() + 900_000)).jwtID(UUID.randomUUID().toString()).claim("email", email).build());
        Map<String, Object> me = new HashMap<>();
        me.put("id", sub);
        me.put("email", email);
        me.put("roles", roles);
        me.put("permissions", new ArrayList<>(permissions));
        me.put("amr", amr);
        personnes.put(t, me);
        return t;
    }

    public String doubleValidation(String sub, String action, String cible, List<String> amr) throws Exception {
        Date now = new Date();
        return signer(cle, new JWTClaimsSet.Builder().subject(sub).issuer(EMETTEUR).audience("vigil-stepup").issueTime(now)
                .expirationTime(new Date(now.getTime() + 300_000)).jwtID(UUID.randomUUID().toString()).claim("act", action).claim("tgt", cible)
                .claim("amr", amr).build());
    }

    public void arreter() { serveur.stop(0); }
}
