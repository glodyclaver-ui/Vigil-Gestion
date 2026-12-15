# Modèle de menaces et parades — Vigil Gestion

Chaque ligne renvoie au code qui applique la parade et au test qui la prouve. Tests Java : `services/gestion/src/test` (vraie MySQL 8.4
et vrai Redis via Testcontainers) ; connecteur : `services/connecteur/tests` (dont un vrai Samba AD) ; parcours complet :
`scripts/e2e_interface.py` (preuve dans `docs/preuves/e2e-interface.txt`). La connexion elle-même (mot de passe Argon2id, code,
visage, jetons, blocages) est celle de Vigil Sécurité : voir `services/auth` et ses 34 tests.

| Menace (STRIDE) | Attaque | Parade | Code | Test |
|---|---|---|---|---|
| Usurpation | Jeton forgé, `alg: none`, autre clé, autre audience, expiré | Signature EdDSA vérifiée avec le JWKS de Vigil Sécurité, algorithme, émetteur, audience et dates imposés | `securite/ClientVigilSecurite.java` | `SecuriteTest.jetonsForgesRefuses` |
| Élévation | Garder ses droits après un retrait de rôle | Droits redemandés à `/auth/me` à chaque requête | `securite/Acces.java` | `SecuriteTest.droitsRelusAChaqueRequete` |
| Élévation | Administrer avec une session ouverte sans visage | Rôles admin : `webauthn` exigé dans la session | `Acces.exiger` | `SecuriteTest.administrateurSansVisageRefuse` |
| Élévation | Action critique avec une session volée | Jeton de double validation (code + visage) pour CETTE action et CETTE cible, usage unique (jti dans Redis) | `securite/DoubleValidation.java` | `ParcTest.cycleDeVieComplet`, `LicencesTicketsTest` |
| Élévation | Valider sa propre demande d'accès | Quatre yeux vérifiés par l'application ET par la base (CHECK) | `acces/DemandesApi.java`, `V1__schema.sql` | `AccesTest.quatreYeuxEtGroupesSensibles` |
| Élévation | Se faire accorder Domain Admins par un profil | Liste interdite codée en dur (application), déclencheurs (base), garde-fous (connecteur), délégation limitée (annuaire) | `GroupesInterdits.java`, `V2`, `connecteur/regles.py` | `AccesTest`, `test_regles.py`, `test_annuaire_reel.py` |
| Élévation | Lire les fiches ou tickets des autres | Contrôle par permission et par propriétaire ; un ticket d'autrui répond 404 | `TicketsApi.lireAutorise`, `PersonnesApi.detail` | `SecuriteTest.ficheParticulierePasLesAutres`, `LicencesTicketsTest` |
| Élévation | Un salarié parti garde un jeton valide | Fiche suspendue/partie ⇒ plus aucun accès ; compte Vigil désactivé, sessions fermées | `Personnes.ficheOuNull`, `/auth/internal/offboard` | `AccesTest.departImmediat`, `test_internal.py` |
| Usurpation | Hériter de la fiche d'un autre via un e-mail réutilisé | Lien par identifiant OIDC, mémorisé au premier passage, jamais remplacé | `Personnes.ficheOuNull` | `SecuriteTest.premiereConnexionSimultaneeLieToujoursLaFiche` |
| Usurpation | Deviner un code d'activation | 40 bits d'aléa, empreinte HMAC, 5 essais puis destruction, 10 essais/IP/h, même réponse si l'identifiant n'existe pas | `ActivationApi.java` | `AccesTest.arriveeDeBoutEnBout` |
| Fuite | Mot de passe du premier jour lisible par l'application | Scellé X25519 pour le connecteur (contexte = étape), Redis 30 min, jamais en base ni au journal | `commun/Coffre.java`, `connecteur/coffre.py` | `AccesTest.arriveeDeBoutEnBout`, `test_scelle_lie_a_son_contexte` |
| Fuite | Clés produit en clair | AES-256-GCM, identifiant de licence en donnée associée ; affichage = permission + code + visage + journal | `ChiffrementLicence.java` | `LicencesTicketsTest.sieges_cleChiffree_revelationCritique` |
| Fuite | Identifiants de l'annuaire dans l'application | Le connecteur tire le travail ; l'application ne connaît ni l'adresse ni le compte de l'annuaire | `InterneApi.java`, `connecteur/main.py` | architecture (compose : réseau `annuaire`) |
| Altération | Injection SQL | Requêtes paramétrées uniquement ; LIKE échappé ; énumérations vérifiées | tous les `*Api.java` | `SecuriteTest.injectionSqlSansEffet` |
| Altération | Injection LDAP / DN | Filtres échappés (ldap3), DN validés et limités à l'OU confiée | `connecteur/regles.py`, `annuaire.py` | `test_groupes_refuses`, `test_logins_refuses` |
| Altération | XSS par un ticket ou un nom | Interface sans innerHTML (texte uniquement), CSP `script-src 'self'` | `infra/web/js/dom.js` | e2e : « le HTML saisi est affiché comme du texte » |
| Altération | Fichier piégé joint à un ticket | Type lu dans le contenu, images ré-encodées, PDF bloqués sans antivirus, téléchargement en pièce jointe + CSP sandbox | `tickets/PiecesJointes.java` | `LicencesTicketsTest.ticketsVisibilite_sla_piecesJointes` |
| Altération | Champ inattendu dans une requête (mass assignment) | Désérialisation stricte : champ inconnu = 422 | `application.yml` | `SecuriteTest.champInconnuRefuse` |
| Altération | Sauter une étape du cycle de vie | Transitions vérifiées par un déclencheur MySQL | `V1__schema.sql` | `ParcTest.transitionInterditeRefuseeParLaBase` |
| Altération | Maquiller le journal | Chaîne HMAC + tête verrouillée ; base : UPDATE/DELETE refusés (déclencheurs) ; compte applicatif en SELECT/INSERT | `journal/Journal.java`, `afterMigrate.sql` | `AccesTest.journalIntactPuisFalsifie`, `SecuriteTest.leCompteApplicatifNePeutNi…` |
| Répudiation | « Ce n'était pas moi » | Acteur, horodatage, IP (proxy de confiance seulement), appareil pour chaque action | `Journal.ecrire`, `commun/Client.java` | e2e : journaux vérifiés |
| Déni de service | Rejouer une demande, double clic | Clé d'idempotence unique | `DemandesApi.creer` | `AccesTest.arriveeDeBoutEnBout` |
| Déni de service | Étape d'annuaire qui échoue en boucle | 3 tentatives, puis « en erreur » et relance manuelle | `Automatisation.marquer` | e2e (panne réelle trouvée et corrigée : h2c refusé) |

## Autres mesures

- **Transport** : TLS 1.3 uniquement, HSTS 2 ans, CSP stricte, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` (Caddy + Spring Security).
- **Exposition** : `/gestion/interne/*`, `/gestion/actuator/*` et `/auth/internal/*` répondent 404 depuis l'extérieur ; l'espace admin est filtré par IP.
- **Conteneurs** : système de fichiers en lecture seule, aucune capacité Linux, utilisateurs non-root, `no-new-privileges`, réseaux internes sans Internet.
- **Secrets** : aucun dans le code ; `.env` généré au premier lancement (`scripts/init-env.sh`), jamais dans Git ni dans le zip.
- **Bases** : MySQL exige TLS ; deux comptes (propriétaire pour Flyway, applicatif aux droits table par table) ; PostgreSQL pour Vigil Sécurité avec rôles séparés.
- **Annuaire** : LDAPS avec vérification du certificat et du nom d'hôte ; compte de service délégué sur `OU=Vigil` seulement ; mots de passe aléatoires de 32 caractères générés par le connecteur et jamais transmis.
