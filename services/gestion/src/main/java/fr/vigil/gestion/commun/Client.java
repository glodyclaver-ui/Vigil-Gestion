package fr.vigil.gestion.commun;

import fr.vigil.gestion.VigilProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Adresse et appareil du client. X-Forwarded-For n'est cru que s'il vient d'un proxy de confiance. */
@Component
public class Client {
    private record Reseau(BigInteger base, int bits, int longueur) {}
    private final List<Reseau> confiance = new ArrayList<>();

    public Client(VigilProperties props) {
        for (String cidr : props.trustedProxies().split(",")) {
            String[] p = cidr.strip().split("/");
            try {
                byte[] b = InetAddress.getByName(p[0]).getAddress();
                confiance.add(new Reseau(new BigInteger(1, b), Integer.parseInt(p[1]), b.length * 8));
            } catch (Exception e) {
                throw new IllegalArgumentException("TRUSTED_PROXIES invalide : " + cidr);
            }
        }
    }

    private boolean deConfiance(String ip) {
        try {
            byte[] b = InetAddress.getByName(ip).getAddress();
            BigInteger v = new BigInteger(1, b);
            for (Reseau r : confiance) {
                if (r.longueur() != b.length * 8) continue;
                int decal = r.longueur() - r.bits();
                if (v.shiftRight(decal).equals(r.base().shiftRight(decal))) return true;
            }
        } catch (Exception ignore) {
            return false;
        }
        return false;
    }

    private static boolean adresseLitterale(String s) {
        return s.matches("^[0-9.]{7,15}$") || s.matches("^[0-9a-fA-F:]{2,39}$");
    }

    public String ip() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra)) return null;
        HttpServletRequest req = sra.getRequest();
        String ip = req.getRemoteAddr();
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && deConfiance(ip)) {
            String[] parts = xff.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String cand = parts[i].strip();
                if (!adresseLitterale(cand)) break;
                ip = cand;
                if (!deConfiance(cand)) break;
            }
        }
        return ip;
    }

    public String appareil() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra)) return "service";
        return Textes.propre(sra.getRequest().getHeader("User-Agent"), 120);
    }
}
