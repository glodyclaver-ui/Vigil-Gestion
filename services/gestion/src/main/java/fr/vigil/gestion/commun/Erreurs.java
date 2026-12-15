package fr.vigil.gestion.commun;

import java.sql.SQLException;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Réponses d'erreur au même format que les autres modules Vigil ({"detail": "..."}).
 * Jamais de trace technique vers le client ; les règles vérifiées par la base (déclencheurs,
 * contraintes) remontent comme des refus clairs.
 */
@RestControllerAdvice
public class Erreurs {
    private static final Logger LOG = LoggerFactory.getLogger(Erreurs.class);
    private static final Map<String, String> REGLES = Map.of(
            "Transition de statut interdite", "Ce changement de statut n'est pas permis (cycle de vie de l'équipement).",
            "Groupe interdit", "Ce groupe est interdit : il ne peut jamais être accordé.",
            "ck_dem_quatre_yeux", "Quatre yeux : on ne valide pas sa propre demande.",
            "ck_dem_approb", "Quatre yeux : on n'approuve pas sa propre demande.",
            "uq_attrib_ouverte", "Cet équipement est déjà attribué.",
            "ck_histo_rebut", "Pas de mise au rebut sans certificat d'effacement des disques.",
            "Le journal est en ajout seul", "Le journal ne se modifie pas.",
            "Un groupe interdit le reste", "Un groupe interdit le reste.",
            "propre manager", "Un salarié ne peut pas être son propre manager.");

    @ExceptionHandler(Refus.class)
    public ResponseEntity<Map<String, Object>> refus(Refus r) {
        var b = ResponseEntity.status(r.statut());
        if (r.entete() != null) b.header(r.entete(), r.valeurEntete());
        return b.body(Map.of("detail", r.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> validation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " : " + f.getDefaultMessage()).collect(Collectors.joining(" ; "));
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("detail", msg));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> illisible(Exception e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("detail", "Requête invalide (champ inconnu ou mal formé)."));
    }

    /** Règles vérifiées par la base : contraintes (CHECK, UNIQUE, FK) et déclencheurs (SIGNAL SQLSTATE '45000'). */
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<Map<String, Object>> integrite(org.springframework.dao.DataAccessException e) {
        boolean regle = e instanceof DataIntegrityViolationException
                || (e.getMostSpecificCause() instanceof SQLException sq && ("45000".equals(sq.getSQLState()) || "HY000".equals(sq.getSQLState())
                    && sq.getMessage() != null && sq.getMessage().startsWith("Check constraint")));
        if (!regle) return inattendue(e);
        String brut = e.getMostSpecificCause() instanceof SQLException s ? s.getMessage() : String.valueOf(e.getMostSpecificCause());
        for (var r : REGLES.entrySet()) {
            if (brut != null && brut.contains(r.getKey())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("detail", r.getValue()));
            }
        }
        if (brut != null && brut.contains("Duplicate entry")) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("detail", "Cette valeur existe déjà."));
        }
        LOG.warn("Contrainte de la base refusée : {}", brut);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("detail", "Opération refusée par les règles de la base."));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> absent(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("detail", "Introuvable."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> inattendue(Exception e) {
        LOG.error("Erreur non gérée", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("detail", "Erreur interne."));
    }
}
