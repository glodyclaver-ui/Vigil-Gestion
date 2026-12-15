-- =====================================================================
-- Vigil Gestion · compléments nécessaires au code (v1.0)
-- =====================================================================

-- Code d'activation remis par le manager (D16) : seule son empreinte est gardée.
CREATE TABLE code_activation (
  id_code       BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_user       BIGINT UNSIGNED NOT NULL,
  empreinte     CHAR(64)     NOT NULL,               -- HMAC-SHA256 du code
  expire_le     DATETIME     NOT NULL,
  essais        TINYINT UNSIGNED NOT NULL DEFAULT 0,
  utilise_le    DATETIME         NULL,
  cree_le       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_code_user UNIQUE (id_user),
  CONSTRAINT fk_code_user FOREIGN KEY (id_user) REFERENCES utilisateur (id_user) ON DELETE CASCADE,
  CONSTRAINT ck_code_essais CHECK (essais <= 5)
) ENGINE=InnoDB;

-- Revue des accès (trimestrielle) : chaque manager confirme ou retire les groupes de son équipe.
CREATE TABLE revue_acces (
  id_revue      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  libelle       VARCHAR(80)  NOT NULL,
  ouverte_le    DATE         NOT NULL,
  echeance      DATE         NOT NULL,
  cloturee_le   DATE             NULL,
  CONSTRAINT uq_revue UNIQUE (libelle)
) ENGINE=InnoDB;

CREATE TABLE revue_ligne (
  id_ligne      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_revue      BIGINT UNSIGNED NOT NULL,
  id_user       BIGINT UNSIGNED NOT NULL,
  id_groupe     BIGINT UNSIGNED NOT NULL,
  id_reviseur   BIGINT UNSIGNED NOT NULL,             -- le manager
  decision      ENUM('a_faire','garder','retirer') NOT NULL DEFAULT 'a_faire',
  decide_le     DATETIME         NULL,
  CONSTRAINT uq_revue_ligne UNIQUE (id_revue, id_user, id_groupe),
  CONSTRAINT fk_rl_revue  FOREIGN KEY (id_revue)    REFERENCES revue_acces (id_revue) ON DELETE CASCADE,
  CONSTRAINT fk_rl_user   FOREIGN KEY (id_user)     REFERENCES utilisateur (id_user),
  CONSTRAINT fk_rl_groupe FOREIGN KEY (id_groupe)   REFERENCES groupe_annuaire (id_groupe),
  CONSTRAINT fk_rl_rev    FOREIGN KEY (id_reviseur) REFERENCES utilisateur (id_user)
) ENGINE=InnoDB;

-- Groupes effectivement détenus dans l'annuaire (relevés par le connecteur) : base du rapprochement.
CREATE TABLE groupe_detenu (
  id_user       BIGINT UNSIGNED NOT NULL,
  id_groupe     BIGINT UNSIGNED NOT NULL,
  releve_le     DATETIME     NOT NULL,
  PRIMARY KEY (id_user, id_groupe),
  CONSTRAINT fk_gd_user   FOREIGN KEY (id_user)   REFERENCES utilisateur (id_user) ON DELETE CASCADE,
  CONSTRAINT fk_gd_groupe FOREIGN KEY (id_groupe) REFERENCES groupe_annuaire (id_groupe)
) ENGINE=InnoDB;

-- Écarts trouvés par le rapprochement quotidien annuaire ↔ RH.
CREATE TABLE ecart_rapprochement (
  id_ecart      BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  type_ecart    ENUM('compte_orphelin','parti_mais_actif','groupe_hors_profil','groupe_interdit','compte_manquant') NOT NULL,
  login_ad      VARCHAR(64)  NOT NULL,
  id_user       BIGINT UNSIGNED  NULL,
  detail        VARCHAR(255) NOT NULL,
  trouve_le     DATETIME     NOT NULL,
  traite_le     DATETIME         NULL,
  traite_par    VARCHAR(254)     NULL,
  CONSTRAINT fk_ecart_user FOREIGN KEY (id_user) REFERENCES utilisateur (id_user) ON DELETE SET NULL,
  INDEX ix_ecart_ouvert (traite_le)
) ENGINE=InnoDB;

-- Identifiant de connexion dans l'annuaire (prenom.nom, unique), choisi à la création du compte.
ALTER TABLE utilisateur ADD COLUMN login_ad VARCHAR(64) NULL AFTER email,
                        ADD CONSTRAINT uq_utilisateur_login UNIQUE (login_ad);

-- Commentaires des tickets (texte simple, jamais de HTML).
CREATE TABLE ticket_commentaire (
  id_com        BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  id_ticket     BIGINT UNSIGNED NOT NULL,
  id_auteur     BIGINT UNSIGNED NOT NULL,
  texte         VARCHAR(2000) NOT NULL,
  le            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_com_ticket FOREIGN KEY (id_ticket) REFERENCES ticket (id_ticket) ON DELETE CASCADE,
  CONSTRAINT fk_com_auteur FOREIGN KEY (id_auteur) REFERENCES utilisateur (id_user)
) ENGINE=InnoDB;

-- Les groupes à privilèges d'Active Directory sont interdits, quoi qu'on saisisse (D17).
CREATE TABLE groupe_interdit_ref (
  cn            VARCHAR(80) PRIMARY KEY
) ENGINE=InnoDB;
INSERT INTO groupe_interdit_ref (cn) VALUES
  ('Domain Admins'), ('Enterprise Admins'), ('Schema Admins'), ('Administrators'), ('Account Operators'),
  ('Backup Operators'), ('Server Operators'), ('Print Operators'), ('DnsAdmins'), ('Group Policy Creator Owners'),
  ('Cert Publishers'), ('Key Admins'), ('Enterprise Key Admins');

DELIMITER //
CREATE TRIGGER trg_groupe_interdit_auto BEFORE INSERT ON groupe_annuaire
FOR EACH ROW
BEGIN
  IF EXISTS (SELECT 1 FROM groupe_interdit_ref r
             WHERE LOWER(NEW.dn_groupe) LIKE CONCAT('cn=', LOWER(r.cn), ',%')) THEN
    SET NEW.interdit = TRUE;
  END IF;
END//
CREATE TRIGGER trg_groupe_interdit_fige BEFORE UPDATE ON groupe_annuaire
FOR EACH ROW
BEGIN
  IF OLD.interdit = TRUE AND NEW.interdit = FALSE THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Un groupe interdit le reste';
  END IF;
END//
DELIMITER ;

-- Tête de la chaîne du journal : une seule ligne, verrouillée (FOR UPDATE) le temps d'ajouter
-- une entrée, pour que deux écritures simultanées ne partent jamais du même maillon.
CREATE TABLE journal_tete (
  id            TINYINT UNSIGNED PRIMARY KEY,
  dernier_hash  BINARY(32) NOT NULL,
  nb            BIGINT UNSIGNED NOT NULL DEFAULT 0,
  CONSTRAINT ck_tete_unique CHECK (id = 1)
) ENGINE=InnoDB;
INSERT INTO journal_tete (id, dernier_hash) VALUES (1, UNHEX(REPEAT('00', 32)));

-- Revue des accès : une décision « retirer » est appliquée dans l'annuaire par le connecteur.
ALTER TABLE revue_ligne ADD COLUMN applique_le DATETIME NULL, ADD COLUMN resultat VARCHAR(255) NULL;

-- Paramètres d'une étape, figés au moment de la planification (identifiant, OU, groupes à ajouter/retirer).
-- Jamais de secret : le mot de passe choisi à l'activation est scellé pour le connecteur et ne passe que par Redis.
ALTER TABLE etape_automatisation ADD COLUMN parametres JSON NULL AFTER action;
