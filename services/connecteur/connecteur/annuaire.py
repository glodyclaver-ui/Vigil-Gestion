"""Opérations sur l'annuaire (ldap3, LDAPS avec vérification du certificat). Chaque opération est idempotente :
la rejouer après une coupure ne change rien de plus."""
import logging
import secrets
import ssl
import string
from datetime import datetime, timezone

from ldap3 import MODIFY_ADD, MODIFY_DELETE, MODIFY_REPLACE, SUBTREE, Connection, Server, Tls
from ldap3.utils.conv import escape_filter_chars
from ldap3.utils.dn import escape_rdn

from .regles import Refus, dans_ou, verifier_groupe, verifier_login, verifier_ou

LOG = logging.getLogger("connecteur.annuaire")
UAC_NORMAL, UAC_DESACTIVE = 0x200, 0x2
DEJA = {20, 68}           # attributeOrValueExists, entryAlreadyExists
ABSENT = {16, 32}         # noSuchAttribute, noSuchObject


def mot_de_passe_aleatoire(n: int = 32) -> str:
    """Aléatoire cryptographique, conforme à la complexité AD ; jamais journalisé, jamais transmis."""
    alpha = string.ascii_letters + string.digits + "!#%+-=?@_"
    while True:
        p = "".join(secrets.choice(alpha) for _ in range(n))
        if any(c.islower() for c in p) and any(c.isupper() for c in p) and any(c.isdigit() for c in p) and any(not c.isalnum() for c in p):
            return p


def _pwd(p: str) -> bytes:
    return ('"' + p + '"').encode("utf-16-le")


class Annuaire:
    def __init__(self, url: str, bind: str, mot_de_passe: str, ca: str, base_ou: str, upn: str):
        tls = Tls(validate=ssl.CERT_REQUIRED, version=ssl.PROTOCOL_TLS_CLIENT, ca_certs_file=ca)
        self.server = Server(url, use_ssl=True, tls=tls, connect_timeout=5)
        self.bind, self.mdp, self.base_ou, self.upn = bind, mot_de_passe, base_ou, upn

    def connexion(self) -> Connection:
        c = Connection(self.server, user=self.bind, password=self.mdp, auto_bind=True, raise_exceptions=False, receive_timeout=15)
        return c

    # ---------------------------------------------------------------- lecture
    def trouver(self, c: Connection, login: str) -> dict | None:
        verifier_login(login)
        c.search(self.base_ou, f"(&(objectCategory=person)(objectClass=user)(sAMAccountName={escape_filter_chars(login)}))",
                 SUBTREE, attributes=["distinguishedName", "userAccountControl", "memberOf", "cn"])
        if not c.entries:
            return None
        e = c.entries[0]
        return {"dn": e.entry_dn, "uac": int(e.userAccountControl.value or UAC_NORMAL), "groupes": list(e.memberOf.values or [])}

    def _exiger(self, c: Connection, login: str) -> dict:
        u = self.trouver(c, login)
        if u is None:
            raise Refus(f"Compte {login} introuvable dans l'OU confiée.")
        if not dans_ou(u["dn"], self.base_ou):
            raise Refus("Compte hors de l'OU confiée.")
        return u

    @staticmethod
    def _ok(c: Connection, tolere: set[int] = frozenset()) -> None:
        r = c.result or {}
        code = r.get("result", 0)
        if code != 0 and code not in tolere:
            raise RuntimeError(f"LDAP {code} {r.get('description', '')} {r.get('message', '')}".strip())

    # ---------------------------------------------------------------- écriture
    def creer_compte(self, c: Connection, p: dict) -> str:
        login = verifier_login(p["login"])
        ou = verifier_ou(p["ou"], self.base_ou)
        if self.trouver(c, login) is not None:
            return "Compte déjà présent (rien à faire)"
        cn = f"{p['prenom']} {p['nom']}".strip()
        c.search(ou, f"(cn={escape_filter_chars(cn)})", SUBTREE, attributes=["cn"])
        if c.entries:
            cn = f"{cn} ({login})"
        dn = f"CN={escape_rdn(cn)},{ou}"
        attrs = {
            "objectClass": ["top", "person", "organizationalPerson", "user"],
            "sAMAccountName": login, "userPrincipalName": f"{login}@{self.upn}", "givenName": p["prenom"], "sn": p["nom"],
            "displayName": cn, "mail": p["mail"], "employeeID": p.get("matricule", ""), "title": p.get("poste", ""),
            "department": p.get("service", ""), "description": "Créé par Vigil Gestion",
            "userAccountControl": str(UAC_NORMAL | UAC_DESACTIVE),
        }
        c.add(dn, attributes={k: v for k, v in attrs.items() if v != ""})
        self._ok(c)
        # mot de passe aléatoire que personne ne connaît : le nouvel arrivant choisira le sien avec son code
        c.modify(dn, {"unicodePwd": [(MODIFY_REPLACE, [_pwd(mot_de_passe_aleatoire())])]})
        self._ok(c)
        return f"Compte {login} créé, désactivé, dans {ou.split(',')[0]}"

    def ajouter_groupes(self, c: Connection, p: dict) -> str:
        u = self._exiger(c, p["login"])
        dn = u["dn"]
        if p.get("ou"):
            ou = verifier_ou(p["ou"], self.base_ou)
            if dn.split(",", 1)[1].lower() != ou.lower():
                c.modify_dn(dn, dn.split(",", 1)[0], new_superior=ou)
                self._ok(c)
                dn = f"{dn.split(',', 1)[0]},{ou}"
        if p.get("poste") or p.get("service"):
            c.modify(dn, {k: [(MODIFY_REPLACE, [v])] for k, v in (("title", p.get("poste")), ("department", p.get("service"))) if v})
            self._ok(c)
        n = 0
        for g in p.get("groupes", []):
            g = verifier_groupe(g, self.base_ou)
            c.modify(g, {"member": [(MODIFY_ADD, [dn])]})
            self._ok(c, DEJA)
            n += 1
        return f"{n} groupe(s) appliqué(s)"

    def retirer_groupes(self, c: Connection, p: dict) -> str:
        u = self._exiger(c, p["login"])
        n = 0
        for g in p.get("groupes", []):
            try:
                g = verifier_groupe(g, self.base_ou)
            except Refus:
                LOG.warning("Retrait ignoré (groupe hors zone ou privilégié) : à traiter par un administrateur du domaine.")
                continue
            c.modify(g, {"member": [(MODIFY_DELETE, [u["dn"]])]})
            self._ok(c, ABSENT | {53})       # 53 : déjà retiré (unwillingToPerform sur certains AD)
            n += 1
        return f"{n} groupe(s) retiré(s)"

    def desactiver_compte(self, c: Connection, p: dict) -> str:
        u = self._exiger(c, p["login"])
        if u["uac"] & UAC_DESACTIVE:
            return "Déjà désactivé"
        quand = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
        c.modify(u["dn"], {"userAccountControl": [(MODIFY_REPLACE, [str(u["uac"] | UAC_DESACTIVE)])],
                           "description": [(MODIFY_REPLACE, [f"Désactivé par Vigil Gestion le {quand}"])]})
        self._ok(c)
        return "Compte désactivé"

    def changer_mot_de_passe(self, c: Connection, p: dict) -> str:
        u = self._exiger(c, p["login"])
        c.modify(u["dn"], {"unicodePwd": [(MODIFY_REPLACE, [_pwd(mot_de_passe_aleatoire())])]})
        self._ok(c)
        return "Mot de passe remplacé par une valeur aléatoire inconnue de tous"

    def activer_compte(self, c: Connection, p: dict, mot_de_passe: str) -> str:
        u = self._exiger(c, p["login"])
        c.modify(u["dn"], {"unicodePwd": [(MODIFY_REPLACE, [_pwd(mot_de_passe)])]})
        r = c.result or {}
        if r.get("result", 0) != 0:
            # l'annuaire peut refuser (historique, politique locale) : on le dit sans jamais citer le mot de passe
            raise RuntimeError("L'annuaire a refusé le mot de passe choisi (politique du domaine).")
        c.modify(u["dn"], {"userAccountControl": [(MODIFY_REPLACE, [str((u["uac"] & ~UAC_DESACTIVE) | UAC_NORMAL)])]})
        self._ok(c)
        return "Compte activé"

    def retirer_membre(self, c: Connection, login: str, groupe: str) -> str:
        u = self._exiger(c, login)
        g = verifier_groupe(groupe, self.base_ou)
        c.modify(g, {"member": [(MODIFY_DELETE, [u["dn"]])]})
        self._ok(c, ABSENT)
        return "Retiré"

    def releve(self, c: Connection) -> list[dict]:
        """État réel des comptes de l'OU : actif ou non, groupes (y compris hors OU, pour repérer les privilèges)."""
        comptes = []
        c.extend.standard.paged_search(self.base_ou, "(&(objectCategory=person)(objectClass=user))", SUBTREE,
                                       attributes=["sAMAccountName", "userAccountControl", "memberOf"], paged_size=500, generator=False)
        for e in c.response or []:
            if e.get("type") != "searchResEntry":
                continue
            a = e["attributes"]
            login = str(a.get("sAMAccountName") or "").lower()
            if not login:
                continue
            uac = int(a.get("userAccountControl") or UAC_NORMAL)
            comptes.append({"login": login, "actif": not (uac & UAC_DESACTIVE), "groupes": list(a.get("memberOf") or [])})
        return comptes

