package fr.vigil.gestion.securite;

import com.nimbusds.jwt.JWTClaimsSet;
import fr.vigil.gestion.commun.Refus;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Double validation (code + visage) d'une action critique : un jeton émis par Vigil Sécurité pour
 * CETTE action, CETTE cible et CETTE personne, utilisable une seule fois (jti consommé dans Redis,
 * même clé que les autres modules : consommé ici, il ne sert plus nulle part).
 */
@Component
public class DoubleValidation {
    private final ClientVigilSecurite client;
    private final StringRedisTemplate redis;

    public DoubleValidation(ClientVigilSecurite client, StringRedisTemplate redis) {
        this.client = client;
        this.redis = redis;
    }

    public void consommer(Principal p, String action, String cible) {
        HttpServletRequest req = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        String jeton = req.getHeader("X-Step-Up");
        if (jeton == null || jeton.isBlank()) {
            throw new Refus(HttpStatus.FORBIDDEN, "Double validation requise.", "X-Step-Up-Required", action);
        }
        JWTClaimsSet c;
        try {
            c = client.verifier(jeton.strip(), ClientVigilSecurite.AUD_DOUBLE_VALIDATION);
        } catch (Refus r) {
            throw Refus.interdit("Double validation expirée ou invalide.");
        }
        try {
            String act = c.getStringClaim("act");
            String tgt = c.getStringClaim("tgt");
            List<String> amr = c.getStringListClaim("amr");
            if (!p.sub().equals(c.getSubject()) || !action.equals(act) || !cible.equals(tgt == null ? "" : tgt)) {
                throw Refus.interdit("Double validation non valable pour cette action.");
            }
            if (amr == null || !amr.contains("otp") || !amr.contains("webauthn")) {
                throw Refus.interdit("Code et visage exigés.");
            }
            if (c.getJWTID() == null || c.getJWTID().isBlank()) throw Refus.interdit("Double validation invalide.");
            long ttl = Math.max(1, (c.getExpirationTime().getTime() - System.currentTimeMillis()) / 1000 + 5);
            Boolean premier = redis.opsForValue().setIfAbsent("stepup:used:" + c.getJWTID(), "1", Duration.ofSeconds(ttl));
            if (!Boolean.TRUE.equals(premier)) {
                throw Refus.interdit("Double validation déjà utilisée.");
            }
        } catch (Refus r) {
            throw r;
        } catch (Exception e) {
            throw Refus.interdit("Double validation expirée ou invalide.");
        }
    }
}
