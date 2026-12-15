# Décisions d'architecture — Vigil Gestion

Décisions figées le 12/12/2026. Les principes transverses de la famille Vigil s'appliquent aussi.

## Décisions propres à Vigil Gestion

| N° | Décision | Pourquoi |
|---|---|---|
| D11 | **Trois livrables** : (1) *Vigil* (sécurité, réseau, sauvegardes) autonome ; (2) *Vigil Gestion* (Parc + Accès) autonome, dans son propre dossier, avec son propre zip et son propre docker compose ; (3) *Vigil Suite*, l'assemblage des deux en tout-en-un. Chaque projet fonctionne entièrement sans l'autre ; les fonctions croisées (appareil réseau absent de l'inventaire, port du switch sur la fiche d'un PC, départ qui coupe le VPN) ne s'activent que dans la Suite et se désactivent proprement sinon. | Présentables séparément dans le portfolio, et combinables pour qui le veut. |
| D12 | **Connexion standard OpenID Connect.** Le service de connexion (Vigil Sécurité) est un composant réutilisable : chaque projet autonome embarque sa propre instance ; dans la Suite, une seule instance sert tous les modules (connexion unique). Vigil Gestion accepte aussi un autre fournisseur OIDC (Keycloak, Entra ID) par simple configuration. | Pas de deuxième système de connexion à écrire et à sécuriser. |
| D13 | **Java 21 + Spring Boot 3** (Spring Security en serveur de ressources, JPA/Hibernate, migrations Flyway, validation Bean Validation), **MySQL 8** (comme demandé dans le cahier des charges). | Deuxième langage majeur dans le portfolio ; MySQL est plus léger que SQL Server dans Docker. |
| D14 | **Connecteur annuaire en Python (ldap3), dans son propre conteneur**, seul détenteur du compte de service. Compte de service délégué sur les unités d'organisation des employés uniquement, jamais administrateur du domaine. LDAPS obligatoire. | Même principe que le collecteur réseau (D2). |
| D15 | **Annuaire de démo : Samba AD** en conteneur (vrai Active Directory, LDAPS, unités d'organisation et groupes pré-remplis). | Plus crédible qu'OpenLDAP pour un recruteur. |
| D16 | **Aucun mot de passe envoyé** : compte créé désactivé, activé à la date d'arrivée, code d'activation à usage unique remis par le manager, deuxième facteur obligatoire au premier jour. | Le mot de passe par e-mail est la première cible du hameçonnage. |
| D17 | **Groupes uniquement via des profils métier** validés par l'informatique ; **liste interdite codée en dur** (Domain Admins, Enterprise Admins, Schema Admins, Account Operators, Backup Operators, Server Operators, Print Operators, DnsAdmins, Group Policy Creator Owners). | Un compte RH piraté ne peut pas fabriquer un administrateur. |
| D18 | **Quatre yeux** : RH demande, manager valide, informatique approuve les accès sensibles ; personne ne valide sa propre demande. Départ immédiat possible. | Séparation des tâches. |
| D19 | **Arrivée, changement de poste et départ** (pas seulement arrivée/départ), rapprochement quotidien annuaire ↔ RH, revue des accès trimestrielle. | Empêche l'accumulation de droits et les comptes orphelins. |
| D20 | **RGPD** : données minimales, durées de conservation, pseudonymisation du journal au-delà de la durée légale, aucun secret dans les détails du journal. | Données de salariés. |

### Décisions prises pendant la réalisation (v1.0)

| N° | Décision | Pourquoi |
|---|---|---|
| D21 | **Accès aux données par JdbcTemplate (SQL paramétré)** plutôt que JPA : les règles de gestion vivent dans la base (déclencheurs, CHECK, colonne générée) et le SQL explicite les rend visibles ; aucune concaténation de valeur saisie. | Lisibilité des règles, aucune injection possible. |
| D22 | **Jeton vérifié localement, droits relus à chaque requête** : signature EdDSA vérifiée avec le JWKS de Vigil Sécurité (algorithme imposé, émetteur, audience, dates), puis permissions demandées à `/auth/me`. Pas de Spring Security OAuth (il ne gère pas Ed25519 sans adaptation) : un contrôle explicite `Acces.exiger()` dans chaque contrôleur. | Retirer un rôle ou fermer une session prend effet immédiatement. |
| D23 | **Le connecteur TIRE le travail** (`/gestion/interne/travail`, jeton de service, réseau interne, fermé par Caddy) : l'application n'ouvre aucune connexion vers l'annuaire et ne connaît aucun de ses identifiants. | Compromettre l'application web ne donne pas l'annuaire. |
| D24 | **Mot de passe du premier jour scellé** pour le connecteur (X25519 + HKDF + AES-GCM, même format que le coffre de Vigil Réseau, contexte = étape) ; il ne passe que par Redis (30 min), jamais par la base ni le journal. Le salarié le choisit lui-même avec son code d'activation (D16). | Personne, pas même l'informatique, ne connaît le mot de passe d'un salarié. |
| D25 | **Deux comptes MySQL** : propriétaire (migration Flyway, conteneur à part) et applicatif (droits table par table, journal en SELECT/INSERT). TLS imposé côté serveur. | Une injection ne peut ni modifier la structure ni effacer la trace. |
| D26 | **Pièces jointes** : type déterminé par le contenu, images ré-encodées, PDF bloqués tant que l'antivirus (ClamAV, profil facultatif) ne les a pas analysés, téléchargement toujours en pièce jointe avec CSP `sandbox`. | Un fichier piégé ne passe ni par le nom ni par l'en-tête. |
| D27 | **Départ : fermeture des sessions Vigil** par un appel interne à Vigil Sécurité (`/auth/internal/offboard`, clé de service, fermé par Caddy) ; en plus, une fiche « suspendue » ou « partie » n'a plus accès à Vigil Gestion, même avec un jeton encore valide. | Le départ coupe tout, tout de suite. |
| D28 | **Rôles par modules** dans Vigil Sécurité (`VIGIL_MODULES`) : la même image sert Vigil, Vigil Gestion et Vigil Suite, avec les rôles salarié, manager, RH, technicien, administrateur. | Un seul service de connexion à maintenir. |

Ordre de réalisation : étapes 2 à 5 de Vigil d'abord ; **analyse (MCD, cas d'utilisation, séquence, états) et maquettes** de Vigil Gestion dès maintenant ; code en **étape 6 (Parc)** et **étape 7 (Accès)** ; **étape 8 : Vigil Suite** (assemblage, accueil à cinq modules, fonctions croisées).

## Principes transverses

| N° | Décision | Pourquoi |
|---|---|---|
| D1 | **Deux comptes par équipement** : un compte *lecture* (supervision, découverte, sauvegarde) et un compte *modification* (restauration, déploiement, blocage de port). Le compte de modification est rangé à part dans le coffre et utilisable uniquement après double validation (code + visage). | Un vol des accès de lecture ne permet de rien casser. |
| D2 | **Seul le conteneur collecteur touche le réseau.** L'API web n'a aucune route vers les équipements ; la base des comptes n'est pas joignable depuis le collecteur. | Netmiko/SNMP est la partie la plus exposée ; on la confine. |
| D3 | **Toute donnée venant d'un équipement est non fiable** (noms LLDP/CDP, descriptions, bannières, sorties de commandes) : longueur bornée, caractères filtrés, échappement à l'affichage. | Empêche le XSS et l'injection par un équipement piégé. |
| D4 | **Plages autorisées** : Vigil ne se connecte qu'aux adresses des plages définies par l'administrateur. Refus systématique de 127.0.0.0/8, 169.254.0.0/16, des adresses publiques et de Vigil lui-même. | Empêche de faire se connecter Vigil n'importe où (SSRF). |
| D5 | **Identifiants uniquement via des profils d'accès du coffre** ; aucun écran ne demande de taper un mot de passe d'équipement en dehors de la création du profil. Chiffrement par enveloppe, jamais dans les journaux. | Rien en clair qui transite ou se retrouve dans un log. |
| D6 | **Clé SSH obligatoire** pour tout accès automatisé ; mot de passe SSH accepté seulement pour l'ajout manuel d'un équipement isolé, jamais en découverte. | Un faux équipement ne récupère rien d'utilisable. |
| D7 | **Premier contact (TOFU)** : empreinte SSH confirmée avant enregistrement, puis toute autre clé refusée. Limite assumée et documentée. | Protection contre l'interception, sans prétendre plus. |
| D8 | **Rien d'automatique qui modifie** : découverte, détection et conformité *proposent* ; un humain valide. | Pas d'auto-déni de service. |
| D9 | **Longues opérations = tâches en arrière-plan** (identifiant de tâche, progression en direct, annulation, délais et quotas). | Pas de requête HTTP qui expire ; pas d'emballement. |
| D10 | **Audit** de chaque lancement, résultat et validation dans le journal chaîné. | Traçabilité. |

