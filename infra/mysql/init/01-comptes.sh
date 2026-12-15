#!/bin/sh
# Deux comptes MySQL, au premier démarrage :
#   gestion_owner : propriétaire du schéma, utilisé UNIQUEMENT par le conteneur de migration (Flyway)
#   gestion_app   : compte de l'application, sans aucun droit au départ ; la migration lui accorde
#                   le strict nécessaire, table par table (log_audit : SELECT et INSERT seulement).
# Les deux exigent TLS.
set -eu
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE USER 'gestion_owner'@'%' IDENTIFIED BY '${MYSQL_OWNER_PASSWORD}' REQUIRE SSL;
GRANT ALL PRIVILEGES ON vigil_gestion.* TO 'gestion_owner'@'%' WITH GRANT OPTION;
CREATE USER 'gestion_app'@'%' IDENTIFIED BY '${MYSQL_APP_PASSWORD}' REQUIRE SSL;
FLUSH PRIVILEGES;
SQL
