package fr.vigil.gestion.securite;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.Ed25519Verifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import fr.vigil.gestion.VigilProperties;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.databind.ObjectMapper;
import fr.vigil.gestion.commun.Refus;

/**
 * Lien avec Vigil Sécurité.
 * <ol>
 *   <li>La signature est vérifiée ICI avec la clé publique publiée (JWKS) : EdDSA/Ed25519 imposé,
 *       émetteur, audience et dates contrôlés. Un jeton forgé ou d'un autre algorithme ne passe jamais.</li>
 *   <li>Les droits ne sont PAS lus dans le jeton : ils sont redemandés à /auth/me à chaque requête.
 *       Retirer un rôle ou fermer une session prend effet immédiatement.</li>
 * </ol>
 */
@Component
public class ClientVigilSecurite {
    public static final String AUD_ACCES = "vigil";
    public static final String AUD_DOUBLE_VALIDATION = "vigil-stepup";

    private final String base;
    private final String emetteur;
    private final HttpClient http;
    private final ObjectMapper json;
    private volatile Map<String, OctetKeyPair> cles = Map.of();
    private volatile Instant chargeesLe = Instant.EPOCH;

    public ClientVigilSecurite(VigilProperties props, ObjectMapper json) {
        this.base = props.auth().internalUrl().replaceAll("/+$", "");
        this.emetteur = props.auth().issuer();
        this.json = json;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** Clés gardées 5 min ; un « kid » inconnu force un rechargement, au plus toutes les 30 s. */
    private synchronized void recharger(boolean force) {
        long age = Duration.between(chargeesLe, Instant.now()).toSeconds();
        if (!cles.isEmpty() && age < (force ? 30 : 300)) return;
        try {
            var r = http.send(HttpRequest.newBuilder(URI.create(base + "/.well-known/jwks.json"))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new IllegalStateException("JWKS " + r.statusCode());
            Map<String, OctetKeyPair> m = new ConcurrentHashMap<>();
            for (JWK k : JWKSet.parse(r.body()).getKeys()) {
                if (k instanceof OctetKeyPair okp && Curve.Ed25519.equals(okp.getCurve()) && okp.getKeyID() != null && !okp.isPrivate()) {
                    m.put(okp.getKeyID(), okp);
                }
            }
            cles = m;
            chargeesLe = Instant.now();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Vigil Sécurité indisponible.");
        } catch (Exception e) {
            if (cles.isEmpty()) throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Vigil Sécurité indisponible.");
        }
    }

    /** Vérifie signature, algorithme, émetteur, audience et dates. Renvoie les claims, sinon 401. */
    public JWTClaimsSet verifier(String jeton, String audience) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(jeton);
        } catch (Exception e) {
            throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
        }
        if (!JWSAlgorithm.EdDSA.equals(jwt.getHeader().getAlgorithm()) && !JWSAlgorithm.Ed25519.equals(jwt.getHeader().getAlgorithm())) {
            throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
        }
        String kid = jwt.getHeader().getKeyID();
        recharger(false);
        if (kid == null || !cles.containsKey(kid)) recharger(true);
        OctetKeyPair cle = kid == null ? null : cles.get(kid);
        if (cle == null) throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
        try {
            if (!jwt.verify(new Ed25519Verifier(cle))) throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
            JWTClaimsSet c = jwt.getJWTClaimsSet();
            Date maintenant = new Date();
            Date exp = c.getExpirationTime();
            Date iat = c.getIssueTime();
            if (exp == null || iat == null || c.getSubject() == null || c.getAudience() == null || c.getIssuer() == null) {
                throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
            }
            if (!exp.after(maintenant) || iat.getTime() > maintenant.getTime() + 60_000) {
                throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide ou expiré.");
            }
            if (!emetteur.equals(c.getIssuer()) || !c.getAudience().contains(audience)) {
                throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
            }
            return c;
        } catch (Refus r) {
            throw r;
        } catch (Exception e) {
            throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton invalide.");
        }
    }

    /** Droits actuels, redemandés à Vigil Sécurité (et cohérents avec le jeton). */
    public Principal principal(String jeton) {
        JWTClaimsSet c = verifier(jeton, AUD_ACCES);
        JsonNode me;
        try {
            var r = http.send(HttpRequest.newBuilder(URI.create(base + "/auth/me")).timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + jeton).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 401) throw new Refus(HttpStatus.UNAUTHORIZED, "Session fermée ou expirée.");
            if (r.statusCode() != 200) throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Vigil Sécurité indisponible.");
            me = json.readTree(r.body());
        } catch (Refus e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Vigil Sécurité indisponible.");
        } catch (Exception e) {
            throw new Refus(HttpStatus.SERVICE_UNAVAILABLE, "Vigil Sécurité indisponible.");
        }
        if (!c.getSubject().equals(me.path("id").asText())) throw new Refus(HttpStatus.UNAUTHORIZED, "Jeton incohérent.");
        List<String> roles = new ArrayList<>();
        me.path("roles").forEach(n -> roles.add(n.asText()));
        var perms = new HashSet<String>();
        me.path("permissions").forEach(n -> perms.add(n.asText()));
        List<String> amr = new ArrayList<>();
        me.path("amr").forEach(n -> amr.add(n.asText()));
        return new Principal(c.getSubject(), me.path("email").asText(""), List.copyOf(roles), java.util.Set.copyOf(perms), List.copyOf(amr), jeton);
    }

}
