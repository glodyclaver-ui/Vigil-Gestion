# Contrôleur de domaine Active Directory de DÉMONSTRATION (Samba 4), pour montrer le connecteur sur un vrai
# annuaire : LDAPS, compte de service délégué sur une seule OU, groupes, désactivation, mots de passe.
# En production, le connecteur se branche sur l'Active Directory de l'entreprise : ce conteneur n'existe pas.
FROM alpine:3.22
RUN apk add --no-cache samba-dc samba-winbind py3-cryptography tini
COPY entrypoint.sh peupler.sh /usr/local/bin/
RUN chmod 0755 /usr/local/bin/entrypoint.sh /usr/local/bin/peupler.sh && rm -f /etc/samba/smb.conf
EXPOSE 636
HEALTHCHECK --interval=10s --timeout=5s --start-period=90s --retries=12 CMD test -f /var/lib/samba/pret
ENTRYPOINT ["/sbin/tini", "--", "/usr/local/bin/entrypoint.sh"]
