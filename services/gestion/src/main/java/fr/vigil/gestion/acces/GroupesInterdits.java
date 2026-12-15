package fr.vigil.gestion.acces;

import java.util.Locale;
import java.util.Set;

/**
 * Groupes à privilèges d'Active Directory : JAMAIS accordés par Vigil Gestion, quel que soit le profil
 * ou la demande. Liste codée en dur (et dupliquée dans la base et dans le connecteur : trois verrous).
 */
public final class GroupesInterdits {
    public static final Set<String> CN = Set.of("domain admins", "enterprise admins", "schema admins", "administrators", "account operators",
            "backup operators", "server operators", "print operators", "dnsadmins", "group policy creator owners", "cert publishers",
            "key admins", "enterprise key admins", "domain controllers", "read-only domain controllers", "enterprise read-only domain controllers");

    private GroupesInterdits() {}

    public static boolean interdit(String dn) {
        if (dn == null) return true;
        String d = dn.strip().toLowerCase(Locale.ROOT);
        if (!d.startsWith("cn=")) return true;
        int fin = d.indexOf(',');
        String cn = fin < 0 ? d.substring(3) : d.substring(3, fin);
        return CN.contains(cn) || d.contains(",cn=builtin,");
    }
}
