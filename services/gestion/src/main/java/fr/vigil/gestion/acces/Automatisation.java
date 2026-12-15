package fr.vigil.gestion.acces;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import fr.vigil.gestion.VigilProperties;
import fr.vigil.gestion.journal.Journal;
import fr.vigil.gestion.parc.Parc;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Arrivées, changements et départs automatisés.
 * <ul>
 *   <li>Une demande validée (quatre yeux) dont la date d'effet est arrivée est découpée en étapes ordonnées.</li>
 *   <li>Les étapes s'exécutent DANS L'ORDRE : celles de l'annuaire par le connecteur (compte délégué, LDAPS),
 *       les autres ici (matériel, licences, ticket de restitution, fermeture des sessions Vigil).</li>
 *   <li>Trois tentatives au plus par étape, puis la demande passe « en erreur » et attend l'informatique.</li>
 *   <li>Rejouer est sans effet de bord : chaque étape vérifie l'état avant d'agir (idempotence).</li>
 * </ul>
 */
@Service
public class Automatisation {
    private static final Logger LOG = LoggerFactory.getLogger(Automatisation.class);
    public static final Set<String> ANNUAIRE = Set.of("creer_compte", "ajouter_groupes", "retirer_groupes", "desactiver_compte",
            "changer_mot_de_passe", "activer_compte");
    public static final String ACTEUR = "automatisation";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Parc parc;
    private final Journal journal;
    private final VigilProperties props;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();   // pas de tentative h2c

    public Automatisation(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json, Parc parc, Journal journal, VigilProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.parc = parc;
        this.journal = journal;
        this.props = props;
    }

    // ------------------------------------------------------------------ planification
    record Demande(long id, String ref, String type, long concerne, Long profil, long demandeur, boolean immediat, LocalDate effet) {}

    private Demande lire(long id) {
        return jdbc.queryForObject("SELECT id_demande, reference, type_demande, id_concerne, id_profil_cible, id_demandeur, depart_immediat, date_effet "
                + "FROM demande_acces WHERE id_demande = ?", (rs, i) -> new Demande(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                (Long) rs.getObject(5, Long.class), rs.getLong(6), rs.getBoolean(7), rs.getObject(8, LocalDate.class)), id);
    }

    static String sansAccents(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    /** prenom.nom (sans accents), suffixé si déjà pris. 20 caractères maximum (limite sAMAccountName). */
    String loginLibre(String prenom, String nom, long idUser) {
        String base = (sansAccents(prenom) + "." + sansAccents(nom));
        if (base.length() > 18) base = base.substring(0, 18);
        String cand = base;
        for (int i = 2; i < 100; i++) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM utilisateur WHERE login_ad = ? AND id_user <> ?", Integer.class, cand, idUser);
            if (n == null || n == 0) return cand;
            cand = base + i;
        }
        throw new IllegalStateException("Aucun identifiant libre.");
    }

    private List<String> groupesProfil(Long idProfil) {
        if (idProfil == null) return List.of();
        return jdbc.queryForList("SELECT g.dn_groupe FROM profil_groupe pg JOIN groupe_annuaire g ON g.id_groupe = pg.id_groupe "
                + "WHERE pg.id_profil = ? AND g.interdit = FALSE ORDER BY g.dn_groupe", String.class, idProfil);
    }

    private Long profilActuel(long idUser) {
        List<Long> l = jdbc.queryForList("SELECT p.id_profil FROM profil_metier p JOIN utilisateur u ON u.poste = p.libelle_poste AND u.id_dept = p.id_dept "
                + "WHERE u.id_user = ?", Long.class, idUser);
        return l.isEmpty() ? null : l.get(0);
    }

    private void etape(long idDemande, int ordre, String action, Map<String, Object> params) {
        try {
            jdbc.update("INSERT INTO etape_automatisation (id_demande, ordre, action, parametres, prevue_le) VALUES (?,?,?,CAST(? AS JSON),?)",
                    idDemande, ordre, action, params == null ? null : json.writeValueAsString(params), LocalDateTime.now(ZoneOffset.UTC));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Découpe la demande en étapes (une seule fois : l'état passe « en_cours » dans la même transaction). */
    void planifier(long idDemande) {
        tx.executeWithoutResult(s -> {
            String etat = jdbc.queryForObject("SELECT etat FROM demande_acces WHERE id_demande = ? FOR UPDATE", String.class, idDemande);
            if (!"validee".equals(etat)) return;
            Demande d = lire(idDemande);
            Map<String, Object> u = jdbc.queryForMap("SELECT u.prenom, u.nom, u.matricule, u.login_ad, u.poste, d.nom_dept, d.ou_ldap "
                    + "FROM utilisateur u JOIN departement d ON d.id_dept = u.id_dept WHERE u.id_user = ?", d.concerne());
            String login = (String) u.get("login_ad");
            int o = 1;
            switch (d.type()) {
                case "arrivee" -> {
                    Map<String, Object> prof = jdbc.queryForMap("SELECT p.libelle_poste, p.id_dept, d.nom_dept, d.ou_ldap FROM profil_metier p "
                            + "JOIN departement d ON d.id_dept = p.id_dept WHERE p.id_profil = ?", d.profil());
                    if (login == null) {
                        login = loginLibre((String) u.get("prenom"), (String) u.get("nom"), d.concerne());
                        jdbc.update("UPDATE utilisateur SET login_ad = ? WHERE id_user = ?", login, d.concerne());
                    }
                    jdbc.update("UPDATE utilisateur SET poste = ?, id_dept = ? WHERE id_user = ?", prof.get("libelle_poste"), prof.get("id_dept"), d.concerne());
                    String mail = login + "@" + props.mailDomain();
                    etape(d.id(), o++, "preparer_mail", Map.of("login", login, "mail", mail));
                    etape(d.id(), o++, "creer_compte", Map.of("login", login, "prenom", u.get("prenom"), "nom", u.get("nom"), "mail", mail,
                            "matricule", u.get("matricule"), "poste", prof.get("libelle_poste"), "service", prof.get("nom_dept"), "ou", prof.get("ou_ldap")));
                    etape(d.id(), o++, "ajouter_groupes", Map.of("login", login, "groupes", groupesProfil(d.profil())));
                    etape(d.id(), o++, "reserver_materiel", Map.of("profil", d.profil()));
                    etape(d.id(), o++, "code_activation", Map.of("login", login));
                    etape(d.id(), o++, "activer_compte", Map.of("login", login));
                }
                case "changement" -> {
                    if (login == null) throw new IllegalStateException("Pas de compte dans l'annuaire pour ce salarié.");
                    Set<String> avant = new TreeSet<>(groupesProfil(profilActuel(d.concerne())));
                    jdbc.queryForList("SELECT g.dn_groupe FROM groupe_detenu gd JOIN groupe_annuaire g ON g.id_groupe = gd.id_groupe WHERE gd.id_user = ? "
                            + "AND g.interdit = FALSE", String.class, d.concerne()).forEach(avant::add);
                    Set<String> apres = new TreeSet<>(groupesProfil(d.profil()));
                    Set<String> retirer = new TreeSet<>(avant);
                    retirer.removeAll(apres);
                    Map<String, Object> prof = jdbc.queryForMap("SELECT p.libelle_poste, p.id_dept, d.ou_ldap, d.nom_dept FROM profil_metier p "
                            + "JOIN departement d ON d.id_dept = p.id_dept WHERE p.id_profil = ?", d.profil());
                    etape(d.id(), o++, "retirer_groupes", Map.of("login", login, "groupes", new ArrayList<>(retirer)));
                    etape(d.id(), o++, "ajouter_groupes", Map.of("login", login, "groupes", new ArrayList<>(apres), "ou", prof.get("ou_ldap"),
                            "poste", prof.get("libelle_poste"), "service", prof.get("nom_dept")));
                    etape(d.id(), o++, "reserver_materiel", Map.of("profil", d.profil(), "complement", true));
                    jdbc.update("UPDATE utilisateur SET poste = ?, id_dept = ? WHERE id_user = ?", prof.get("libelle_poste"), prof.get("id_dept"), d.concerne());
                }
                case "depart" -> {
                    Set<String> tous = new TreeSet<>(groupesProfil(profilActuel(d.concerne())));
                    jdbc.queryForList("SELECT g.dn_groupe FROM groupe_detenu gd JOIN groupe_annuaire g ON g.id_groupe = gd.id_groupe WHERE gd.id_user = ?",
                            String.class, d.concerne()).forEach(tous::add);
                    if (login != null) {
                        etape(d.id(), o++, "desactiver_compte", Map.of("login", login));
                        etape(d.id(), o++, "changer_mot_de_passe", Map.of("login", login));
                        etape(d.id(), o++, "retirer_groupes", Map.of("login", login, "groupes", new ArrayList<>(tous)));
                    }
                    etape(d.id(), o++, "fermer_sessions", Map.of());
                    etape(d.id(), o++, "revoquer_licences", Map.of());
                    etape(d.id(), o++, "ticket_restitution", Map.of());
                    jdbc.update("UPDATE utilisateur SET date_sortie = ? WHERE id_user = ?", d.effet(), d.concerne());
                }
                default -> throw new IllegalStateException("Type inconnu");
            }
            jdbc.update("UPDATE demande_acces SET etat = 'en_cours' WHERE id_demande = ?", d.id());
            journal.ecrire(ACTEUR, "demande.planifiee", "demande_acces", d.ref(), Map.of("etapes", o - 1));
        });
    }

    // ------------------------------------------------------------------ exécution
    record Etape(long id, long demande, int ordre, String action, String statut, int tentatives, JsonNode params) {}

    private Etape prochaine(long idDemande) {
        List<Etape> l = jdbc.query("SELECT id_etape, id_demande, ordre, action, statut, tentatives, parametres FROM etape_automatisation "
                + "WHERE id_demande = ? AND statut <> 'faite' ORDER BY ordre LIMIT 1", (rs, i) -> {
            JsonNode p;
            try {
                p = rs.getString(7) == null ? json.createObjectNode() : json.readTree(rs.getString(7));
            } catch (Exception e) {
                p = json.createObjectNode();
            }
            return new Etape(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getInt(6), p);
        }, idDemande);
        return l.isEmpty() ? null : l.get(0);
    }

    /** Étape suivante à confier au connecteur, s'il y en a une pour cette demande. */
    public Etape etapeAnnuaire(long idDemande) {
        Etape e = prochaine(idDemande);
        return e != null && ANNUAIRE.contains(e.action()) && "a_faire".equals(e.statut()) ? e : null;
    }

    @Scheduled(initialDelay = 5_000, fixedDelay = 10_000)
    public void tourner() {
        try {
            for (Long id : jdbc.queryForList("SELECT id_demande FROM demande_acces WHERE etat = 'validee' AND date_effet <= UTC_DATE()", Long.class)) {
                planifier(id);
            }
            for (Long id : jdbc.queryForList("SELECT id_demande FROM demande_acces WHERE etat = 'en_cours'", Long.class)) {
                avancer(id);
            }
        } catch (Exception e) {
            LOG.error("Automatisation : tour interrompu", e);
        }
    }

    /** Exécute les étapes locales disponibles, dans l'ordre, et clôt la demande quand tout est fait. */
    public void avancer(long idDemande) {
        for (int garde = 0; garde < 20; garde++) {
            Etape e = prochaine(idDemande);
            if (e == null) {
                terminer(idDemande);
                return;
            }
            if (ANNUAIRE.contains(e.action()) || "code_activation".equals(e.action()) && !codeGenere(idDemande)) {
                if ("echec".equals(e.statut()) && e.tentatives() < 3) jdbc.update("UPDATE etape_automatisation SET statut = 'a_faire' WHERE id_etape = ?", e.id());
                return;   // attend le connecteur, ou le manager
            }
            if (!executerLocale(e)) return;
        }
    }

    private boolean codeGenere(long idDemande) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM code_activation c JOIN demande_acces d ON d.id_concerne = c.id_user WHERE d.id_demande = ?",
                Integer.class, idDemande);
        return n != null && n > 0;
    }

    private boolean executerLocale(Etape e) {
        try {
            String resultat = tx.execute(s -> {
                Demande d = lire(e.demande());
                return switch (e.action()) {
                    case "preparer_mail" -> {
                        jdbc.update("UPDATE utilisateur SET email = ? WHERE id_user = ? AND (email IS NULL OR email = ?)",
                                e.params().path("mail").asText(), d.concerne(), e.params().path("mail").asText());
                        yield "Adresse " + e.params().path("mail").asText();
                    }
                    case "reserver_materiel" -> {
                        List<Long> pack = new ArrayList<>();
                        Object brut = jdbc.queryForObject("SELECT pack_materiel FROM profil_metier WHERE id_profil = ?", Object.class, d.profil());
                        if (brut != null) {
                            try {
                                json.readTree(brut.toString()).forEach(n -> pack.add(n.asLong()));
                            } catch (Exception ex) {
                                throw new IllegalStateException(ex);
                            }
                        }
                        // idempotent : on ne réserve que les modèles que la personne n'a pas déjà
                        List<Long> deja = jdbc.queryForList("SELECT e.id_modele FROM attribution a JOIN equipement e ON e.id_equip = a.id_equip "
                                + "WHERE a.id_user = ? AND a.date_fin IS NULL", Long.class, d.concerne());
                        List<Long> aFaire = new ArrayList<>();
                        List<Long> restant = new ArrayList<>(deja);
                        for (Long m : pack) if (!restant.remove(m)) aFaire.add(m);
                        var r = parc.reserverPack(aFaire, d.concerne(), d.demandeur());
                        yield "Attribués : " + String.join(", ", r.get("attribues")) + (r.get("manquants").isEmpty() ? "" : " ; à commander : " + String.join(", ", r.get("manquants")));
                    }
                    case "code_activation" -> "Code remis par le manager";
                    case "revoquer_licences" -> {
                        int n = jdbc.update("UPDATE affectation_licence SET date_fin = UTC_DATE() WHERE id_user = ? AND date_fin IS NULL", d.concerne());
                        yield n + " licence(s) libérée(s)";
                    }
                    case "ticket_restitution" -> {
                        List<String> codes = parc.marquerARestituer(d.concerne(), d.demandeur());
                        if (!codes.isEmpty()) {
                            Integer delai = jdbc.queryForObject("SELECT delai_minutes FROM politique_sla WHERE priorite = 'majeure'", Integer.class);
                            String nom = jdbc.queryForObject("SELECT CONCAT(prenom, ' ', nom) FROM utilisateur WHERE id_user = ?", String.class, d.concerne());
                            Integer deja = jdbc.queryForObject("SELECT COUNT(*) FROM ticket WHERE titre = ?", Integer.class, "Restitution du matériel — " + d.ref());
                            if (deja == null || deja == 0) {
                                jdbc.update("INSERT INTO ticket (titre, description, priorite, id_createur, echeance_sla) VALUES (?,?,'majeure',?,?)",
                                        "Restitution du matériel — " + d.ref(), "Départ de " + nom + ". Matériel à récupérer : " + String.join(", ", codes)
                                                + ". Vérifier l'état, faire la restitution dans Vigil Gestion, effacer les disques avant réattribution.",
                                        d.demandeur(), LocalDateTime.now(ZoneOffset.UTC).plusMinutes(delai));
                            }
                        }
                        yield codes.isEmpty() ? "Aucun matériel détenu" : "À restituer : " + String.join(", ", codes);
                    }
                    case "fermer_sessions" -> fermerSessions(d.concerne());
                    default -> throw new IllegalStateException("Étape locale inconnue : " + e.action());
                };
            });
            marquer(e.id(), true, resultat);
            return true;
        } catch (Exception ex) {
            LOG.warn("Étape {} ({}) en échec : {}", e.id(), e.action(), ex.getMessage());
            marquer(e.id(), false, "Échec : " + Objects.requireNonNullElse(ex.getMessage(), ex.getClass().getSimpleName()));
            return false;
        }
    }

    /** Ferme les sessions Vigil et désactive le compte Vigil de la personne (appel interne à Vigil Sécurité). */
    private String fermerSessions(long idUser) {
        String email = jdbc.queryForObject("SELECT email FROM utilisateur WHERE id_user = ?", String.class, idUser);
        if (email == null) return "Aucun compte Vigil";
        String cle = props.internalServiceKey();
        if (cle == null || cle.length() < 32) throw new IllegalStateException("INTERNAL_SERVICE_KEY absente : sessions non fermées.");
        try {
            String corps = json.writeValueAsString(Map.of("email", email));
            var r = http.send(HttpRequest.newBuilder(URI.create(props.auth().internalUrl().replaceAll("/+$", "") + "/auth/internal/offboard"))
                    .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json").header("X-Internal-Key", cle)
                    .POST(HttpRequest.BodyPublishers.ofString(corps)).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 404) return "Aucun compte Vigil";
            if (r.statusCode() != 200) throw new IllegalStateException("Vigil Sécurité a répondu " + r.statusCode());
            JsonNode n = json.readTree(r.body());
            return "Compte Vigil désactivé, " + n.path("sessions_fermees").asInt() + " session(s) fermée(s)";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrompu");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Vigil Sécurité injoignable");
        }
    }

    /** Résultat d'une étape (locale ou rapportée par le connecteur). Trois échecs ⇒ demande en erreur. */
    public void marquer(long idEtape, boolean ok, String resultat) {
        tx.executeWithoutResult(s -> {
            Map<String, Object> e = jdbc.queryForMap("SELECT e.id_demande, e.action, e.tentatives, d.reference, d.id_concerne FROM etape_automatisation e "
                    + "JOIN demande_acces d ON d.id_demande = e.id_demande WHERE e.id_etape = ? FOR UPDATE", idEtape);
            long idDemande = ((Number) e.get("id_demande")).longValue();
            String action = (String) e.get("action");
            String res = resultat == null ? null : resultat.length() > 500 ? resultat.substring(0, 500) : resultat;
            if (ok) {
                jdbc.update("UPDATE etape_automatisation SET statut = 'faite', executee_le = UTC_TIMESTAMP(), resultat = ?, tentatives = LEAST(tentatives + 1, 3) "
                        + "WHERE id_etape = ?", res, idEtape);
                long concerne = ((Number) e.get("id_concerne")).longValue();
                switch (action) {
                    case "creer_compte" -> jdbc.update("UPDATE utilisateur SET statut_ad = 'desactive' WHERE id_user = ? AND statut_ad = 'a_creer'", concerne);
                    case "activer_compte" -> jdbc.update("UPDATE utilisateur SET statut_ad = 'actif' WHERE id_user = ?", concerne);
                    case "desactiver_compte" -> jdbc.update("UPDATE utilisateur SET statut_ad = 'suspendu' WHERE id_user = ?", concerne);
                    default -> { }
                }
            } else {
                int t = ((Number) e.get("tentatives")).intValue() + 1;
                jdbc.update("UPDATE etape_automatisation SET statut = 'echec', resultat = ?, tentatives = ? WHERE id_etape = ?", res, Math.min(t, 3), idEtape);
                if (t >= 3) {
                    jdbc.update("UPDATE demande_acces SET etat = 'en_erreur' WHERE id_demande = ?", idDemande);
                    journal.ecrire(ACTEUR, "demande.en_erreur", "demande_acces", e.get("reference"), Map.of("etape", action));
                }
            }
            journal.ecrire(ACTEUR, ok ? "etape.faite" : "etape.echec", "demande_acces", e.get("reference"),
                    Map.of("etape", action, "resultat", Objects.requireNonNullElse(res, "")));
        });
    }

    private void terminer(long idDemande) {
        tx.executeWithoutResult(s -> {
            Demande d = lire(idDemande);
            int n = jdbc.update("UPDATE demande_acces SET etat = 'faite' WHERE id_demande = ? AND etat = 'en_cours'", idDemande);
            if (n == 0) return;
            if ("depart".equals(d.type())) {
                jdbc.update("UPDATE utilisateur SET statut_ad = 'parti', date_sortie = COALESCE(date_sortie, ?) WHERE id_user = ?", d.effet(), d.concerne());
                jdbc.update("DELETE FROM code_activation WHERE id_user = ?", d.concerne());
            }
            if ("arrivee".equals(d.type())) jdbc.update("UPDATE code_activation SET utilise_le = COALESCE(utilise_le, UTC_TIMESTAMP()) WHERE id_user = ?", d.concerne());
            journal.ecrire(ACTEUR, "demande.faite", "demande_acces", d.ref(), Map.of("type", d.type()));
        });
    }
}
