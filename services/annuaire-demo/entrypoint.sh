#!/bin/sh
# Provisionne le domaine au premier démarrage, puis lance Samba au premier plan.
set -eu
: "${SAMBA_ADMIN_PASSWORD:?}" "${SAMBA_SVC_PASSWORD:?}"
REALM=${SAMBA_REALM:-VIGIL.LOCAL}
DOMAIN=${SAMBA_DOMAIN:-VIGIL}

if [ ! -f /var/lib/samba/private/sam.ldb ]; then
  rm -f /etc/samba/smb.conf
  samba-tool domain provision --realm="$REALM" --domain="$DOMAIN" --server-role=dc --dns-backend=SAMBA_INTERNAL \
    --adminpass="$SAMBA_ADMIN_PASSWORD" --use-rfc2307 \
    --option="dns forwarder = 127.0.0.11" --option="vfs objects = dfs_samba4 acl_xattr xattr_tdb" --option="ldap server require strong auth = yes" --option="interfaces = lo eth0" --option="bind interfaces only = yes" --option="dns update command = /bin/true" \
    --option="tls enabled = yes" --option="tls keyfile = tls/key.pem" --option="tls certfile = tls/cert.pem" --option="tls cafile = tls/ca.pem"
  # politique de mots de passe : 12 caractères, complexité, pas d'expiration en démo
  samba-tool domain passwordsettings set --min-pwd-length=12 --complexity=on --max-pwd-age=0 --min-pwd-age=0
  /usr/local/bin/peupler.sh
fi
cp /var/lib/samba/private/krb5.conf /etc/krb5.conf 2>/dev/null || true

samba -i --debug-stdout -d 0 &
PID=$!
# Le certificat TLS (autosigné) est créé au premier démarrage : on publie SEULEMENT l'autorité (ca.pem)
# pour que le connecteur vérifie le serveur. La clé privée ne quitte jamais ce conteneur.
for i in $(seq 1 60); do
  [ -f /var/lib/samba/private/tls/ca.pem ] && break
  sleep 1
done
mkdir -p /ca
cp /var/lib/samba/private/tls/ca.pem /ca/annuaire-ca.pem
chmod 0644 /ca/annuaire-ca.pem
touch /var/lib/samba/pret
wait $PID
