-- =====================================================================
-- Vigil Gestion · modèle physique de données (MySQL 8.0)
-- Issu du MCD corrigé (docs/analyse) · auteur : Glody-Claver
--
-- Principes appliqués :
--  * clés techniques BIGINT, identifiants publics UUID aléatoires (jamais
--    d'identifiant qui se suit dans une URL ou un QR code) ;
--  * aucun mot de passe : l'identité est gérée par Vigil Sécurité (sub_oidc) ;
--  * clés produit chiffrées par l'application (chiffrement par enveloppe),
--    stockées en VARBINARY avec l'identifiant de la clé de chiffrement ;
--  * le journal d'audit est en ajout seul : le compte applicatif n'a que
--    INSERT et SELECT dessus (voir la fin du fichier) ;
--  * InnoDB, utf8mb4, contraintes vérifiées par la base (CHECK, UNIQUE, FK).
-- =====================================================================

SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS vigil_gestion CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE vigil_gestion;

-- ---------------------------------------------------------------------
-- Organisation et personnes
-- ---------------------------------------------------------------------
CREATE TABLE departement (
  id_dept       BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  nom_dept      VARCHAR(80)  NOT NULL,
  centre_cout   VARCHAR(20)  NOT NULL,
  ou_ldap       VARCHAR(255) NOT NULL,
  CONSTRAINT uq_departement_nom UNIQUE (nom_dept)
) ENGINE=InnoDB;

CREATE TABLE utilisateur (
  id_user       BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  uuid_public   BINARY(16)   NOT NULL DEFAULT (UUID_TO_BIN(UUID(), 1)),
  matricule     VARCHAR(20)  NOT NULL,
  nom           VARCHAR(80)  NOT NULL,
  prenom        VARCHAR(80)  NOT NULL,
  email         VARCHAR(254)     NULL,           -- créé par Vigil Accès
  poste         VARCHAR(80)  NOT NULL,
  id_dept       BIGINT UNSIGNED NOT NULL,
  id_manager    BIGINT UNSIGNED  NULL,
  statut_ad     ENUM('a_creer','desactive','actif','suspendu','parti') NOT NULL DEFAULT 'a_creer',
  date_entree   DATE         NOT NULL,
  date_sortie   DATE             NULL,
  sub_oidc      VARCHAR(255)     NULL,           -- identifiant chez Vigil Sécurité
  cree_le       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_utilisateur_matricule UNIQUE (matricule),
  CONSTRAINT uq_utilisateur_email     UNIQUE (email),
  CONSTRAINT uq_utilisateur_uuid      UNIQUE (uuid_public),
  CONSTRAINT uq_utilisateur_sub       UNIQUE (sub_oidc),
  CONSTRAINT fk_utilisateur_dept      FOREIGN KEY (id_dept)    REFERENCES departement (id_dept),
  CONSTRAINT fk_utilisateur_manager   FOREIGN KEY (id_manager) REFERENCES utilisateur (id_user),
  CONSTRAINT ck_utilisateur_dates     CHECK (date_sortie IS NULL OR date_sortie >= date_entree)
) ENGINE=InnoDB;

-- Un salarié n'est pas son propre manager. (MySQL interdit une contrainte CHECK
-- sur une colonne AUTO_INCREMENT : la règle est donc portée par un déclencheur.)
DELIMITER //
CREATE TRIGGER trg_utilisateur_manager BEFORE UPDATE ON utilisateur
FOR EACH ROW
BEGIN
  IF NEW.id_manager IS NOT NULL AND NEW.id_manager = NEW.id_user THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Un salarie ne peut pas etre son propre manager';
  END IF;
END//
DELIMITER ;

-- ---------------------------------------------------------------------
-- Profils métier et groupes de l'annuaire
-- ---------------------------------------------------------------------
CREATE TABLE groupe_annuaire (
  id_groupe     BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  dn_groupe     VARCHAR(255) NOT NULL,
  libelle       VARCHAR(120) NOT NULL,
  sensible      BOOLEAN      NOT NULL DEFAULT FALSE,   -- approbation IT en plus
  interdit      BOOLEAN      NOT NULL DEFAULT FALSE,   -- jamais attribuable
  CONSTRAINT uq_groupe_dn UNIQUE (dn_groupe)
) ENGINE=InnoDB;

CREATE TABLE profil_metier (
  id_profil     BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  libelle_poste VARCHAR(80)  NOT NULL,
  id_dept       BIGINT UNSIGNED NOT NULL,
  pack_materiel JSON             NULL,                 -- liste d'identifiants de MODELE
  valide_par_it BOOLEAN      NOT NULL DEFAULT FALSE,
  CONSTRAINT uq_profil UNIQUE (libelle_poste, id_dept),
  CONSTRAINT fk_profil_dept FOREIGN KEY (id_dept) REFERENCES departement (id_dept)
) ENGINE=InnoDB;

-- Association n,n « accorde »
CREATE TABLE profil_groupe (
  id_profil     BIGINT UNSIGNED NOT NULL,
  id_groupe     BIGINT UNSIGNED NOT NULL,
  PRIMARY KEY (id_profil, id_groupe),
  CONSTRAINT fk_pg_profil FOREIGN KEY (id_profil) REFERENCES profil_metier (id_profil) ON DELETE CASCADE,
  CONSTRAINT fk_pg_groupe FOREIGN KEY (id_groupe) REFERENCES groupe_annuaire (id_groupe)
) ENGINE=InnoDB;

-- Un groupe interdit ne peut jamais entrer dans un profil, même par erreur
-- d'écran ou d'API : la base le refuse elle aussi.
DELIMITER //
CREATE TRIGGER trg_profil_groupe_interdit BEFORE INSERT ON profil_groupe
FOR EACH ROW
BEGIN
  IF (SELECT interdit FROM groupe_annuaire WHERE id_groupe = NEW.id_groupe) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Groupe interdit : il ne peut pas etre accorde par un profil';
  END IF;
END//
DELIMITER ;

-- ---------------------------------------------------------------------
-- Demandes d'accès (arrivée, changement de poste, départ) et automatisation
-- ---------------------------------------------------------------------
CREATE TABLE demande_acces (
  id_demande      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  reference       VARCHAR(20)  NOT NULL,              -- ex. DA-2027-0004
  type_demande    ENUM('arrivee','changement','depart') NOT NULL,
  etat            ENUM('brouillon','a_valider','a_approuver_it','validee','en_cours','faite','en_erreur','refusee') NOT NULL DEFAULT 'brouillon',
  id_concerne     BIGINT UNSIGNED NOT NULL,           -- « concerne » 1,1
  id_profil_cible BIGINT UNSIGNED  NULL,              -- « cible » 0,1 (aucun pour un départ)
  id_demandeur    BIGINT UNSIGNED NOT NULL,           -- RH
  id_valideur     BIGINT UNSIGNED  NULL,              -- manager
  id_approbateur  BIGINT UNSIGNED  NULL,              -- informatique, si groupe sensible
  date_effet      DATE         NOT NULL,
  depart_immediat BOOLEAN      NOT NULL DEFAULT FALSE,
  motif           VARCHAR(255)     NULL,
  cle_idempotence CHAR(36)     NOT NULL,              -- rejouer ne crée pas de doublon
  cree_le         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_demande_ref  UNIQUE (reference),
  CONSTRAINT uq_demande_idem UNIQUE (cle_idempotence),
  CONSTRAINT fk_dem_concerne FOREIGN KEY (id_concerne)     REFERENCES utilisateur (id_user),
  CONSTRAINT fk_dem_profil   FOREIGN KEY (id_profil_cible) REFERENCES profil_metier (id_profil),
  CONSTRAINT fk_dem_demand   FOREIGN KEY (id_demandeur)    REFERENCES utilisateur (id_user),
  CONSTRAINT fk_dem_valid    FOREIGN KEY (id_valideur)     REFERENCES utilisateur (id_user),
  CONSTRAINT fk_dem_approb   FOREIGN KEY (id_approbateur)  REFERENCES utilisateur (id_user),
  -- séparation des tâches : personne ne valide sa propre demande
  CONSTRAINT ck_dem_quatre_yeux CHECK (id_valideur IS NULL OR id_valideur <> id_demandeur),
  CONSTRAINT ck_dem_approb      CHECK (id_approbateur IS NULL OR id_approbateur <> id_demandeur),
  CONSTRAINT ck_dem_profil      CHECK ((type_demande = 'depart' AND id_profil_cible IS NULL)
                                    OR (type_demande <> 'depart' AND id_profil_cible IS NOT NULL)),
  CONSTRAINT ck_dem_immediat    CHECK (depart_immediat = FALSE OR type_demande = 'depart'),
  INDEX ix_dem_etat (etat, date_effet)
) ENGINE=InnoDB;

CREATE TABLE etape_automatisation (
  id_etape      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_demande    BIGINT UNSIGNED NOT NULL,              -- « compose » 1,1
  ordre         SMALLINT UNSIGNED NOT NULL,
  action        ENUM('creer_compte','ajouter_groupes','retirer_groupes','preparer_mail','reserver_materiel',
                     'code_activation','activer_compte','desactiver_compte','changer_mot_de_passe',
                     'fermer_sessions','revoquer_licences','transferer_mail','ticket_restitution','couper_vpn') NOT NULL,
  statut        ENUM('a_faire','en_cours','faite','echec','abandonnee') NOT NULL DEFAULT 'a_faire',
  tentatives    TINYINT UNSIGNED NOT NULL DEFAULT 0,
  prevue_le     DATETIME         NULL,
  executee_le   DATETIME         NULL,
  resultat      VARCHAR(500)     NULL,                 -- jamais de secret
  CONSTRAINT uq_etape UNIQUE (id_demande, ordre),
  CONSTRAINT fk_etape_demande FOREIGN KEY (id_demande) REFERENCES demande_acces (id_demande) ON DELETE CASCADE,
  CONSTRAINT ck_etape_tentatives CHECK (tentatives <= 3)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- Parc matériel
-- ---------------------------------------------------------------------
CREATE TABLE modele (
  id_modele            BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  fabricant            VARCHAR(60)  NOT NULL,
  reference            VARCHAR(80)  NOT NULL,
  type_materiel        ENUM('portable','fixe','ecran','serveur','imprimante','telephone','reseau','autre') NOT NULL,
  duree_garantie_mois  SMALLINT UNSIGNED NOT NULL,
  CONSTRAINT uq_modele UNIQUE (fabricant, reference)
) ENGINE=InnoDB;

CREATE TABLE commande (
  id_commande   BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  numero        VARCHAR(30)  NOT NULL,
  fournisseur   VARCHAR(120) NOT NULL,
  date_commande DATE         NOT NULL,
  montant_ht    DECIMAL(12,2) NOT NULL,
  CONSTRAINT uq_commande UNIQUE (numero),
  CONSTRAINT ck_commande_montant CHECK (montant_ht >= 0)
) ENGINE=InnoDB;

CREATE TABLE equipement (
  id_equip            BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  uuid_qr             BINARY(16)   NOT NULL DEFAULT (UUID_TO_BIN(UUID(), 1)),  -- adresse du QR, aléatoire
  code_court          CHAR(12)     NOT NULL,                                   -- imprimé sous le QR
  num_serie           VARCHAR(60)  NOT NULL,
  hostname            VARCHAR(63)      NULL,
  id_modele           BIGINT UNSIGNED NOT NULL,          -- « décrit » 1,1
  id_commande         BIGINT UNSIGNED  NULL,             -- « fournit » 0,1
  statut              ENUM('commande','en_stock','attribue','attente_restitution','maintenance','perdu_vole','rebut') NOT NULL DEFAULT 'commande',
  date_achat          DATE         NOT NULL,
  fin_garantie        DATE         NOT NULL,
  prix_achat_ht       DECIMAL(10,2) NOT NULL,
  duree_amortissement_mois SMALLINT UNSIGNED NOT NULL DEFAULT 36,
  emplacement         VARCHAR(120)     NULL,
  disque_chiffre      BOOLEAN      NOT NULL DEFAULT FALSE,
  vu_sur_reseau       VARCHAR(120)     NULL,             -- rempli par Vigil Réseau (Suite)
  vu_le               DATETIME         NULL,
  CONSTRAINT uq_equip_uuid  UNIQUE (uuid_qr),
  CONSTRAINT uq_equip_code  UNIQUE (code_court),
  CONSTRAINT uq_equip_serie UNIQUE (num_serie),
  CONSTRAINT fk_equip_modele   FOREIGN KEY (id_modele)   REFERENCES modele (id_modele),
  CONSTRAINT fk_equip_commande FOREIGN KEY (id_commande) REFERENCES commande (id_commande),
  CONSTRAINT ck_equip_prix     CHECK (prix_achat_ht >= 0),
  CONSTRAINT ck_equip_garantie CHECK (fin_garantie >= date_achat),
  INDEX ix_equip_statut (statut),
  INDEX ix_equip_garantie (fin_garantie)
) ENGINE=InnoDB;

-- Valeur comptable résiduelle (amortissement linéaire), calculée, jamais saisie
CREATE VIEW v_equipement_valeur AS
SELECT e.id_equip, e.num_serie, e.prix_achat_ht,
       ROUND(GREATEST(0, e.prix_achat_ht * (1 - TIMESTAMPDIFF(MONTH, e.date_achat, CURRENT_DATE) / e.duree_amortissement_mois)), 2) AS valeur_residuelle_ht,
       DATEDIFF(e.fin_garantie, CURRENT_DATE) AS jours_avant_fin_garantie
FROM equipement e
WHERE e.statut <> 'rebut';

CREATE TABLE attribution (
  id_attrib        BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_equip         BIGINT UNSIGNED NOT NULL,             -- « porte sur » 1,1
  id_user          BIGINT UNSIGNED NOT NULL,             -- « bénéficiaire » 1,1
  date_debut       DATE         NOT NULL,
  date_fin         DATE             NULL,
  etat_remise      ENUM('neuf','bon','use','abime') NOT NULL DEFAULT 'bon',
  bon_remise_signe BOOLEAN      NOT NULL DEFAULT FALSE,
  commentaire      VARCHAR(255)     NULL,
  -- MySQL n'a pas d'index partiel : une colonne générée vaut id_equip tant que
  -- l'attribution est ouverte, NULL ensuite. L'index unique (les NULL ne se
  -- comparent pas) garantit une seule attribution ouverte par équipement.
  equip_ouvert     BIGINT UNSIGNED AS (IF(date_fin IS NULL, id_equip, NULL)) STORED,
  CONSTRAINT uq_attrib_ouverte UNIQUE (equip_ouvert),
  CONSTRAINT fk_attrib_equip FOREIGN KEY (id_equip) REFERENCES equipement (id_equip),
  CONSTRAINT fk_attrib_user  FOREIGN KEY (id_user)  REFERENCES utilisateur (id_user),
  CONSTRAINT ck_attrib_dates CHECK (date_fin IS NULL OR date_fin >= date_debut)
) ENGINE=InnoDB;

CREATE TABLE historique_statut (
  id_histo                BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_equip                BIGINT UNSIGNED NOT NULL,      -- « retrace » 1,1
  ancien_statut           VARCHAR(20)      NULL,
  nouveau_statut          VARCHAR(20)  NOT NULL,
  par_user                BIGINT UNSIGNED NOT NULL,
  le                      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  motif                   VARCHAR(255)     NULL,
  certificat_effacement   VARCHAR(120)     NULL,
  CONSTRAINT fk_histo_equip FOREIGN KEY (id_equip) REFERENCES equipement (id_equip),
  CONSTRAINT fk_histo_user  FOREIGN KEY (par_user) REFERENCES utilisateur (id_user),
  -- pas de mise au rebut sans certificat d'effacement des disques
  CONSTRAINT ck_histo_rebut CHECK (nouveau_statut <> 'rebut' OR certificat_effacement IS NOT NULL)
) ENGINE=InnoDB;

-- Les transitions autorisées du cycle de vie sont vérifiées par la base :
-- un écran ou un appel d'API ne peut pas sauter une étape.
DELIMITER //
CREATE TRIGGER trg_equipement_transition BEFORE UPDATE ON equipement
FOR EACH ROW
BEGIN
  IF NEW.statut <> OLD.statut AND NOT (
       (OLD.statut = 'commande'            AND NEW.statut = 'en_stock')
    OR (OLD.statut = 'en_stock'            AND NEW.statut IN ('attribue','maintenance','perdu_vole'))
    OR (OLD.statut = 'attribue'            AND NEW.statut IN ('en_stock','attente_restitution','maintenance','perdu_vole'))
    OR (OLD.statut = 'attente_restitution' AND NEW.statut IN ('en_stock','perdu_vole'))
    OR (OLD.statut = 'maintenance'         AND NEW.statut IN ('en_stock','attribue','rebut'))
    OR (OLD.statut = 'perdu_vole'          AND NEW.statut = 'en_stock')
  ) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Transition de statut interdite';
  END IF;
END//
DELIMITER ;

-- ---------------------------------------------------------------------
-- Licences
-- ---------------------------------------------------------------------
CREATE TABLE licence (
  id_lic               BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  logiciel             VARCHAR(120) NOT NULL,
  type_licence         ENUM('abonnement','perpetuelle') NOT NULL,
  mode_attribution     ENUM('par_personne','par_poste') NOT NULL,
  cle_produit_chiffree VARBINARY(512)   NULL,            -- chiffrée par l'application
  id_cle_chiffrement   VARCHAR(64)      NULL,            -- version de la clé de chiffrement
  nb_postes_max        INT UNSIGNED NOT NULL,
  cout_annuel_ht       DECIMAL(10,2)    NULL,
  date_expiration      DATE             NULL,
  CONSTRAINT ck_lic_postes CHECK (nb_postes_max > 0),
  CONSTRAINT ck_lic_cle    CHECK ((cle_produit_chiffree IS NULL) = (id_cle_chiffrement IS NULL))
) ENGINE=InnoDB;

CREATE TABLE affectation_licence (
  id_affectation BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_lic         BIGINT UNSIGNED NOT NULL,              -- « consomme » 1,1
  id_equip       BIGINT UNSIGNED  NULL,                 -- « sur » 0,1
  id_user        BIGINT UNSIGNED  NULL,                 -- « pour » 0,1
  date_debut     DATE         NOT NULL,
  date_fin       DATE             NULL,
  CONSTRAINT fk_aff_lic   FOREIGN KEY (id_lic)   REFERENCES licence (id_lic),
  CONSTRAINT fk_aff_equip FOREIGN KEY (id_equip) REFERENCES equipement (id_equip),
  CONSTRAINT fk_aff_user  FOREIGN KEY (id_user)  REFERENCES utilisateur (id_user),
  -- exactement une cible : un équipement OU un utilisateur
  CONSTRAINT ck_aff_cible CHECK ((id_equip IS NULL) <> (id_user IS NULL)),
  CONSTRAINT ck_aff_dates CHECK (date_fin IS NULL OR date_fin >= date_debut)
) ENGINE=InnoDB;

-- Sièges utilisés : calculés, jamais saisis
CREATE VIEW v_licence_utilisation AS
SELECT l.id_lic, l.logiciel, l.nb_postes_max,
       COUNT(a.id_affectation) AS postes_utilises,
       CAST(COUNT(a.id_affectation) AS SIGNED) - CAST(l.nb_postes_max AS SIGNED) AS ecart,
       DATEDIFF(l.date_expiration, CURRENT_DATE) AS jours_avant_echeance
FROM licence l
LEFT JOIN affectation_licence a ON a.id_lic = l.id_lic AND a.date_fin IS NULL
GROUP BY l.id_lic, l.logiciel, l.nb_postes_max, l.date_expiration;

-- ---------------------------------------------------------------------
-- Support
-- ---------------------------------------------------------------------
CREATE TABLE politique_sla (
  priorite             ENUM('critique','majeure','mineure') PRIMARY KEY,
  delai_minutes        INT UNSIGNED NOT NULL,
  escalade_minutes     INT UNSIGNED NOT NULL,
  CONSTRAINT ck_sla CHECK (escalade_minutes <= delai_minutes)
) ENGINE=InnoDB;

CREATE TABLE ticket (
  id_ticket      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  titre          VARCHAR(160) NOT NULL,
  description    TEXT         NOT NULL,                 -- texte formaté nettoyé à l'affichage
  priorite       ENUM('critique','majeure','mineure') NOT NULL,
  statut         ENUM('ouvert','en_cours','en_attente','resolu','clos') NOT NULL DEFAULT 'ouvert',
  id_createur    BIGINT UNSIGNED NOT NULL,              -- « ouvert par » 1,1
  id_technicien  BIGINT UNSIGNED  NULL,                 -- 0,1 : pas encore assigné
  id_equip       BIGINT UNSIGNED  NULL,                 -- « concerne » 0,1
  ouvert_par_qr  BOOLEAN      NOT NULL DEFAULT FALSE,
  date_creation  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  echeance_sla   DATETIME     NOT NULL,
  date_cloture   DATETIME         NULL,
  CONSTRAINT fk_ticket_createur FOREIGN KEY (id_createur)   REFERENCES utilisateur (id_user),
  CONSTRAINT fk_ticket_tech     FOREIGN KEY (id_technicien) REFERENCES utilisateur (id_user),
  CONSTRAINT fk_ticket_equip    FOREIGN KEY (id_equip)      REFERENCES equipement (id_equip),
  CONSTRAINT fk_ticket_sla      FOREIGN KEY (priorite)      REFERENCES politique_sla (priorite),
  CONSTRAINT ck_ticket_cloture  CHECK (date_cloture IS NULL OR statut IN ('resolu','clos')),
  INDEX ix_ticket_ouverts (statut, echeance_sla)
) ENGINE=InnoDB;

CREATE TABLE piece_jointe (
  id_piece       BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_ticket      BIGINT UNSIGNED NOT NULL,
  nom_affiche    VARCHAR(160) NOT NULL,
  nom_stockage   CHAR(36)     NOT NULL,                 -- nom aléatoire, hors du dossier web
  type_mime      ENUM('image/png','image/jpeg','application/pdf','text/plain') NOT NULL,
  taille_octets  INT UNSIGNED NOT NULL,
  analyse_av     ENUM('en_attente','saine','infectee') NOT NULL DEFAULT 'en_attente',
  CONSTRAINT uq_piece_stockage UNIQUE (nom_stockage),
  CONSTRAINT fk_piece_ticket FOREIGN KEY (id_ticket) REFERENCES ticket (id_ticket) ON DELETE CASCADE,
  CONSTRAINT ck_piece_taille CHECK (taille_octets <= 10485760)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- Journal d'audit : ajout seul, chaîné
-- ---------------------------------------------------------------------
CREATE TABLE log_audit (
  id_log          BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  horodatage      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  acteur          VARCHAR(255) NOT NULL,                -- sub_oidc ou pseudonyme après la durée légale
  action          VARCHAR(60)  NOT NULL,
  entite_cible    VARCHAR(60)  NOT NULL,
  id_cible        VARCHAR(64)      NULL,
  details_json    JSON             NULL,                -- jamais de secret
  adresse_ip      VARBINARY(16)    NULL,
  appareil        VARCHAR(120)     NULL,
  hash_precedent  BINARY(32)   NOT NULL,
  hash            BINARY(32)   NOT NULL,                -- HMAC(hash_precedent || contenu)
  CONSTRAINT uq_log_hash UNIQUE (hash),
  INDEX ix_log_cible (entite_cible, id_cible)
) ENGINE=InnoDB;

DELIMITER //
CREATE TRIGGER trg_log_audit_no_update BEFORE UPDATE ON log_audit
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Le journal est en ajout seul'//
CREATE TRIGGER trg_log_audit_no_delete BEFORE DELETE ON log_audit
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Le journal est en ajout seul'//
DELIMITER ;

-- ---------------------------------------------------------------------
-- Droits : moindre privilège
-- Le mot de passe du compte applicatif vient du fichier .env, jamais d'ici.
-- ---------------------------------------------------------------------
-- CREATE USER 'gestion_app'@'%' IDENTIFIED BY '<depuis .env>';
-- GRANT SELECT, INSERT, UPDATE, DELETE ON vigil_gestion.* TO 'gestion_app'@'%';
-- REVOKE UPDATE, DELETE ON vigil_gestion.log_audit FROM 'gestion_app'@'%';
-- (MySQL n'accepte pas de REVOKE partiel sur un GRANT global à la base :
--  en pratique, les droits sont accordés table par table par le script de
--  migration, et log_audit ne reçoit que SELECT, INSERT.)

INSERT INTO politique_sla (priorite, delai_minutes, escalade_minutes) VALUES
  ('critique', 240, 180), ('majeure', 1440, 1080), ('mineure', 4320, 3600);
