"""Garde-fous du connecteur : il n'agit QUE dans l'OU confiée et ne touche JAMAIS aux groupes à privilèges.

Troisième verrou après l'application (liste codée en dur) et la base (déclencheurs) ; le quatrième est
l'annuaire lui-même : le compte de service n'a de droits que sur l'OU déléguée.
"""
import re

GROUPES_INTERDITS = frozenset({
    "domain admins", "enterprise admins", "schema admins", "administrators", "account operators", "backup operators",
    "server operators", "print operators", "dnsadmins", "group policy creator owners", "cert publishers", "key admins",
    "enterprise key admins", "domain controllers", "read-only domain controllers", "enterprise read-only domain controllers",
})
LOGIN = re.compile(r"^[a-z0-9][a-z0-9._-]{0,19}$")
_RDN = re.compile(r"^(CN|OU|DC)=[^,=+<>#;\\\"]+$", re.IGNORECASE)


class Refus(Exception):
    """Action refusée par les garde-fous (jamais réessayée)."""


def normaliser_dn(dn: str) -> str:
    parts = [p.strip() for p in (dn or "").split(",")]
    if not parts or not all(_RDN.match(p) for p in parts):
        raise Refus(f"DN invalide : {dn!r}")
    return ",".join(p.split("=", 1)[0].upper() + "=" + p.split("=", 1)[1] for p in parts)


def dans_ou(dn: str, base_ou: str) -> bool:
    d = normaliser_dn(dn).lower()
    b = normaliser_dn(base_ou).lower()
    return d.endswith("," + b)


def verifier_groupe(dn: str, base_ou: str) -> str:
    d = normaliser_dn(dn)
    cn = d.split(",", 1)[0].split("=", 1)[1].strip().lower()
    if cn in GROUPES_INTERDITS or ",cn=builtin," in d.lower():
        raise Refus(f"Groupe à privilèges refusé : {cn}")
    if not dans_ou(d, base_ou):
        raise Refus(f"Groupe hors de l'OU confiée : {d}")
    return d


def verifier_ou(dn: str, base_ou: str) -> str:
    d = normaliser_dn(dn)
    if not d.upper().startswith("OU=") or not (dans_ou(d, base_ou) or d.lower() == normaliser_dn(base_ou).lower()):
        raise Refus(f"OU hors de la zone confiée : {d}")
    return d


def verifier_login(login: str) -> str:
    if not isinstance(login, str) or not LOGIN.match(login):
        raise Refus(f"Identifiant invalide : {login!r}")
    return login
