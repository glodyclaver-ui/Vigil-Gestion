-- Données de démonstration (fictives) : chargées seulement si FLYWAY_LOCATIONS inclut classpath:db/demo.
-- Les dates sont relatives au jour du premier lancement, pour que garanties et échéances parlent toujours.
INSERT INTO departement (id_dept, nom_dept, centre_cout, ou_ldap) VALUES
  (1, 'Direction des systèmes d''information', 'DSI-100', 'OU=DSI,OU=Employes,OU=Vigil,DC=vigil,DC=local'),
  (2, 'Ressources humaines', 'RH-200', 'OU=RH,OU=Employes,OU=Vigil,DC=vigil,DC=local'),
  (3, 'Commercial', 'COM-300', 'OU=Commercial,OU=Employes,OU=Vigil,DC=vigil,DC=local'),
  (4, 'Comptabilité', 'CPT-400', 'OU=Comptabilite,OU=Employes,OU=Vigil,DC=vigil,DC=local');
INSERT INTO utilisateur (id_user, matricule, nom, prenom, email, login_ad, poste, id_dept, statut_ad, date_entree) VALUES
  (1, 'A0001', 'Vigil', 'Admin', 'admin@vigil-demo.fr', 'admin.vigil', 'Administrateur systèmes', 1, 'actif', '2021-09-01'),
  (2, 'A0002', 'Benali', 'Karim', 'technicien@vigil-demo.fr', 'karim.benali', 'Technicien support', 1, 'actif', '2022-03-14'),
  (3, 'A0003', 'Martin', 'Sophie', 'rh@vigil-demo.fr', 'sophie.martin', 'Responsable RH', 2, 'actif', '2020-01-06'),
  (4, 'A0004', 'Petit', 'Julien', 'manager@vigil-demo.fr', 'julien.petit', 'Directeur commercial', 3, 'actif', '2019-05-20'),
  (5, 'A0005', 'Moreau', 'Léa', 'employe@vigil-demo.fr', 'lea.moreau', 'Commerciale', 3, 'actif', '2023-02-01'),
  (6, 'A0006', 'Durand', 'Paul', 'paul.durand@vigil-demo.fr', 'paul.durand', 'Comptable', 4, 'actif', '2018-11-12'),
  (7, 'A0007', 'Lefèvre', 'Camille', 'camille.lefevre@vigil-demo.fr', 'camille.lefevre', 'Commerciale', 3, 'actif', '2024-06-03'),
  (8, 'A0008', 'Garnier', 'Hugo', 'hugo.garnier@vigil-demo.fr', 'hugo.garnier', 'Commercial', 3, 'actif', '2022-09-19'),
  (9, 'A0009', 'Roux', 'Inès', 'ines.roux@vigil-demo.fr', 'ines.roux', 'Chargée RH', 2, 'actif', '2023-10-02'),
  (10, 'A0010', 'Haddad', 'Nora', NULL, NULL, 'Commerciale', 3, 'a_creer', DATE_ADD(CURRENT_DATE, INTERVAL 14 DAY));
UPDATE utilisateur SET id_manager = 1 WHERE id_user = 2;
UPDATE utilisateur SET id_manager = 4 WHERE id_user = 5;
UPDATE utilisateur SET id_manager = 4 WHERE id_user = 7;
UPDATE utilisateur SET id_manager = 4 WHERE id_user = 8;
UPDATE utilisateur SET id_manager = 3 WHERE id_user = 9;
UPDATE utilisateur SET id_manager = 4 WHERE id_user = 10;
INSERT INTO groupe_annuaire (id_groupe, dn_groupe, libelle, sensible) VALUES
  (1, 'CN=GG-Tous,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Tous les salariés', FALSE),
  (2, 'CN=GG-Commercial,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Service commercial', FALSE),
  (3, 'CN=GG-CRM,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Accès au CRM', FALSE),
  (4, 'CN=GG-VPN,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Accès VPN', FALSE),
  (5, 'CN=GG-Compta,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Service comptabilité', FALSE),
  (6, 'CN=GG-Compta-Paie,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Logiciel de paie', TRUE),
  (7, 'CN=GG-RH,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Service RH', FALSE),
  (8, 'CN=GG-RH-Dossiers,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Dossiers du personnel', TRUE),
  (9, 'CN=GG-DSI,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Équipe informatique', FALSE),
  (10, 'CN=GG-Admins-Serveurs,OU=Groupes,OU=Vigil,DC=vigil,DC=local', 'Administration des serveurs', TRUE),
  (11, 'CN=Domain Admins,CN=Users,DC=vigil,DC=local', 'Admins du domaine (surveillé, jamais accordé)', TRUE);
INSERT INTO modele (id_modele, fabricant, reference, type_materiel, duree_garantie_mois) VALUES
  (1, 'Dell', 'Latitude 5450', 'portable', 36),
  (2, 'Lenovo', 'ThinkPad T14 Gen 5', 'portable', 36),
  (3, 'Dell', 'P2425H', 'ecran', 36),
  (4, 'HP', 'EliteDesk 800 G9', 'fixe', 36),
  (5, 'Apple', 'iPhone 15', 'telephone', 24),
  (6, 'Brother', 'HL-L5210DN', 'imprimante', 12);
INSERT INTO profil_metier (id_profil, libelle_poste, id_dept, pack_materiel, valide_par_it) VALUES
  (1, 'Commerciale', 3, '[1, 3]', TRUE),
  (2, 'Commercial', 3, '[1, 3]', TRUE),
  (3, 'Directeur commercial', 3, '[2, 3, 5]', TRUE),
  (4, 'Comptable', 4, '[4, 3]', TRUE),
  (5, 'Chargée RH', 2, '[1]', TRUE),
  (6, 'Responsable RH', 2, '[1, 5]', TRUE),
  (7, 'Technicien support', 1, '[2, 3, 5]', TRUE),
  (8, 'Administrateur systèmes', 1, '[2, 3, 5]', TRUE);
INSERT INTO profil_groupe (id_profil, id_groupe) VALUES
  (1, 1),
  (1, 2),
  (1, 3),
  (1, 4),
  (2, 1),
  (2, 2),
  (2, 3),
  (2, 4),
  (3, 1),
  (3, 2),
  (3, 3),
  (3, 4),
  (4, 1),
  (4, 5),
  (4, 6),
  (5, 1),
  (5, 7),
  (5, 8),
  (6, 1),
  (6, 7),
  (6, 8),
  (7, 1),
  (7, 4),
  (7, 9),
  (8, 1),
  (8, 4),
  (8, 9),
  (8, 10);
INSERT INTO commande (id_commande, numero, fournisseur, date_commande, montant_ht) VALUES
  (1, 'CMD-2024-031', 'Dell Technologies France', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), 6840.00),
  (2, 'CMD-2025-112', 'Lenovo Pro', DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), 4560.00),
  (3, 'CMD-2026-004', 'Dell Technologies France', DATE_SUB(CURRENT_DATE, INTERVAL 6 DAY), 2280.00);
INSERT INTO equipement (id_equip, code_court, num_serie, hostname, id_modele, id_commande, statut, date_achat, fin_garantie, prix_achat_ht, emplacement, disque_chiffre) VALUES
  (1, 'EQ-CZ6E-P34V', 'DL81924865', 'PC-COM-014', 1, 1, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 1140.00, NULL, TRUE),
  (2, 'EQ-5DM3-YJ83', 'DL21535642', 'PC-COM-015', 1, 1, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 1140.00, NULL, TRUE),
  (3, 'EQ-FF49-4KF3', 'DL85893910', 'PC-COM-016', 1, 1, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 1140.00, NULL, FALSE),
  (4, 'EQ-5Z9P-PMZ3', 'DL87457446', NULL, 3, 1, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 190.00, NULL, FALSE),
  (5, 'EQ-ME39-3KW6', 'DL48870700', NULL, 3, 1, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 190.00, 'Réserve DSI, 2e étage', FALSE),
  (6, 'EQ-F6K5-MBKV', 'DL34256684', 'PC-COM-017', 1, 1, 'maintenance', DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 33 MONTH), INTERVAL 36 MONTH), 1140.00, 'Atelier DSI', TRUE),
  (7, 'EQ-5MMP-8D5K', 'LN18427393', 'PC-DSI-003', 2, 2, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), INTERVAL 36 MONTH), 1520.00, NULL, TRUE),
  (8, 'EQ-M3N8-HQKF', 'LN52164119', 'PC-DIR-001', 2, 2, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), INTERVAL 36 MONTH), 1520.00, NULL, TRUE),
  (9, 'EQ-GMYG-DB9U', 'LN34127884', NULL, 2, 2, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 7 MONTH), INTERVAL 36 MONTH), 1520.00, 'Réserve DSI, 2e étage', TRUE),
  (10, 'EQ-RT94-MBJH', 'AP56100526', NULL, 5, NULL, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), INTERVAL 24 MONTH), 820.00, NULL, TRUE),
  (11, 'EQ-SGBN-45JF', 'AP32140838', NULL, 5, NULL, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), INTERVAL 24 MONTH), 820.00, NULL, TRUE),
  (12, 'EQ-TC6Y-HF3Z', 'AP99686414', NULL, 5, NULL, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 14 MONTH), INTERVAL 24 MONTH), 820.00, 'Réserve DSI, 2e étage', TRUE),
  (13, 'EQ-4TKM-UXVC', 'HP55650450', 'PC-CPT-002', 4, NULL, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 29 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 29 MONTH), INTERVAL 36 MONTH), 780.00, NULL, TRUE),
  (14, 'EQ-RDNH-MUG4', 'HP22562241', 'PC-CPT-003', 4, NULL, 'perdu_vole', DATE_SUB(CURRENT_DATE, INTERVAL 29 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 29 MONTH), INTERVAL 36 MONTH), 780.00, NULL, FALSE),
  (15, 'EQ-ZAHR-Q43S', 'BR51554798', NULL, 6, NULL, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 22 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 22 MONTH), INTERVAL 12 MONTH), 340.00, 'Réserve DSI, 2e étage', FALSE),
  (16, 'EQ-PMQV-GBRE', 'DL99745048', NULL, 1, 3, 'commande', DATE_SUB(CURRENT_DATE, INTERVAL 6 DAY), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 6 DAY), INTERVAL 36 MONTH), 1140.00, NULL, FALSE),
  (17, 'EQ-D2ZG-D7N5', 'DL76262352', NULL, 1, 3, 'commande', DATE_SUB(CURRENT_DATE, INTERVAL 6 DAY), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 6 DAY), INTERVAL 36 MONTH), 1140.00, NULL, FALSE),
  (18, 'EQ-38TB-6S9E', 'DL62472380', 'PC-DSI-001', 1, NULL, 'attribue', DATE_SUB(CURRENT_DATE, INTERVAL 35 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 35 MONTH), INTERVAL 36 MONTH), 1100.00, NULL, TRUE),
  (19, 'EQ-YWH4-7GEK', 'DL47290936', NULL, 3, NULL, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 20 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 20 MONTH), INTERVAL 36 MONTH), 190.00, 'Réserve DSI, 2e étage', FALSE),
  (20, 'EQ-X6VF-WKAR', 'DL65740154', NULL, 1, NULL, 'en_stock', DATE_SUB(CURRENT_DATE, INTERVAL 11 MONTH), DATE_ADD(DATE_SUB(CURRENT_DATE, INTERVAL 11 MONTH), INTERVAL 36 MONTH), 1140.00, 'Réserve DSI, 2e étage', TRUE);
INSERT INTO attribution (id_equip, id_user, date_debut, etat_remise, bon_remise_signe) VALUES
  (1, 5, DATE_SUB(CURRENT_DATE, INTERVAL 32 MONTH), 'neuf', TRUE),
  (2, 7, DATE_SUB(CURRENT_DATE, INTERVAL 32 MONTH), 'neuf', TRUE),
  (3, 8, DATE_SUB(CURRENT_DATE, INTERVAL 32 MONTH), 'neuf', TRUE),
  (4, 5, DATE_SUB(CURRENT_DATE, INTERVAL 32 MONTH), 'neuf', TRUE),
  (7, 2, DATE_SUB(CURRENT_DATE, INTERVAL 6 MONTH), 'neuf', TRUE),
  (8, 4, DATE_SUB(CURRENT_DATE, INTERVAL 6 MONTH), 'neuf', TRUE),
  (10, 4, DATE_SUB(CURRENT_DATE, INTERVAL 13 MONTH), 'neuf', TRUE),
  (11, 2, DATE_SUB(CURRENT_DATE, INTERVAL 13 MONTH), 'neuf', TRUE),
  (13, 6, DATE_SUB(CURRENT_DATE, INTERVAL 28 MONTH), 'neuf', TRUE),
  (18, 1, DATE_SUB(CURRENT_DATE, INTERVAL 34 MONTH), 'neuf', TRUE);
INSERT INTO historique_statut (id_equip, ancien_statut, nouveau_statut, par_user, motif) VALUES
  (1, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (2, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (3, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (4, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (5, NULL, 'en_stock', 2, 'Reprise de l''inventaire'),
  (6, NULL, 'maintenance', 2, 'Reprise de l''inventaire'),
  (7, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (8, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (9, NULL, 'en_stock', 2, 'Reprise de l''inventaire'),
  (10, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (11, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (12, NULL, 'en_stock', 2, 'Reprise de l''inventaire'),
  (13, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (14, NULL, 'perdu_vole', 2, 'Reprise de l''inventaire'),
  (15, NULL, 'en_stock', 2, 'Reprise de l''inventaire'),
  (16, NULL, 'commande', 2, 'Reprise de l''inventaire'),
  (17, NULL, 'commande', 2, 'Reprise de l''inventaire'),
  (18, NULL, 'attribue', 2, 'Reprise de l''inventaire'),
  (19, NULL, 'en_stock', 2, 'Reprise de l''inventaire'),
  (20, NULL, 'en_stock', 2, 'Reprise de l''inventaire');
INSERT INTO licence (id_lic, logiciel, type_licence, mode_attribution, nb_postes_max, cout_annuel_ht, date_expiration) VALUES
  (1, 'Microsoft 365 Business Standard', 'abonnement', 'par_personne', 10, 1344.00, DATE_ADD(CURRENT_DATE, INTERVAL 45 DAY)),
  (2, 'Adobe Acrobat Pro', 'abonnement', 'par_personne', 2, 479.76, DATE_ADD(CURRENT_DATE, INTERVAL 210 DAY)),
  (3, 'Sage Paie', 'abonnement', 'par_personne', 2, 1200.00, DATE_ADD(CURRENT_DATE, INTERVAL 300 DAY)),
  (4, 'Windows 11 Professionnel', 'perpetuelle', 'par_poste', 20, NULL, NULL),
  (5, 'Salesforce Sales Cloud', 'abonnement', 'par_personne', 6, 5400.00, DATE_ADD(CURRENT_DATE, INTERVAL 120 DAY));
INSERT INTO affectation_licence (id_lic, id_user, date_debut) VALUES
  (1, 1, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 2, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 3, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 4, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 5, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 6, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 7, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 8, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (1, 9, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (2, 4, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (2, 6, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (3, 6, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (5, 4, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (5, 5, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (5, 7, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (5, 8, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY));
INSERT INTO affectation_licence (id_lic, id_equip, date_debut) VALUES
  (4, 1, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 2, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 3, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 6, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 7, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 8, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 13, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY)),
  (4, 18, DATE_SUB(CURRENT_DATE, INTERVAL 100 DAY));
INSERT INTO ticket (titre, description, priorite, statut, id_createur, id_technicien, id_equip, ouvert_par_qr, date_creation, echeance_sla) VALUES
  ('Écran qui clignote', 'L''écran du bureau clignote quand on bouge le câble.', 'mineure', 'en_cours', 5, 2, 4, TRUE, DATE_SUB(UTC_TIMESTAMP(), INTERVAL 2 DAY), DATE_ADD(DATE_SUB(UTC_TIMESTAMP(), INTERVAL 2 DAY), INTERVAL 4320 MINUTE)),
  ('Pas d''accès au VPN depuis l''hôtel', 'Message « délai dépassé » en se connectant au VPN.', 'majeure', 'ouvert', 8, NULL, 3, FALSE, DATE_SUB(UTC_TIMESTAMP(), INTERVAL 20 HOUR), DATE_ADD(DATE_SUB(UTC_TIMESTAMP(), INTERVAL 20 HOUR), INTERVAL 1440 MINUTE)),
  ('Portable volé dans le train', 'Sacoche volée, déclaration de vol faite.', 'critique', 'resolu', 6, 2, 14, FALSE, DATE_SUB(UTC_TIMESTAMP(), INTERVAL 40 DAY), DATE_ADD(DATE_SUB(UTC_TIMESTAMP(), INTERVAL 40 DAY), INTERVAL 240 MINUTE));
UPDATE ticket SET date_cloture = DATE_ADD(date_creation, INTERVAL 3 HOUR) WHERE statut = 'resolu';
-- Groupes réellement détenus (le connecteur les remplace au premier relevé de l'annuaire).
INSERT INTO groupe_detenu (id_user, id_groupe, releve_le) SELECT u.id_user, pg.id_groupe, UTC_TIMESTAMP() FROM utilisateur u JOIN profil_metier p ON p.libelle_poste = u.poste AND p.id_dept = u.id_dept JOIN profil_groupe pg ON pg.id_profil = p.id_profil WHERE u.statut_ad = 'actif';
INSERT INTO groupe_detenu (id_user, id_groupe, releve_le) VALUES (8, 6, UTC_TIMESTAMP());   -- Hugo a gardé l'accès paie d'un ancien poste
