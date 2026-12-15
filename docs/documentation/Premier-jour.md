# Premier jour

*Installer et lancer Vigil Gestion pour la première fois* — Vigil Gestion v1.0 · décembre 2026 · par OLEKO DIOMBA Glodi-Placide, dit [« Glody-Claver »](https://glodyclaver-ui.github.io/glodyclaver.github.io/)


## En bref

Ce guide vous emmène de zéro à un Vigil Gestion qui tourne sur votre ordinateur, avec son entreprise de démonstration (10 salariés, 20 équipements, 5 licences, un vrai annuaire Active Directory), en une demi-heure la première fois. Docker installe et lance tout : aucune connaissance de Java ou de Python n'est nécessaire.

| Étape | Durée | Résultat |
|---|---|---|
| 1. Installer Docker | 10 min | La commande `docker --version` répond |
| 2. Lancer Vigil Gestion | 5 à 10 min | 10 services démarrés, l'adresse et les comptes de démo s'affichent |
| 3. Faire confiance au certificat | 3 min | Le navigateur ne proteste plus : la reconnaissance faciale peut fonctionner |
| 4. Première connexion | 3 min | Mot de passe, code reçu, visage enregistré |
| 5. Le scénario de 10 minutes | 10 min | Une arrivée de bout en bout, jusqu'au compte actif dans l'annuaire |

> ℹ️ Vous voulez seulement voir à quoi ressemble Vigil Gestion ? Les captures de ce guide et du manuel montrent le vrai logiciel, prises pendant le test automatique de bout en bout (docs/preuves).


## Ce qu'il vous faut

| Élément | Minimum | Conseillé |
|---|---|---|
| Système | Windows 10/11 (WSL 2), macOS 12+, Linux 64 bits | Windows 11, macOS 14+, Ubuntu 24.04 |
| Mémoire | 8 Go | 16 Go (Java, deux bases, un annuaire) |
| Disque libre | 6 Go | 10 Go |
| Navigateur | Chrome, Edge, Firefox ou Safari récent | Chrome ou Edge (passkeys les plus simples) |
| Pour le « visage » | Windows Hello, Touch ID / Face ID, empreinte Android ou clé de sécurité | Un téléphone récent suffit, même avec un PC sans caméra |


## 1. Installer Docker


### Windows 10 et 11

- Téléchargez **Docker Desktop** sur docker.com, lancez l'installateur et gardez l'option **WSL 2** cochée.
- Redémarrez si on vous le demande, puis ouvrez Docker Desktop une fois : l'icône de baleine doit devenir fixe.
- Installez **Git for Windows** : il fournit Git Bash, le terminal à utiliser pour les commandes de ce guide.


### macOS

- Téléchargez Docker Desktop (puce Apple ou Intel), glissez-le dans Applications, ouvrez-le une fois.
- Dans un Terminal, `make --version` doit répondre ; sinon : `xcode-select --install`.


### Linux (Ubuntu, Debian)

```
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER     # puis fermez et rouvrez la session
sudo apt install -y make openssl
```

Vérification, quel que soit le système :

```
docker --version
docker compose version
```


## 2. Lancer Vigil Gestion (une commande)

Décompressez `vigil-gestion.zip`, ouvrez un terminal **dans le dossier** `vigil-gestion` (Git Bash sous Windows), puis :

```
make up
```

Sans `make`, les deux commandes équivalentes :

```
sh scripts/init-env.sh
docker compose up -d --build
```

Ce qui se passe :

- Le fichier secret `.env` est créé avec des mots de passe et des clés tirés au hasard (aucun secret n'est écrit dans le code). Il reste sur votre machine : ne le partagez pas, ne le mettez jamais dans Git.
- Docker construit l'application Java (Maven, la première fois : quelques minutes), puis démarre 10 services : la passerelle HTTPS, Vigil Sécurité, Vigil Gestion, PostgreSQL, MySQL, Redis, la boîte mail de démonstration, l'annuaire Active Directory de démonstration (Samba) et son connecteur.
- La base MySQL reçoit son schéma (Flyway) et l'entreprise de démonstration ; l'annuaire reçoit les mêmes salariés, avec deux anomalies à trouver.
- À la fin, l'écran affiche l'adresse et les comptes de démonstration :

```
  Vigil Gestion   : https://localhost:8443
  Boîte mail démo : http://localhost:8025   (codes à 6 chiffres)
  Administrateur  : admin@vigil-demo.fr / (mot de passe tiré au hasard)
  RH, manager, technicien, salarié : rh@ / manager@ / technicien@ / employe@vigil-demo.fr
  Mot de passe commun (démo)       : (tiré au hasard)
```

> ℹ️ Vous avez fermé le terminal ? `make identifiants` réaffiche les comptes et les mots de passe.


## 3. Faire confiance au certificat

Vigil Gestion ne parle qu'en HTTPS (TLS 1.3 uniquement, HSTS). Sur votre ordinateur, il fabrique son propre certificat : le navigateur ne le connaît pas et affiche un avertissement. Présentez-le une fois, **sinon le navigateur refuse la reconnaissance faciale** (les passkeys exigent une connexion de confiance).

```
make certificat        # crée le fichier vigil-ca.crt dans le dossier
```

| Système | Installer vigil-ca.crt |
|---|---|
| Windows | Double-cliquez sur vigil-ca.crt › Installer le certificat › Ordinateur local › « Placer dans le magasin suivant » › **Autorités de certification racines de confiance** › Terminer. Redémarrez le navigateur. |
| macOS | `sudo security add-trusted-cert -d -r trustRoot -k /Library/Keychains/System.keychain vigil-ca.crt` |
| Ubuntu / Debian | `sudo cp vigil-ca.crt /usr/local/share/ca-certificates/ && sudo update-ca-certificates` |
| Firefox (tous) | Paramètres › Vie privée et sécurité › Certificats › Afficher › Autorités › Importer › cocher « sites web ». |

> ⚠️ Ce certificat est propre à VOTRE installation : sa clé ne quitte jamais votre machine. Retirez-le après la démonstration. En production, Caddy obtient seul un vrai certificat public.


## 4. Première connexion

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Ouvrez **https://localhost:8443**. | La page « Connexion » de Vigil Gestion, sans avertissement. |
| 2 | Saisissez l'adresse et le mot de passe de l'administrateur, puis « Continuer ». | La page du code de vérification. |
| 3 | Ouvrez la boîte mail de démonstration **http://localhost:8025** et lisez le dernier message. | Un code à 6 chiffres, valable 5 minutes, utilisable une fois. |
| 4 | Saisissez le code. | La page « Enregistrez votre visage ». |
| 5 | Cliquez « Enregistrer mon visage » et suivez votre appareil (Windows Hello, Touch ID, ou « Utiliser un téléphone »). | « Visage enregistré. Reconnectez-vous » : un administrateur ouvre toujours sa session AVEC son visage. |
| 6 | Reconnectez-vous : mot de passe, nouveau code, puis « Vérifier mon visage ». | L'accueil : « Bonjour Admin ». |

![La connexion : mot de passe, puis code, puis visage.](../captures/01-connexion.png)
*La connexion : mot de passe, puis code, puis visage.*

![Première connexion : enregistrement du visage (passkey).](../captures/02-enregistrer-visage.png)
*Première connexion : enregistrement du visage (passkey).*

> ℹ️ Les comptes RH, manager, technicien et salarié ont été créés à l'installation : la première fois, Vigil vous demande en plus le code reçu par e-mail avant d'enregistrer leur visage. C'est une protection : un voleur de mot de passe ne peut pas enregistrer SON téléphone.

> ⚠️ 3 essais ratés bloquent le compte et l'adresse quelques minutes (1 min, puis 15 min, 1 h). C'est voulu.


## 5. Ce que vous devez voir

![L'accueil de l'informatique : matériel, garanties, tickets, demandes à approuver, licences à surveiller.](../captures/03-accueil-admin.png)
*L'accueil de l'informatique : matériel, garanties, tickets, demandes à approuver, licences à surveiller.*

- **Garanties < 90 jours** : les portables Dell achetés il y a 33 mois arrivent en fin de garantie.
- **Tickets** : deux tickets ouverts dans la démo, dont un pas encore assigné.
- **Licences à surveiller** : Microsoft 365 arrive à échéance dans 45 jours.
- **Écarts de l'annuaire** (menu Personnes et accès) : le connecteur a relevé le vrai annuaire et trouvé un ancien stagiaire jamais désactivé et un commercial qui a gardé l'accès au logiciel de paie. C'est voulu : à vous de les trouver.


## 6. Le scénario de 10 minutes : une arrivée

Ouvrez trois navigateurs (ou trois profils, ou une fenêtre privée) pour jouer trois personnes. Mot de passe commun : `make identifiants`.

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | **RH** (rh@vigil-demo.fr) : Salariés › Nouvelle fiche. Service Commercial, manager Julien Petit, entrée aujourd'hui. | La fiche, avec « Préparer l'arrivée ». |
| 2 | Préparer l'arrivée › profil « Commerciale · Commercial » › Envoyer pour validation. | État « À valider (manager) ». Aucun bouton « Valider » pour la RH. |
| 3 | **Manager** (manager@vigil-demo.fr) : l'accueil montre la demande. Ouvrez-la › Valider. | « Validée », puis en moins d'une minute les étapes automatiques. |
| 4 | Patientez : le connecteur crée le compte DÉSACTIVÉ dans l'annuaire, ajoute ses 4 groupes ; Vigil réserve un portable et un écran. | Étapes 1 à 4 cochées ; le bouton « Générer le code » apparaît. |
| 5 | Générer le code. Notez l'identifiant et le code (8 caractères). | Le code ne s'affiche qu'une fois ; seule son empreinte est gardée. |
| 6 | **Le nouvel arrivant** (sans compte) : https://localhost:8443/#/activation, identifiant, code, mot de passe choisi. | « Code accepté » ; quelques secondes plus tard l'étape « Activation » est cochée et la demande « Faite ». |
| 7 | Vérifiez dans l'annuaire : `docker compose exec annuaire samba-tool user show prenom.nom` | userAccountControl: 512 (compte actif). |

![Le manager génère le code d'activation, à remettre en main propre.](../captures/18-code-activation.png)
*Le manager génère le code d'activation, à remettre en main propre.*


## Arrêter, relancer, tout effacer

| Commande | Effet |
|---|---|
| `make down` | Arrête tout. Les données (fiches, matériel, comptes, annuaire) sont gardées. |
| `make up` | Relance, avec les mêmes données. |
| `make logs` | Affiche ce que font les services. |
| `make reset` | Arrête ET efface toutes les données, annuaire compris. Le fichier .env est gardé. |
| `make antivirus` | Ajoute ClamAV pour analyser les PDF joints aux tickets (~1 Go de signatures). |
| Supprimer .env puis `make up` | Tout neuf, avec de nouveaux secrets et de nouveaux mots de passe. |


## Si quelque chose ne va pas

| Ce que vous voyez | Pourquoi | Que faire |
|---|---|---|
| « Cannot connect to the Docker daemon » | Docker n'est pas lancé. | Ouvrez Docker Desktop et recommencez. |
| « port is already allocated » (8443, 8025) | Un autre logiciel (par exemple Vigil) utilise le port. | Arrêtez l'autre, ou changez HTTPS_PORT dans .env. |
| La construction Java est longue | Maven télécharge les bibliothèques la première fois. | Patientez : les fois suivantes, c'est immédiat. |
| Avertissement de certificat | Le certificat local n'est pas installé. | Étape 3 de ce guide, puis redémarrez le navigateur. |
| Rien ne se passe au clic sur le visage | Certificat non reconnu, ou adresse différente de localhost. | Installez le certificat ; ouvrez exactement https://localhost:8443. |
| Aucun code reçu | En démonstration, les e-mails ne partent pas sur Internet. | Ouvrez http://localhost:8025. |
| Les étapes de l'annuaire restent « À faire » | Le connecteur ou l'annuaire démarre encore. | `docker compose logs connecteur` ; l'annuaire met ~1 min au premier démarrage. |
| « Identifiant ou code incorrect » à l'activation | Mauvais code, code expiré, ou 5 essais déjà faits. | Le manager génère un nouveau code. |


## À propos

Vigil Gestion est conçu et développé par **OLEKO DIOMBA Glodi-Placide**, dit **« Glody-Claver »**.

Portfolio : [glodyclaver-ui.github.io/glodyclaver.github.io](https://glodyclaver-ui.github.io/glodyclaver.github.io/)

