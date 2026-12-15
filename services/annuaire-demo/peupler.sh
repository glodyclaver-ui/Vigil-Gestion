#!/bin/sh
# Structure de démonstration : OU Vigil (seule zone confiée au connecteur), comptes et groupes qui
# correspondent aux données de démonstration de Vigil Gestion, et deux anomalies à faire trouver
# par le rapprochement (un compte orphelin, un salarié qui a gardé un accès sensible).
set -eu
BASE="DC=vigil,DC=local"
V="OU=Vigil,$BASE"
st() { samba-tool "$@" >/dev/null; }

st ou add "$V"
st ou add "OU=Groupes,$V"
st ou add "OU=Employes,$V"
for s in DSI RH Commercial Comptabilite; do st ou add "OU=$s,OU=Employes,$V"; done

for g in GG-Tous GG-Commercial GG-CRM GG-VPN GG-Compta GG-Compta-Paie GG-RH GG-RH-Dossiers GG-DSI GG-Admins-Serveurs; do
  st group add "$g" --groupou="OU=Groupes,OU=Vigil"
done

# Compte de service du connecteur : AUCUN droit d'administrateur du domaine. Il est simple utilisateur,
# avec une délégation limitée à l'OU Vigil (créer, modifier, activer/désactiver des comptes, réinitialiser
# les mots de passe, gérer les membres des groupes de cette OU). Il ne peut pas toucher aux groupes
# à privilèges (Domain Admins & co. sont hors de l'OU).
st user add svc-vigil "$SAMBA_SVC_PASSWORD" --description="Connecteur Vigil Gestion (délégué sur OU=Vigil)"
SID=$(samba-tool user show svc-vigil --attributes=objectSid | awk '/^objectSid:/ {print $2}')
# GA = contrôle total, hérité (CI) sur les objets de l'OU Vigil uniquement
samba-tool dsacl set --objectdn="$V" --sddl="(A;CI;GA;;;$SID)" >/dev/null

mk() { # login prenom nom service groupes...
  login=$1; prenom=$2; nom=$3; service=$4; shift 4
  st user add "$login" "Init-$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')-Aa1!" --given-name="$prenom" --surname="$nom" \
     --userou="OU=$service,OU=Employes,OU=Vigil" --mail-address="$login@vigil-demo.fr"
  for g in GG-Tous "$@"; do st group addmembers "$g" "$login"; done
}
mk admin.vigil     Admin   Vigil    DSI          GG-VPN GG-DSI GG-Admins-Serveurs
mk karim.benali    Karim   Benali   DSI          GG-VPN GG-DSI
mk sophie.martin   Sophie  Martin   RH           GG-RH GG-RH-Dossiers
mk julien.petit    Julien  Petit    Commercial   GG-Commercial GG-CRM GG-VPN
mk lea.moreau      Lea     Moreau   Commercial   GG-Commercial GG-CRM GG-VPN
mk paul.durand     Paul    Durand   Comptabilite GG-Compta GG-Compta-Paie
mk camille.lefevre Camille Lefevre  Commercial   GG-Commercial GG-CRM GG-VPN
mk hugo.garnier    Hugo    Garnier  Commercial   GG-Commercial GG-CRM GG-VPN GG-Compta-Paie
mk ines.roux       Ines    Roux     RH           GG-RH GG-RH-Dossiers
# anomalie : un ancien stagiaire jamais désactivé (aucune fiche RH)
mk stagiaire.2024  Stagiaire Ete    Commercial   GG-Commercial
echo "Domaine de démonstration prêt."
