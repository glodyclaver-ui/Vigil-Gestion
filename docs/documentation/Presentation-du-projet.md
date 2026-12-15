# Présentation du projet

*Vigil Gestion : parc, licences, support et accès des employés* — Vigil Gestion v1.0 · décembre 2026 · par OLEKO DIOMBA Glodi-Placide, dit [« Glody-Claver »](https://glodyclaver-ui.github.io/glodyclaver.github.io/)


## Le besoin

Dans une PME de 50 à 500 personnes, l'informatique perd du temps et prend des risques sur trois sujets : savoir **où est le matériel** (qui a quel portable, quand finit sa garantie, combien il vaut encore), payer **les bonnes licences** (ni dépassement à l'audit, ni sièges payés pour rien), et surtout **les accès des employés** : l'arrivée qui attend son compte trois jours, le départ dont le compte reste actif des mois, l'ancien poste dont on garde les droits.

Vigil Gestion traite ces trois sujets dans un seul logiciel, sécurisé par Vigil Sécurité (le même socle d'authentification que la plateforme Vigil), et branché sur l'annuaire Active Directory de l'entreprise.

| Objectif | Comment Vigil Gestion y répond | Mesuré par |
|---|---|---|
| Un compte prêt le jour J | Demande RH → validation manager → exécution automatique dans l'annuaire à la date d'effet | Test de bout en bout : arrivée complète en moins de 2 min |
| Aucun compte oublié au départ | Départ (même immédiat) : compte désactivé, mot de passe changé, groupes retirés, sessions fermées | Écart « parti mais actif » au rapprochement |
| Pas de droits qui s'accumulent | Profils métier validés, revue trimestrielle par les managers, écarts « hors profil » | Campagne de revue, retraits appliqués |
| Savoir où est le matériel | Cycle de vie tracé, étiquettes QR, attributions avec bon de remise | Historique complet par équipement |
| Licences conformes et justes | Sièges utilisés / achetés, échéances, coût des sièges inutilisés | Tableau de conformité |
| Un support qui tient ses délais | SLA par priorité, escalade, ouverture depuis le QR | Taux de délais respectés |


## Architecture

```
Navigateur ──HTTPS (TLS 1.3)──► Caddy ──► Vigil Sécurité (FastAPI)  ── PostgreSQL
                                    └──► Vigil Gestion (Spring Boot) ── MySQL 8.4 · Redis
                                                 ▲ /gestion/interne (réseau interne, jeton)
                               Connecteur (Python, ldap3) ──LDAPS──► Active Directory (Samba AD en démo)
```
*Vigil Gestion : un seul docker compose, quatre réseaux internes ; l'application n'a jamais accès à l'annuaire.*

| Composant | Technologie | Rôle |
|---|---|---|
| Caddy | Caddy 2 | Seul point d'entrée : TLS 1.3 uniquement, HSTS, CSP stricte ; ferme /gestion/interne, /auth/internal et les sondes. |
| Vigil Sécurité | Python 3.12 · FastAPI | Comptes, Argon2id, code e-mail ou application, passkeys (visage), codes de secours, jetons EdDSA 15 min, rôles. |
| Vigil Gestion | Java 21 · Spring Boot 3.5 | API du parc, des licences, des tickets et des accès ; automatisation ; journal chaîné. |
| MySQL 8.4 | Flyway | Schéma versionné, contraintes et déclencheurs pour les règles de gestion, TLS imposé. |
| Connecteur d'annuaire | Python · ldap3 | Tire le travail de Vigil Gestion, l'exécute en LDAPS avec un compte délégué, rend compte, relève l'annuaire. |
| Annuaire de démonstration | Samba 4 (Active Directory) | Vrai contrôleur de domaine, pour la démo : en production, celui de l'entreprise. |
| Interface | JavaScript sans framework | Une page, modules ES, aucun script en ligne, aucun innerHTML, jeton en mémoire seulement. |


### Choix structurants

- **Le connecteur tire le travail** : Vigil Gestion n'ouvre aucune connexion vers l'annuaire et ne connaît aucun de ses identifiants. Compromettre l'application web ne donne pas l'annuaire.
- **Compte de service délégué** sur une seule OU (contrôle total sur OU=Vigil, rien ailleurs) : il ne peut physiquement pas toucher à Domain Admins, et le test le prouve sur le vrai annuaire.
- **Droits relus à chaque requête** auprès de Vigil Sécurité : la signature du jeton est vérifiée localement (JWKS, EdDSA imposé), mais les permissions viennent de /auth/me. Retirer un rôle prend effet tout de suite.
- **Les règles de gestion dans la base** autant que dans le code : cycle de vie (déclencheur), quatre yeux (CHECK), rebut sans certificat (CHECK), un seul détenteur à la fois (colonne générée unique), journal en ajout seul (déclencheurs + droits).


## Sécurité (OWASP)

| Risque | Mesure dans Vigil Gestion |
|---|---|
| A01 Contrôle d'accès | Chaque contrôleur appelle Acces.exiger(permission) ; manager = manager DE LA PERSONNE ; un salarié ne voit que ses tickets (404, pas 403, pour ne pas révéler l'existence) ; quatre yeux vérifiés par l'application ET par la base ; fiche « partie » = plus d'accès. |
| A02 Cryptographie | TLS 1.3 + HSTS ; clés produit AES-256-GCM liées à leur licence ; mot de passe du premier jour scellé X25519 pour le connecteur (l'application ne peut pas le relire) ; codes d'activation en HMAC ; LDAPS avec vérification du certificat et du nom. |
| A03 Injection | Requêtes SQL paramétrées uniquement (JdbcTemplate), recherches LIKE échappées ; filtres LDAP échappés, DN validés ; interface sans innerHTML ; texte des tickets affiché tel quel. |
| A04 Conception | Groupes à privilèges interdits à 4 niveaux ; idempotence des demandes ; 3 tentatives puis arrêt ; rien n'est corrigé automatiquement par le rapprochement. |
| A05 Configuration | Aucun secret dans le code (.env généré) ; conteneurs en lecture seule, sans capacités, non-root ; réseaux internes ; compte MySQL applicatif sans droit sur la structure ; erreurs sans trace technique. |
| A07 Authentification | Vigil Sécurité : Argon2id, OTP 6 chiffres 5 min usage unique, passkeys, JWT 15 min + refresh HttpOnly/Secure/SameSite=Strict, blocage après 3 essais ; double validation code + visage pour les actions critiques, jeton à usage unique (jti dans Redis). |
| A08 Intégrité | Journal chaîné HMAC vérifiable ; champs JSON inconnus refusés ; pièces jointes vérifiées sur le contenu, images ré-encodées, PDF bloqués sans antivirus. |
| A09 Journalisation | Chaque action : acteur, horodatage, IP (X-Forwarded-For seulement d'un proxy de confiance), appareil ; jamais de secret. |
| A10 SSRF | L'application n'appelle que Vigil Sécurité (adresse fixe) ; le QR ne contient qu'un identifiant aléatoire. |


## Données

Le modèle (analyse Merise : MCD, MLD, règles de gestion) est dans `docs/analyse`. Les tables principales :

| Domaine | Tables |
|---|---|
| Personnes | departement, utilisateur (fiche RH, lien Vigil Sécurité, compte annuaire) |
| Accès | groupe_annuaire, profil_metier, profil_groupe, demande_acces, etape_automatisation, code_activation, groupe_detenu, ecart_rapprochement, revue_acces, revue_ligne |
| Parc | modele, commande, equipement, attribution, historique_statut, vue v_equipement_valeur |
| Licences | licence, affectation_licence, vue v_licence_utilisation |
| Support | politique_sla, ticket, ticket_commentaire, piece_jointe |
| Traçabilité | log_audit (chaîne HMAC), journal_tete |


## Tests et preuves

| Niveau | Quoi | Résultat |
|---|---|---|
| Intégration Java | 21 tests sur une vraie MySQL 8.4 et un vrai Redis (Testcontainers), Vigil Sécurité simulé : jetons forgés, droits retirés, visage exigé, double validation (cible, usage unique), cycle de vie, sièges, SLA, pièces jointes, arrivée et départ complets, quatre yeux contournés en SQL, journal falsifié détecté, droits MySQL du compte applicatif. | 21 / 21 |
| Vigil Sécurité | Tests existants + départ interne (clé de service, sessions fermées) + comptes de démonstration. | 34 / 34 |
| Connecteur | Garde-fous (groupes interdits, DN hors zone, injections), coffre lié au contexte, tour complet sans fuite du mot de passe ; et contre le VRAI annuaire Samba : création, idempotence, groupes, activation, déplacement d'OU, départ, délégation refusée sur Domain Admins. | 21 + 2 / 23 |
| De bout en bout | Chromium, 5 personnes avec leur visage (WebAuthn virtuel), vrai annuaire : arrivée jusqu'au compte actif dans l'AD et authentification avec le mot de passe choisi, ticket par scan, départ immédiat approuvé avec code + visage, en-têtes, CSP. | 19 / 19 |


## Limites connues

- L'annuaire de démonstration est un Samba AD : les e-mails (Exchange), le transfert de messagerie et le VPN ne sont pas automatisés.
- Sans le profil « antivirus », les PDF joints restent bloqués (choix de sécurité).
- Le TLS entre l'application et MySQL chiffre mais ne vérifie pas le certificat du serveur (réseau interne) ; en production, VERIFY_CA.
- La lecture des QR par la caméra dépend du navigateur (BarcodeDetector) ; sinon l'appareil photo du téléphone ouvre le lien, ou l'on tape le code.


## Auteur

Vigil Gestion est conçu et développé par **OLEKO DIOMBA Glodi-Placide**, dit **« Glody-Claver »** : analyse, architecture, sécurité, développement Java et Python, tests et documentation.

Portfolio : [glodyclaver-ui.github.io/glodyclaver.github.io](https://glodyclaver-ui.github.io/glodyclaver.github.io/)

