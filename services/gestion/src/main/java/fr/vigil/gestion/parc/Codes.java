package fr.vigil.gestion.parc;

import java.security.SecureRandom;

/** Codes courts imprimés sous les QR : « EQ-7K3M-9QX2 » (alphabet sans caractères ambigus, 40 bits d'aléa). */
public final class Codes {
    private static final char[] ALPHA = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom ALEA = new SecureRandom();

    private Codes() {}

    public static String nouveau() {
        StringBuilder s = new StringBuilder("EQ-");
        for (int i = 0; i < 8; i++) {
            if (i == 4) s.append('-');
            s.append(ALPHA[ALEA.nextInt(ALPHA.length)]);
        }
        return s.toString();
    }

    public static boolean valide(String c) {
        return c != null && c.matches("^EQ-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$");
    }
}
