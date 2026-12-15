"""Garde-fous du connecteur (sans annuaire)."""
import base64

import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey

from connecteur.annuaire import mot_de_passe_aleatoire
from connecteur.coffre import VaultError, VaultReader, VaultWriter
from connecteur.main import Connecteur
from connecteur.regles import Refus, verifier_groupe, verifier_login, verifier_ou

BASE = "OU=Vigil,DC=vigil,DC=local"


@pytest.mark.parametrize("dn", [
    "CN=Domain Admins,CN=Users,DC=vigil,DC=local",
    "CN=Domain Admins,OU=Groupes,OU=Vigil,DC=vigil,DC=local",        # même nommé dans l'OU confiée
    "cn=enterprise admins,ou=Groupes,ou=Vigil,dc=vigil,dc=local",
    "CN=Administrators,CN=Builtin,DC=vigil,DC=local",
    "CN=GG-Tous,OU=Groupes,DC=autre,DC=local",                        # hors OU confiée
    "CN=GG-Tous,OU=Groupes,OU=Vigil,DC=vigil,DC=local,DC=pirate",
    "CN=x)(member=*),OU=Vigil,DC=vigil,DC=local",                     # injection
])
def test_groupes_refuses(dn):
    with pytest.raises(Refus):
        verifier_groupe(dn, BASE)


def test_groupe_accepte():
    assert verifier_groupe("cn=GG-VPN,ou=Groupes,OU=Vigil,DC=vigil,DC=local", BASE) == "CN=GG-VPN,OU=Groupes,OU=Vigil,DC=vigil,DC=local"


@pytest.mark.parametrize("ou", ["OU=Domain Controllers,DC=vigil,DC=local", "CN=Users,DC=vigil,DC=local", "OU=Vigil,DC=autre,DC=local"])
def test_ou_hors_zone(ou):
    with pytest.raises(Refus):
        verifier_ou(ou, BASE)


@pytest.mark.parametrize("login", ["Admin", "a*", "x)(uid=*", "", "un.identifiant.beaucoup.trop.long", "../etc", None])
def test_logins_refuses(login):
    with pytest.raises(Refus):
        verifier_login(login)


def test_mot_de_passe_aleatoire_complexe_et_unique():
    a, b = mot_de_passe_aleatoire(), mot_de_passe_aleatoire()
    assert a != b and len(a) == 32
    assert any(c.isupper() for c in a) and any(c.islower() for c in a) and any(c.isdigit() for c in a) and any(not c.isalnum() for c in a)


def _cles():
    k = X25519PrivateKey.generate()
    priv = base64.b64encode(k.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())).decode()
    pub = base64.b64encode(k.public_key().public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
    return priv, pub


def test_scelle_lie_a_son_contexte():
    priv, pub = _cles()
    blob = VaultWriter(pub).seal({"password": "Ete-A-Lisbonne-2026"}, "etape:12:password")
    assert VaultReader(priv).open(blob, "etape:12:password")["password"] == "Ete-A-Lisbonne-2026"
    with pytest.raises(VaultError):
        VaultReader(priv).open(blob, "etape:13:password")
    with pytest.raises(VaultError):
        VaultReader(priv).open(blob[:-1] + bytes([blob[-1] ^ 1]), "etape:12:password")


class _AnnuaireFaux:
    def __init__(self):
        self.appels = []

    def connexion(self):
        return type("C", (), {"unbind": lambda self: None})()

    def creer_compte(self, c, p):
        self.appels.append(("creer", p["login"]))
        return "ok"

    def activer_compte(self, c, p, mdp):
        self.appels.append(("activer", p["login"], mdp))
        return "activé"

    def releve(self, c):
        return [{"login": "x", "actif": True, "groupes": []}]


class _HttpFaux:
    def __init__(self, travail):
        self.travail, self.posts = travail, []

    def get(self, chemin):
        return type("R", (), {"raise_for_status": lambda s: None, "json": lambda s: self.travail})()

    def post(self, chemin, json=None, content=None, headers=None):
        self.posts.append((chemin, json if json is not None else content))
        return type("R", (), {"raise_for_status": lambda s: None})()


def test_tour_complet_sans_secret_dans_les_comptes_rendus(monkeypatch):
    priv, pub = _cles()
    from connecteur.config import Config
    cfg = Config("http://g", "j" * 40, "ldaps://x", "svc", "p", "/ca", BASE, "vigil.local", priv, 10, 300)
    scelle = base64.b64encode(VaultWriter(pub).seal({"password": "Ete-A-Lisbonne-2026"}, "etape:7:password")).decode()
    http = _HttpFaux({"etapes": [
        {"id": 5, "action": "creer_compte", "parametres": {"login": "nora.haddad"}},
        {"id": 6, "action": "supprimer_tout", "parametres": {}},
        {"id": 7, "action": "activer_compte", "parametres": {"login": "nora.haddad"}, "mot_de_passe_scelle": scelle, "contexte": "etape:7:password"},
    ], "retraits": [], "releve_demande": True})
    ann = _AnnuaireFaux()
    bilan = Connecteur(cfg, annuaire=ann, http=http).tour()
    assert bilan == {"etapes": 3, "retraits": 0, "releve": True}
    assert ("activer", "nora.haddad", "Ete-A-Lisbonne-2026") in ann.appels
    rapports = {c: b for c, b in http.posts if c.startswith("/gestion/interne/etapes/")}
    assert rapports["/gestion/interne/etapes/6"]["ok"] is False          # action inconnue : refusée
    assert all("Lisbonne" not in str(b) for _, b in http.posts)          # le mot de passe ne repart jamais
