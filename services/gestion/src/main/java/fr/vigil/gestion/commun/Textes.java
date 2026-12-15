package fr.vigil.gestion.commun;

import java.util.regex.Pattern;

/** Texte saisi ou reçu : borné, débarrassé des caractères de contrôle, bidirectionnels et invisibles. */
public final class Textes {
    private static final Pattern CTRL = Pattern.compile("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\x7f\\u200b-\\u200f\\u202a-\\u202e\\u2066-\\u2069]");

    private Textes() {}

    public static String propre(String s, int max) {
        if (s == null) return null;
        String t = CTRL.matcher(s).replaceAll("").strip();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
