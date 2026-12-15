# Manuel d'utilisation

*Parc, licences, support et accès des employés* — Vigil Gestion v1.0 · décembre 2026 · par OLEKO DIOMBA Glodi-Placide, dit [« Glody-Claver »](https://glodyclaver-ui.github.io/glodyclaver.github.io/)


## Qui fait quoi

Chaque personne voit les menus de ses droits, mais c'est le **serveur** qui décide : à chaque requête, Vigil Gestion vérifie le jeton (signé par Vigil Sécurité) et redemande les droits actuels. Retirer un rôle prend effet immédiatement.

| Rôle | Peut | Ne peut pas |
|---|---|---|
| Salarié | Voir son matériel et ses logiciels, signaler un problème (aussi en scannant l'étiquette), suivre ses tickets. | Voir les fiches des autres, le parc, les licences. |
| Manager | Valider les demandes de SON équipe, remettre le code d'activation, faire la revue des accès de son équipe. | Valider pour une autre équipe, ou sa propre demande. |
| Ressources humaines | Créer les fiches salariés, demander une arrivée, un changement de poste, un départ (même immédiat). | Valider ou approuver ses propres demandes. |
| Technicien | Gérer le parc (commandes, attributions, restitutions, maintenance), traiter les tickets. | Mettre au rebut, révéler une clé, approuver des accès. |
| Administrateur (informatique) | Tout ce qui précède, plus : approuver les accès sensibles et les départs immédiats, valider les profils, mettre au rebut, révéler une clé produit — chaque fois avec **code + visage**. | Ouvrir une session sans son visage. |

> ℹ️ Les actions critiques (rebut, clé produit, approbation des accès, validation d'un profil, rôles) demandent une **double validation** : un code (e-mail ou application) ET votre visage, pour CETTE action précise, utilisable une seule fois.

![La double validation : code + visage, pour une action et une cible précises.](../captures/08a-double-validation.png)
*La double validation : code + visage, pour une action et une cible précises.*


## L'accueil

L'accueil s'adapte à la personne : un salarié y voit son matériel, ses logiciels et ses tickets ; un manager, les demandes de son équipe ; l'informatique, les garanties qui finissent, les tickets hors délai, les licences à surveiller, le matériel à récupérer après un départ et les ordinateurs dont le disque n'est pas chiffré.

![L'accueil de l'informatique.](../captures/03-accueil-admin.png)
*L'accueil de l'informatique.*

![L'accueil d'une salariée, sur téléphone.](../captures/20-mobile-accueil.png)
*L'accueil d'une salariée, sur téléphone.*


## Le parc informatique


### Le cycle de vie d'un équipement

| Statut | Vers | Comment |
|---|---|---|
| Commandé | En stock | Réception de la commande. |
| En stock | Attribué · Maintenance · Perdu/volé | « Attribuer » (avec le bon de remise), ou « Changer le statut ». |
| Attribué | À restituer · En stock · Maintenance · Perdu/volé | « Restitution » ; un départ le passe automatiquement « à restituer ». |
| À restituer | En stock · Perdu/volé | « Restitution » : l'état constaté décide (abîmé → maintenance). |
| Maintenance | En stock · Attribué · Rebut | Le rebut exige le certificat d'effacement des disques ET code + visage. |
| Perdu / volé | En stock | S'il est retrouvé. |

> ℹ️ Ces transitions sont vérifiées par la base de données elle-même (déclencheur) : même un développeur pressé ne peut pas faire passer un équipement attribué directement au rebut.


### Voir et chercher

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Parc › Équipements. | La liste, avec statut, détenteur, fin de garantie, valeur résiduelle et chiffrement du disque. |
| 2 | Filtrez par statut ou par type ; cherchez par code, numéro de série, nom réseau, modèle ou nom du détenteur. | La liste se met à jour en tapant. |
| 3 | Cochez « Garantie qui finit dans 90 jours ». | Les équipements à renouveler ou à faire réparer avant la fin de garantie. |

![Parc › Équipements.](../captures/04-parc.png)
*Parc › Équipements.*


### Commander et réceptionner

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Parc › Commandes › Nouvelle commande : numéro, fournisseur, montant, puis une ligne par équipement (modèle + numéro de série). | Les équipements existent déjà, au statut « Commandé », avec leur garantie calculée depuis le modèle. |
| 2 | À la livraison : « Réceptionner ». | Tous passent « En stock » à la Réserve DSI. |

![Les commandes et leur réception.](../captures/06-commandes.png)
*Les commandes et leur réception.*


### Ajouter un équipement hors commande

Parc › Équipements › « Ajouter au parc » : modèle, numéro de série, date et prix d'achat, emplacement, nom réseau, disque chiffré. Un modèle manquant s'ajoute dans le même écran.


### La fiche d'un équipement et son étiquette

Cliquez sur un équipement : statut, détenteur, garantie, valeur résiduelle (amortissement linéaire), chiffrement, toutes ses attributions, tout l'historique de son cycle de vie, ses logiciels et ses tickets.

![La fiche d'un équipement, avec son étiquette QR.](../captures/05-fiche-equipement.png)
*La fiche d'un équipement, avec son étiquette QR.*

- « Télécharger pour impression » donne l'étiquette (SVG, nette à toute taille) : un QR code et le code court imprimé dessous (EQ-XXXX-XXXX).
- Le QR mène à une adresse **aléatoire** : il ne révèle ni le numéro de série ni le détenteur, et scanner exige d'être connecté.
- Un technicien qui scanne voit la fiche ; un salarié voit seulement le modèle, si c'est le sien, et « Signaler un problème ».


### Attribuer, restituer, changer le statut

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Fiche › Attribuer : bénéficiaire, état à la remise, bon de remise signé. | « Attribué » ; l'équipement apparaît dans l'accueil du salarié. |
| 2 | Fiche › Restitution : état constaté (neuf, bon, usé, abîmé), commentaire. | « En stock », ou « Maintenance » si abîmé. Pensez à l'effacement des disques. |
| 3 | Fiche › Changer le statut › Rebut : certificat d'effacement, puis code + visage. | « Rebut », définitif ; ses licences par poste sont libérées. |


## Les licences

Parc › Licences compare les sièges achetés aux sièges utilisés et signale : **dépassement** (plus d'utilisateurs que de sièges : risque d'audit), **échéance proche** (moins de 60 jours), **expirée**, **sous-utilisée** (moins de 70 % des sièges : économie possible). Le coût annuel des sièges inutilisés est calculé.

![Licences : conformité et coût des sièges inutilisés.](../captures/07-licences.png)
*Licences : conformité et coût des sièges inutilisés.*

- Nouvelle licence : logiciel, abonnement ou perpétuelle, par personne ou par poste, sièges, coût, échéance, clé produit.
- Affecter un siège : refusé s'il n'en reste plus (pas de dépassement silencieux).
- La clé produit est chiffrée (AES-256-GCM) dès l'enregistrement. « Afficher la clé » demande code + visage, l'affiche 60 secondes, et l'affichage est inscrit au journal.
- Au départ d'un salarié, ses licences sont libérées automatiquement.

![La clé produit, affichée 60 secondes après code + visage.](../captures/08-licence-cle.png)
*La clé produit, affichée 60 secondes après code + visage.*


## Le support (tickets)

| Priorité | Délai de résolution | Remonté au responsable après |
|---|---|---|
| Critique (plus rien ne fonctionne, plusieurs personnes) | 4 heures | 3 heures |
| Majeure (bloqué en partie) | 1 jour | 18 heures |
| Mineure (gênant) | 3 jours | 2,5 jours |

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Salarié : « Signaler un problème » (accueil, fiche d'équipement ou scan de l'étiquette) : titre, description, priorité, équipement. | Le ticket, son délai et son échéance. |
| 2 | Technicien : Tickets › Ouverts, triés par échéance. « Je le prends ». | Le ticket « En cours », à son nom. |
| 3 | Échanges : commentaires et pièces jointes ; « En attente » si l'on attend le salarié ; « Résolu » avec un mot d'explication. | Le salarié voit tout dans « Mes demandes au support ». |
| 4 | Le salarié « Clore » (ou « Rouvrir » si le problème revient). | Le taux de délais respectés est mis à jour. |

![Tickets : délais, tickets hors délai et non assignés.](../captures/09-tickets.png)
*Tickets : délais, tickets hors délai et non assignés.*

![Signaler un problème depuis le téléphone, après le scan de l'étiquette.](../captures/21-mobile-nouveau-ticket.png)
*Signaler un problème depuis le téléphone, après le scan de l'étiquette.*

> ℹ️ Pièces jointes : PNG, JPEG, PDF ou texte, 10 Mo, 10 par ticket. Le type est vérifié sur le **contenu** (un .exe renommé en .png est refusé), les images sont nettoyées (ré-encodées), les PDF attendent l'antivirus (`make antivirus`) avant de pouvoir être téléchargés. Un texte saisi n'est jamais interprété : du HTML s'affiche tel quel.


## Les salariés

Personnes et accès › Salariés : la fiche RH est la source de vérité. L'annuaire, le matériel et les licences suivent.

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | RH : « Nouvelle fiche » : matricule, nom, prénom, poste, service, manager, date d'entrée. | Une fiche « Compte à créer ». |
| 2 | Sur la fiche : « Préparer l'arrivée », « Changement de poste » ou « Départ ». | Le formulaire de demande, pré-rempli. |

![Une fiche de nouvel arrivant, prête pour la demande d'arrivée.](../captures/12-fiche-nouvel-arrivant.png)
*Une fiche de nouvel arrivant, prête pour la demande d'arrivée.*


## Arrivées, changements, départs


### Le circuit des quatre yeux

| Étape | Qui | Règle |
|---|---|---|
| Demande | RH | Un profil métier VALIDÉ par l'informatique ; une seule demande en cours par personne ; rejouer l'envoi ne crée pas de doublon. |
| Validation | Le manager DE LA PERSONNE | Jamais celui qui a demandé (vérifié par l'application ET par la base). |
| Approbation | Informatique, code + visage | Seulement si le profil donne un groupe sensible, ou pour un départ immédiat. Ni le demandeur, ni le valideur. |
| Exécution | Automatique, à la date d'effet | Étapes dans l'ordre ; 3 tentatives au plus, puis « En erreur » et l'informatique relance. |

![Nouvelle demande : le profil montre les groupes accordés et le pack matériel.](../captures/13-nouvelle-demande.png)
*Nouvelle demande : le profil montre les groupes accordés et le pack matériel.*


### Ce que font les étapes

| Arrivée | Changement de poste | Départ |
|---|---|---|
| Adresse e-mail · compte créé DÉSACTIVÉ dans l'annuaire (mot de passe aléatoire inconnu de tous) · groupes du profil · pack matériel réservé · code d'activation remis par le manager · activation par le salarié | Retrait des groupes de l'ancien poste · ajout de ceux du nouveau · déplacement dans l'OU du nouveau service · matériel complémentaire | Compte désactivé · mot de passe remplacé par une valeur aléatoire · TOUS les groupes retirés · compte Vigil désactivé et sessions fermées · licences libérées · matériel « à restituer » et ticket de restitution |

![Les étapes automatiques d'une arrivée, faites par Vigil et par le connecteur d'annuaire.](../captures/17-etapes-automatiques.png)
*Les étapes automatiques d'une arrivée, faites par Vigil et par le connecteur d'annuaire.*


### Le code d'activation (premier jour)

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Manager : sur la demande, « Générer le code ». | Identifiant + code de 8 caractères, affichés UNE fois. Valable 7 jours après la date d'arrivée. |
| 2 | Remettez-le en main propre (jamais par e-mail). | — |
| 3 | Le nouvel arrivant ouvre `https://…/#/activation` : identifiant, code, mot de passe choisi (12 caractères, trois types, sans son nom). | « Code accepté » ; son compte s'active dans l'annuaire en quelques secondes. |
| 4 | À sa première connexion à Vigil, il enregistre son visage. | Il n'aura plus de code à saisir à chaque connexion. |

![La page d'activation du premier jour (publique : le salarié n'a pas encore de compte).](../captures/19-activation-mobile.png)
*La page d'activation du premier jour (publique : le salarié n'a pas encore de compte).*

> ℹ️ Le mot de passe choisi est chiffré pour le connecteur dès sa réception (clé publique X25519) : Vigil Gestion ne peut pas le relire, il ne touche jamais la base et ne vit que 30 minutes. 5 essais par code, puis le code est détruit ; même réponse si l'identifiant n'existe pas.


### Le départ immédiat

Licenciement, fin de période d'essai : la RH coche « Départ immédiat ». La demande va directement à l'informatique ; dès l'approbation (code + visage), tout est coupé : compte désactivé, mot de passe changé, groupes retirés, sessions Vigil fermées. Le salarié perd l'accès à Vigil Gestion à la seconde où son compte est désactivé, même avec un jeton encore valide.

![Un départ immédiat en attente de l'approbation de l'informatique.](../captures/23-depart-a-approuver.png)
*Un départ immédiat en attente de l'approbation de l'informatique.*


## Profils métier et groupes

- Un profil = un poste dans un service : ses groupes d'annuaire et son pack matériel.
- Modifier un profil le remet « à valider » : l'informatique le revalide avec code + visage avant qu'il serve à une demande.
- Un groupe déclaré « sensible » fait passer chaque demande qui l'accorde par l'informatique.
- Les groupes à privilèges (Domain Admins, Enterprise Admins, Administrators…) sont **interdits** à quatre niveaux : l'application, la base de données, le connecteur, et l'annuaire lui-même (le compte de service n'a aucun droit dessus).

![Profils métier et groupes de l'annuaire (le groupe Domain Admins est marqué interdit).](../captures/15-profils.png)
*Profils métier et groupes de l'annuaire (le groupe Domain Admins est marqué interdit).*


## Écarts de l'annuaire

Toutes les 5 minutes (ou sur « Relever maintenant »), le connecteur relève l'état réel de l'annuaire. Vigil le compare aux fiches RH et aux profils :

| Écart | Signification | Que faire |
|---|---|---|
| Groupe à privilèges | Un compte de l'OU est membre d'un groupe d'administration. | Vérifier immédiatement ; retirer dans l'annuaire. |
| Parti mais actif | La personne est partie, son compte est actif. | Désactiver le compte ; chercher qui l'a réactivé. |
| Compte sans fiche RH | Un compte actif n'a aucune fiche (prestataire, stagiaire oublié). | Désactiver, ou faire créer la fiche. |
| Accès hors profil | Un groupe que le poste actuel ne prévoit pas (souvent un reste d'ancien poste). | Le retirer par la revue des accès. |
| Compte manquant | Une fiche active sans compte dans l'annuaire. | Relancer la demande d'arrivée. |

Rien n'est corrigé tout seul : une personne décide, puis marque l'écart « Traité ».

![Les écarts trouvés dans le vrai annuaire de démonstration.](../captures/16-ecarts.png)
*Les écarts trouvés dans le vrai annuaire de démonstration.*


## Revue des accès

| N° | Que faire | Ce que vous devez voir |
|---|---|---|
| 1 | Informatique : Revue des accès › « Ouvrir une campagne » (par trimestre). | Une ligne par salarié actif et par groupe détenu, confiée à son manager. |
| 2 | Manager : pour chaque ligne, « Garder » ou « Retirer ». Les accès « hors profil » sont signalés. | Le manager ne voit que son équipe. |
| 3 | Le connecteur applique les retraits dans l'annuaire. | « Retiré · appliqué le … ». |
| 4 | Informatique : « Clore la campagne ». | Le nombre de lignes restées sans décision est inscrit au journal. |

![Une campagne de revue des accès.](../captures/25-revue-acces.png)
*Une campagne de revue des accès.*


## Mon compte et ma sécurité

Menu Sécurité › Mon compte et mon visage (commun à tous les modules Vigil) : vos visages enregistrés, vos sessions, l'application d'authentification (comme chez Google), vos codes de secours, et « Essayer une autre méthode » à la connexion.


## Administration et journaux

L'espace d'administration s'ouvre par son adresse dédiée, depuis le réseau de l'entreprise : utilisateurs et rôles (changer un rôle demande code + visage) et journaux d'audit.

- Deux journaux : Sécurité (connexions, codes, visages) et Gestion (chaque création, attribution, validation, révélation, étape).
- Chaque entrée garde l'acteur, l'heure, l'adresse IP et l'appareil, et le HMAC de l'entrée précédente : modifier, supprimer ou insérer une ligne casse la chaîne, et la vérification le montre.
- La base refuse en plus toute modification ou suppression du journal (déclencheurs) ; le compte de l'application n'a que les droits de lire et d'ajouter.

![Les journaux d'audit, vérifiés (chaînes HMAC intactes).](../captures/27-journaux.png)
*Les journaux d'audit, vérifiés (chaînes HMAC intactes).*


## Questions fréquentes

| Question | Réponse |
|---|---|
| Pourquoi le bouton « Valider » n'apparaît-il pas ? | Vous n'êtes pas le manager de la personne, ou c'est votre propre demande. |
| Une étape est « En erreur ». | Le résultat dit pourquoi (annuaire injoignable, politique de mot de passe…). Corrigez, puis « Relancer ». |
| Le salarié a perdu son code. | Le manager génère un nouveau code : l'ancien ne fonctionne plus. |
| Un PDF joint reste « en attente ». | L'antivirus n'est pas lancé : `make antivirus`. |
| Le QR d'un équipement mène à « Connexion ». | C'est voulu : scanner exige d'être connecté. Après connexion, on revient sur l'équipement. |
| Puis-je brancher le vrai Active Directory ? | Oui : LDAP_URL, compte de service délégué sur une OU, certificat de l'autorité ; retirez le service « annuaire » du compose. |


## À propos

Vigil Gestion est conçu et développé par **OLEKO DIOMBA Glodi-Placide**, dit **« Glody-Claver »** — [glodyclaver-ui.github.io/glodyclaver.github.io](https://glodyclaver-ui.github.io/glodyclaver.github.io/).

![La page « À propos » du logiciel.](../captures/22-a-propos.png)
*La page « À propos » du logiciel.*

