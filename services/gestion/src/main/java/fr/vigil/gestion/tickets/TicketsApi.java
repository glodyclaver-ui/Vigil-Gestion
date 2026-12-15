package fr.vigil.gestion.tickets;

import fr.vigil.gestion.commun.Refus;
import fr.vigil.gestion.commun.Textes;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.parc.Parc;
import fr.vigil.gestion.personnes.Personnes;
import fr.vigil.gestion.securite.Acces;
import fr.vigil.gestion.securite.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Support : tickets avec délai (SLA) calculé à l'ouverture selon la priorité, escalade signalée,
 * ouverture possible depuis le QR d'un équipement. Un salarié voit ses tickets ; le support voit tout.
 */
@RestController
@RequestMapping("/gestion/api/tickets")
public class TicketsApi {
    static final Set<String> PRIORITES = Set.of("critique", "majeure", "mineure");
    static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "ouvert", Set.of("en_cours", "en_attente", "resolu"),
            "en_cours", Set.of("en_attente", "resolu"),
            "en_attente", Set.of("en_cours", "resolu"),
            "resolu", Set.of("clos", "en_cours"),
            "clos", Set.of());
    private static final String COLONNES = "SELECT t.id_ticket AS id, t.titre, t.priorite, t.statut, t.date_creation, t.echeance_sla, t.date_cloture, "
            + "t.ouvert_par_qr, e.code_court AS equipement, CONCAT(c.prenom, ' ', c.nom) AS createur, CONCAT(tk.prenom, ' ', tk.nom) AS technicien, "
            + "(t.statut NOT IN ('resolu','clos') AND UTC_TIMESTAMP() > t.echeance_sla) AS en_retard, "
            + "(t.statut NOT IN ('resolu','clos') AND UTC_TIMESTAMP() > DATE_ADD(t.date_creation, INTERVAL s.escalade_minutes MINUTE)) AS a_escalader, "
            + "TIMESTAMPDIFF(MINUTE, UTC_TIMESTAMP(), t.echeance_sla) AS minutes_restantes "
            + "FROM ticket t JOIN politique_sla s ON s.priorite = t.priorite JOIN utilisateur c ON c.id_user = t.id_createur "
            + "LEFT JOIN utilisateur tk ON tk.id_user = t.id_technicien LEFT JOIN equipement e ON e.id_equip = t.id_equip ";

    private final JdbcTemplate jdbc;
    private final Acces acces;
    private final Personnes personnes;
    private final Parc parc;
    private final Journal journal;
    private final PiecesJointes pieces;

    public TicketsApi(JdbcTemplate jdbc, Acces acces, Personnes personnes, Parc parc, Journal journal, PiecesJointes pieces) {
        this.jdbc = jdbc;
        this.acces = acces;
        this.personnes = personnes;
        this.parc = parc;
        this.journal = journal;
        this.pieces = pieces;
    }

    @GetMapping
    public List<Map<String, Object>> liste(@RequestParam(required = false) String statut, @RequestParam(defaultValue = "false") boolean miens) {
        Principal p = acces.exigerUne("tickets:read", "tickets:open");
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(COLONNES + "WHERE 1=1");
        if (!p.peut("tickets:read") || miens) {
            var f = personnes.fiche(p);
            sql.append(p.peut("tickets:read") ? " AND t.id_technicien = ?" : " AND t.id_createur = ?");
            args.add(f.id());
        }
        if ("ouverts".equals(statut)) {
            sql.append(" AND t.statut NOT IN ('resolu','clos')");
        } else if (statut != null && !statut.isBlank()) {
            if (!TRANSITIONS.containsKey(statut)) throw Refus.invalide("Statut inconnu.");
            sql.append(" AND t.statut = ?");
            args.add(statut);
        }
        sql.append(" ORDER BY (t.statut IN ('resolu','clos')), t.echeance_sla LIMIT 500");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    @GetMapping("/sla")
    public List<Map<String, Object>> sla() {
        acces.exigerUne("tickets:read", "tickets:open");
        return jdbc.queryForList("SELECT priorite, delai_minutes, escalade_minutes FROM politique_sla ORDER BY delai_minutes");
    }

    private Map<String, Object> lireAutorise(long id, Principal p) {
        List<Map<String, Object>> l = jdbc.queryForList(COLONNES + "WHERE t.id_ticket = ?", id);
        if (l.isEmpty()) throw Refus.introuvable("Ticket");
        if (!p.peut("tickets:read")) {
            var f = personnes.fiche(p);
            Long createur = jdbc.queryForObject("SELECT id_createur FROM ticket WHERE id_ticket = ?", Long.class, id);
            if (createur == null || createur != f.id()) throw Refus.introuvable("Ticket");   // ne pas révéler l'existence
        }
        return new LinkedHashMap<>(l.get(0));
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        Principal p = acces.exigerUne("tickets:read", "tickets:open");
        Map<String, Object> r = lireAutorise(id, p);
        r.put("description", jdbc.queryForObject("SELECT description FROM ticket WHERE id_ticket = ?", String.class, id));
        r.put("commentaires", jdbc.queryForList("SELECT CONCAT(u.prenom, ' ', u.nom) AS auteur, c.texte, c.le FROM ticket_commentaire c "
                + "JOIN utilisateur u ON u.id_user = c.id_auteur WHERE c.id_ticket = ? ORDER BY c.id_com", id));
        r.put("pieces", jdbc.queryForList("SELECT id_piece AS id, nom_affiche, type_mime, taille_octets, analyse_av FROM piece_jointe WHERE id_ticket = ? "
                + "ORDER BY id_piece", id));
        return r;
    }

    public record NouveauTicket(@NotBlank @Size(max = 160) String titre, @NotBlank @Size(max = 5000) String description,
                                @NotBlank String priorite, String equipement, boolean ouvertParQr) {}

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> ouvrir(@Valid @RequestBody NouveauTicket b) {
        Principal p = acces.exigerUne("tickets:open", "tickets:work");
        if (!PRIORITES.contains(b.priorite())) throw Refus.invalide("Priorité inconnue.");
        var f = personnes.fiche(p);
        Long idEquip = null;
        if (b.equipement() != null && !b.equipement().isBlank()) idEquip = parc.parCode(b.equipement()).id();
        Integer delai = jdbc.queryForObject("SELECT delai_minutes FROM politique_sla WHERE priorite = ?", Integer.class, b.priorite());
        LocalDateTime echeance = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(delai);
        jdbc.update("INSERT INTO ticket (titre, description, priorite, id_createur, id_equip, ouvert_par_qr, echeance_sla) VALUES (?,?,?,?,?,?,?)",
                Textes.propre(b.titre(), 160), b.description().replace("\u0000", "").strip(), b.priorite(), f.id(), idEquip,
                b.ouvertParQr() && idEquip != null, echeance);
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        journal.ecrire(p.email(), "ticket.ouvert", "ticket", id, Map.of("priorite", b.priorite()));
        return Map.of("id", id, "echeance_sla", echeance.toString());
    }

    @PostMapping("/{id}/prendre")
    @Transactional
    public Map<String, Object> prendre(@PathVariable long id) {
        Principal p = acces.exiger("tickets:work");
        var f = personnes.fiche(p);
        int n = jdbc.update("UPDATE ticket SET id_technicien = ?, statut = IF(statut = 'ouvert', 'en_cours', statut) WHERE id_ticket = ? AND statut <> 'clos'", f.id(), id);
        if (n == 0) throw Refus.introuvable("Ticket");
        journal.ecrire(p.email(), "ticket.pris", "ticket", id, Map.of());
        return Map.of("id", id);
    }

    public record ChangerStatut(@NotBlank String statut, @Size(max = 2000) String commentaire) {}

    @PostMapping("/{id}/statut")
    @Transactional
    public Map<String, Object> statut(@PathVariable long id, @Valid @RequestBody ChangerStatut b) {
        Principal p = acces.exigerUne("tickets:work", "tickets:open");
        var f = personnes.fiche(p);
        Map<String, Object> t = lireAutorise(id, p);
        String actuel = (String) t.get("statut");
        if (!TRANSITIONS.getOrDefault(actuel, Set.of()).contains(b.statut())) throw Refus.conflit("Passage de « " + actuel + " » à « " + b.statut() + " » impossible.");
        // un demandeur peut seulement clore (ou rouvrir) un ticket résolu
        if (!p.peut("tickets:work") && !"resolu".equals(actuel)) throw Refus.interdit("Seul le support fait avancer un ticket.");
        jdbc.update("UPDATE ticket SET statut = ?, date_cloture = IF(? IN ('resolu','clos'), COALESCE(date_cloture, UTC_TIMESTAMP()), NULL) WHERE id_ticket = ?",
                b.statut(), b.statut(), id);
        if (b.commentaire() != null && !b.commentaire().isBlank()) {
            jdbc.update("INSERT INTO ticket_commentaire (id_ticket, id_auteur, texte) VALUES (?,?,?)", id, f.id(), b.commentaire().replace("\u0000", "").strip());
        }
        journal.ecrire(p.email(), "ticket.statut", "ticket", id, Map.of("de", actuel, "vers", b.statut()));
        return Map.of("id", id, "statut", b.statut());
    }

    public record Commentaire(@NotBlank @Size(max = 2000) String texte) {}

    @PostMapping("/{id}/commentaires")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> commenter(@PathVariable long id, @Valid @RequestBody Commentaire b) {
        Principal p = acces.exigerUne("tickets:work", "tickets:open");
        var f = personnes.fiche(p);
        Map<String, Object> t = lireAutorise(id, p);
        if ("clos".equals(t.get("statut"))) throw Refus.conflit("Ticket clos.");
        jdbc.update("INSERT INTO ticket_commentaire (id_ticket, id_auteur, texte) VALUES (?,?,?)", id, f.id(), b.texte().replace("\u0000", "").strip());
        return Map.of("ok", true);
    }

    @PostMapping(value = "/{id}/pieces", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> joindre(@PathVariable long id, @RequestParam("fichier") MultipartFile fichier) throws Exception {
        Principal p = acces.exigerUne("tickets:work", "tickets:open");
        Map<String, Object> t = lireAutorise(id, p);
        if ("clos".equals(t.get("statut"))) throw Refus.conflit("Ticket clos.");
        if (fichier.isEmpty() || fichier.getSize() > 10L * 1024 * 1024) throw Refus.invalide("Fichier vide ou trop gros (10 Mo maximum).");
        Integer nb = jdbc.queryForObject("SELECT COUNT(*) FROM piece_jointe WHERE id_ticket = ?", Integer.class, id);
        if (nb != null && nb >= 10) throw Refus.conflit("10 pièces jointes maximum par ticket.");
        var a = pieces.analyser(fichier.getBytes());
        if (a == null) throw Refus.invalide("Type de fichier refusé : PNG, JPEG, PDF ou texte uniquement.");
        if ("infectee".equals(a.etat())) {
            journal.ecrire(p.email(), "ticket.piece_infectee", "ticket", id, Map.of("type", a.mime()));
            throw Refus.invalide("Fichier refusé par l'antivirus.");
        }
        String nomAffiche = Textes.propre(fichier.getOriginalFilename() == null ? "piece" : fichier.getOriginalFilename(), 160)
                .replaceAll("[\\\\/:*?\"<>|]", "_");
        String nom = pieces.enregistrer(a.contenu());
        jdbc.update("INSERT INTO piece_jointe (id_ticket, nom_affiche, nom_stockage, type_mime, taille_octets, analyse_av) VALUES (?,?,?,?,?,?)",
                id, nomAffiche, nom, a.mime(), a.contenu().length, a.etat());
        Long idPiece = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        journal.ecrire(p.email(), "ticket.piece", "ticket", id, Map.of("type", a.mime(), "analyse", a.etat()));
        return Map.of("id", idPiece, "analyse_av", a.etat());
    }

    /** Téléchargement : uniquement si sain ; toujours en pièce jointe, jamais affiché dans la page. */
    @GetMapping("/{id}/pieces/{piece}")
    public ResponseEntity<byte[]> telecharger(@PathVariable long id, @PathVariable long piece) throws Exception {
        Principal p = acces.exigerUne("tickets:read", "tickets:open");
        lireAutorise(id, p);
        List<Map<String, Object>> l = jdbc.queryForList("SELECT nom_affiche, nom_stockage, type_mime, analyse_av FROM piece_jointe WHERE id_piece = ? AND id_ticket = ?", piece, id);
        if (l.isEmpty()) throw Refus.introuvable("Pièce jointe");
        var m = l.get(0);
        if (!"saine".equals(m.get("analyse_av"))) throw Refus.conflit("Pièce en attente d'analyse antivirus : téléchargement bloqué.");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType((String) m.get("type_mime")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) m.get("nom_affiche"), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(pieces.lire((String) m.get("nom_stockage")));
    }

    @GetMapping("/synthese")
    public Map<String, Object> synthese() {
        acces.exiger("tickets:read");
        return jdbc.queryForMap("SELECT SUM(t.statut NOT IN ('resolu','clos')) AS ouverts, "
                + "SUM(t.statut NOT IN ('resolu','clos') AND UTC_TIMESTAMP() > t.echeance_sla) AS en_retard, "
                + "SUM(t.statut NOT IN ('resolu','clos') AND t.id_technicien IS NULL) AS non_assignes, "
                + "SUM(t.date_cloture >= DATE_SUB(UTC_TIMESTAMP(), INTERVAL 30 DAY)) AS resolus_30j, "
                + "ROUND(100 * SUM(t.date_cloture IS NOT NULL AND t.date_cloture <= t.echeance_sla) / NULLIF(SUM(t.date_cloture IS NOT NULL), 0)) AS respect_sla_pct "
                + "FROM ticket t");
    }
}
