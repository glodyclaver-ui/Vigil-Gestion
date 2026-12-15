# Vigil Gestion

**Parc informatique, licences, support et accès des employés** — le projet 2 de la famille Vigil.

Vigil Gestion suit chaque équipement de sa commande à sa mise au rebut (étiquettes QR, attributions, garanties, amortissement),
les licences logicielles et les tickets d'incident, et automatise l'arrivée, le changement de poste et le départ des employés
dans l'annuaire de l'entreprise (Active Directory), avec le niveau de sécurité de Vigil : connexion par Vigil Sécurité
(mot de passe + code + visage), double validation code + visage pour les actions critiques, quatre yeux, journal inaltérable,
et aucun mot de passe envoyé à personne.

## Lancer (une commande)

```bash
make up          # crée .env (secrets aléatoires), construit et démarre les 10 services
make identifiants
```

Puis <https://localhost:8443> (installez d'abord le certificat local : `make certificat`, voir le guide *Premier jour*)
et la boîte mail de démonstration <http://localhost:8025> pour les codes à 6 chiffres.

Comptes de démonstration : `admin@vigil-demo.fr` (informatique), `rh@`, `manager@`, `technicien@`, `employe@vigil-demo.fr`.

## Documentation

| Document | Pour qui | Fichiers |
|---|---|---|
| **Premier jour** | Lancer la démonstration pour la première fois (Docker, certificat, première connexion, scénario de 10 minutes) | [`PDF`](docs/documentation/Premier-jour.pdf) · [`md`](docs/documentation/Premier-jour.md) |
| **Manuel d'utilisation** | Chaque écran, rôle par rôle : parc, licences, tickets, arrivées et départs, annuaire, revue, journaux | [`PDF`](docs/documentation/Manuel-d-utilisation.pdf) · [`md`](docs/documentation/Manuel-d-utilisation.md) |
| **Présentation du projet** | Le besoin, l'architecture, les choix, la sécurité (OWASP), les tests | [`PDF`](docs/documentation/Presentation-du-projet.pdf) · [`md`](docs/documentation/Presentation-du-projet.md) |
| Dossier d'analyse (v0.1) | MCD, cas d'utilisation, états-transitions, règles de gestion | [`docs/analyse`](docs/analyse) |
| Décisions | Les choix figés et pourquoi | [`docs/DECISIONS.md`](docs/DECISIONS.md) |
| Sécurité | Menaces, parades, code et test qui le prouvent | [`SECURITY.md`](SECURITY.md) |
| Preuves | Sorties des tests et du parcours de bout en bout | [`docs/preuves`](docs/preuves) |

## Ce qu'il y a dedans

| Module | Où | Technologie |
|---|---|---|
| Vigil Gestion (API, automatisation, journal) | `services/gestion` | Java 21, Spring Boot 3.5, MySQL 8.4 (Flyway), Redis |
| Vigil Sécurité (connexion, visage, rôles) | `services/auth` | Python 3.12, FastAPI, PostgreSQL 17 |
| Connecteur d'annuaire | `services/connecteur` | Python, ldap3 (LDAPS, compte délégué) |
| Annuaire de démonstration | `services/annuaire-demo` | Samba 4 (Active Directory) |
| Interface | `infra/web` | JavaScript (modules ES), sans framework ni script en ligne |
| Passerelle | `infra/caddy` | Caddy 2, TLS 1.3, HSTS, CSP |

```
Navigateur ──HTTPS (TLS 1.3)──► Caddy ──► Vigil Sécurité (FastAPI)  ── PostgreSQL
                                    └──► Vigil Gestion (Spring Boot) ── MySQL 8.4 · Redis
                                                 ▲ /gestion/interne (réseau interne, jeton)
                               Connecteur (Python, ldap3) ──LDAPS──► Active Directory (Samba AD en démo)
```

## Vérifier

```bash
make test                                  # Java (Testcontainers), Vigil Sécurité, connecteur
pip install playwright && playwright install chromium
python scripts/e2e_interface.py . docs/captures    # parcours complet, 5 personnes, vrai annuaire
```

| Niveau | Résultat |
|---|---|
| Java (MySQL 8.4 + Redis réels) | 21 / 21 |
| Vigil Sécurité | 34 / 34 |
| Connecteur (dont vrai Samba AD) | 23 / 23 |
| Parcours de bout en bout (Chromium, 5 personnes, vrai annuaire) | 19 / 19 vérifications |

## À propos

Conçu et développé par **OLEKO DIOMBA Glodi-Placide**, dit **« Glody-Claver »** — <https://glodyclaver-ui.github.io/glodyclaver.github.io/>
