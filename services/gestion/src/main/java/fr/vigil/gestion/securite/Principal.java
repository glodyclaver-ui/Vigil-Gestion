package fr.vigil.gestion.securite;

import java.util.List;
import java.util.Set;

/** Personne connectée, telle que Vigil Sécurité la décrit À CET INSTANT (droits relus à chaque requête). */
public record Principal(String sub, String email, List<String> roles, Set<String> permissions, List<String> amr, String jeton) {
    public boolean peut(String permission) { return permissions.contains(permission); }

    @Override
    public String toString() { return "Principal[" + email + "]"; }   // jamais le jeton dans un journal
}
