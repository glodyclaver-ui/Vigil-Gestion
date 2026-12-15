"""Configuration lue uniquement dans l'environnement (.env via docker compose). Aucun secret par défaut."""
import os
from dataclasses import dataclass


def _obligatoire(nom: str) -> str:
    v = os.environ.get(nom, "")
    if not v:
        raise SystemExit(f"Variable {nom} manquante : le connecteur refuse de démarrer.")
    return v


@dataclass(frozen=True)
class Config:
    gestion_url: str
    jeton: str
    ldap_url: str
    ldap_bind: str
    ldap_mot_de_passe: str
    ldap_ca: str
    base_ou: str
    domaine_upn: str
    cle_privee_b64: str
    intervalle: int = 10
    releve_toutes: int = 300

    @staticmethod
    def depuis_env() -> "Config":
        return Config(
            gestion_url=os.environ.get("GESTION_URL", "http://gestion:8080").rstrip("/"),
            jeton=_obligatoire("CONNECTOR_TOKEN"),
            ldap_url=_obligatoire("LDAP_URL"),
            ldap_bind=_obligatoire("LDAP_BIND_USER"),
            ldap_mot_de_passe=_obligatoire("LDAP_BIND_PASSWORD"),
            ldap_ca=_obligatoire("LDAP_CA_FILE"),
            base_ou=_obligatoire("LDAP_BASE_OU"),
            domaine_upn=os.environ.get("LDAP_UPN_SUFFIX", "vigil.local"),
            cle_privee_b64=_obligatoire("CONNECTOR_PRIVATE_KEY_PEM_B64"),
            intervalle=int(os.environ.get("CONNECTOR_INTERVAL", "10")),
            releve_toutes=int(os.environ.get("CONNECTOR_RELEVE_SECONDS", "300")),
        )
