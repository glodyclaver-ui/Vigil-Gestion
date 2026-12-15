package fr.vigil.gestion.commun;

import org.springframework.http.HttpStatus;

/** Refus métier : un statut HTTP et un message clair, en français, sans détail technique. */
public class Refus extends RuntimeException {
    private final HttpStatus statut;
    private final String entete;
    private final String valeurEntete;

    public Refus(HttpStatus statut, String message) { this(statut, message, null, null); }

    public Refus(HttpStatus statut, String message, String entete, String valeurEntete) {
        super(message);
        this.statut = statut;
        this.entete = entete;
        this.valeurEntete = valeurEntete;
    }

    public HttpStatus statut() { return statut; }
    public String entete() { return entete; }
    public String valeurEntete() { return valeurEntete; }

    public static Refus introuvable(String quoi) { return new Refus(HttpStatus.NOT_FOUND, quoi + " introuvable."); }
    public static Refus conflit(String message) { return new Refus(HttpStatus.CONFLICT, message); }
    public static Refus invalide(String message) { return new Refus(HttpStatus.UNPROCESSABLE_ENTITY, message); }
    public static Refus interdit(String message) { return new Refus(HttpStatus.FORBIDDEN, message); }
}
