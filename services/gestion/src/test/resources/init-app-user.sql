-- Compte applicatif sans aucun droit : Flyway (afterMigrate.sql) lui accorde le strict nécessaire, table par table.
CREATE USER IF NOT EXISTS 'gestion_app'@'%' IDENTIFIED BY 'mot-de-passe-de-test-seulement';
