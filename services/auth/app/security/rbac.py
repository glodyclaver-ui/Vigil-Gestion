"""Rôles et permissions, selon les modules installés (variable VIGIL_MODULES).

- Vigil (plateforme) : securite, reseau, sauvegardes
- Vigil Gestion      : securite, gestion
- Vigil Suite        : securite, reseau, sauvegardes, gestion

Les permissions sont relues en base à CHAQUE requête : retirer un rôle prend effet
immédiatement, sans attendre l'expiration du jeton. Le front-end ne décide jamais.
"""
import os

_MODULES = {m.strip() for m in os.environ.get("VIGIL_MODULES", "securite,reseau,sauvegardes").split(",") if m.strip()}

_PERMS = {
    "securite": {"users:read", "users:write", "users:delete", "roles:write", "sessions:revoke", "audit:read", "policy:write"},
    "reseau": {"net:read", "net:alerts:ack", "net:config"},
    "sauvegardes": {"bak:read", "bak:run", "bak:approve", "bak:restore", "bak:download"},
    "gestion": {
        "moi:read", "tickets:open",                                             # tout salarié
        "parc:read", "parc:write", "parc:dispose",                              # matériel
        "lic:read", "lic:write", "lic:reveal",                                  # licences
        "tickets:read", "tickets:work",                                         # support
        "personnes:read", "personnes:write",                                    # fiches RH
        "acces:request", "acces:validate", "acces:approve", "acces:read",       # arrivées / départs
        "profils:write", "profils:validate", "revue:decide", "revue:manage", "gestion:audit",
    },
}
PERMISSIONS = set().union(*(_PERMS[m] for m in _MODULES | {"securite"} if m in _PERMS))

# Actions critiques : exigent en plus un jeton de double validation (code + visage) lié à l'action.
CRITICAL = {"users:delete", "roles:write", "policy:write", "bak:restore", "bak:download", "net:config",
            "parc:dispose", "lic:reveal", "acces:approve", "profils:validate"} & PERMISSIONS

_EMPLOYE = {"moi:read", "tickets:open"}
_ROLES: dict[str, tuple[str, set[str]]] = {
    "lecteur": ("Consultation", {"net:read", "bak:read"}),
    "technicien": ("Technicien", {"net:read", "net:alerts:ack", "bak:read", "bak:run",
                                  "parc:read", "parc:write", "lic:read", "tickets:read", "tickets:work", "personnes:read"} | _EMPLOYE),
    "employe": ("Salarié", set(_EMPLOYE)),
    "manager": ("Manager", {"acces:validate", "revue:decide", "personnes:read"} | _EMPLOYE),
    "rh": ("Ressources humaines", {"personnes:read", "personnes:write", "acces:request", "acces:read"} | _EMPLOYE),
    "admin": ("Administrateur", {"users:read", "users:write", "sessions:revoke", "audit:read",
                                 "net:read", "net:alerts:ack", "net:config", "bak:read", "bak:run", "bak:approve",
                                 "bak:restore", "bak:download",
                                 "parc:read", "parc:write", "parc:dispose", "lic:read", "lic:write", "lic:reveal",
                                 "tickets:read", "tickets:work", "personnes:read", "acces:read", "acces:approve",
                                 "profils:write", "profils:validate", "revue:manage", "gestion:audit"} | _EMPLOYE),
    "superadmin": ("Super-administrateur", set(PERMISSIONS)),
}
_ROLES_PAR_MODULE = {"lecteur": {"reseau", "sauvegardes"}, "employe": {"gestion"}, "manager": {"gestion"}, "rh": {"gestion"}}

DEFAULT_ROLES: dict[str, tuple[str, set[str]]] = {
    name: (desc, perms & PERMISSIONS) for name, (desc, perms) in _ROLES.items()
    if name not in _ROLES_PAR_MODULE or _ROLES_PAR_MODULE[name] & _MODULES
}

# Rôle donné à un compte qui s'inscrit lui-même.
DEFAULT_ROLE = "employe" if "gestion" in _MODULES else "lecteur"

# Rôles dont la connexion exige code ET passkey (visage), quel que soit le premier facteur.
STRONG_AUTH_ROLES = {"admin", "superadmin"}
