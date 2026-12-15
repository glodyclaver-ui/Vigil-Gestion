package fr.vigil.gestion.securite;

import fr.vigil.gestion.commun.Refus;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Contrôle d'accès côté serveur, à CHAQUE requête. Le front-end ne décide jamais :
 * chaque méthode de contrôleur appelle {@link #exiger(String)} avant de toucher aux données.
 */
@Component
public class Acces {
    static final String ATTR = "vigil.principal";
    public static final Set<String> ROLES_FORTS = Set.of("admin", "superadmin");   // mêmes règles que Vigil Sécurité

    private final ClientVigilSecurite client;

    public Acces(ClientVigilSecurite client) { this.client = client; }

    private static HttpServletRequest requete() {
        var a = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return a.getRequest();
    }

    /** La personne connectée (jeton vérifié + droits relus) ; 401 sinon. Calculé une fois par requête. */
    public Principal moi() {
        HttpServletRequest req = requete();
        Object deja = req.getAttribute(ATTR);
        if (deja instanceof Principal p) return p;
        String auth = req.getHeader("Authorization");
        if (auth == null || !auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new Refus(HttpStatus.UNAUTHORIZED, "Authentification requise.", "WWW-Authenticate", "Bearer");
        }
        Principal p = client.principal(auth.substring(7).strip());
        req.setAttribute(ATTR, p);
        return p;
    }

    /** Exige une permission (et le visage pour les rôles d'administration). */
    public Principal exiger(String permission) {
        Principal p = moi();
        if (!p.peut(permission)) throw Refus.interdit("Permission refusée.");
        if (p.roles().stream().anyMatch(ROLES_FORTS::contains) && !p.amr().contains("webauthn")) {
            throw new Refus(HttpStatus.FORBIDDEN, "Connexion avec reconnaissance faciale requise pour l'administration.", "X-Passkey-Required", "1");
        }
        return p;
    }

    /** Exige au moins une des permissions. */
    public Principal exigerUne(String... permissions) {
        Principal p = moi();
        for (String perm : permissions) if (p.peut(perm)) return exiger(perm);
        throw Refus.interdit("Permission refusée.");
    }
}
