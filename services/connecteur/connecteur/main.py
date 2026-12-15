"""Boucle du connecteur : il TIRE le travail de Vigil Gestion (l'application n'ouvre aucune connexion vers
l'annuaire et ne connaît aucun de ses identifiants), l'exécute dans l'annuaire, rend compte."""
import base64
import json
import logging
import time

import httpx

from .annuaire import Annuaire
from .coffre import VaultError, VaultReader
from .config import Config
from .regles import Refus

LOG = logging.getLogger("connecteur")
ACTIONS = {"creer_compte", "ajouter_groupes", "retirer_groupes", "desactiver_compte", "changer_mot_de_passe", "activer_compte"}


class Connecteur:
    def __init__(self, cfg: Config, annuaire: Annuaire | None = None, http: httpx.Client | None = None):
        self.cfg = cfg
        self.annuaire = annuaire or Annuaire(cfg.ldap_url, cfg.ldap_bind, cfg.ldap_mot_de_passe, cfg.ldap_ca, cfg.base_ou, cfg.domaine_upn)
        self.coffre = VaultReader(cfg.cle_privee_b64)
        self.http = http or httpx.Client(base_url=cfg.gestion_url, timeout=15, headers={"Authorization": f"Bearer {cfg.jeton}"})
        self.dernier_releve = 0.0

    def rapporter(self, chemin: str, ok: bool, resultat: str) -> None:
        r = self.http.post(chemin, json={"ok": ok, "resultat": resultat[:500]})
        r.raise_for_status()

    def executer(self, c, etape: dict) -> tuple[bool, str]:
        action, p = etape["action"], etape.get("parametres") or {}
        if action not in ACTIONS:
            return False, f"Action inconnue : {action}"
        try:
            if action == "activer_compte":
                blob = base64.b64decode(etape["mot_de_passe_scelle"])
                secret = self.coffre.open(blob, etape["contexte"])
                try:
                    return True, self.annuaire.activer_compte(c, p, secret["password"])
                finally:
                    secret.clear()
            return True, getattr(self.annuaire, action)(c, p)
        except Refus as e:
            LOG.warning("Étape %s refusée : %s", etape["id"], e)
            return False, f"Refusé par le connecteur : {e}"
        except VaultError as e:
            return False, str(e)
        except Exception as e:    # noqa: BLE001 — rapporté à Vigil Gestion (3 tentatives), sans secret
            LOG.warning("Étape %s en échec : %s", etape["id"], type(e).__name__)
            return False, f"Échec : {e}"[:300]

    def tour(self) -> dict:
        r = self.http.get("/gestion/interne/travail")
        r.raise_for_status()
        travail = r.json()
        bilan = {"etapes": 0, "retraits": 0, "releve": False}
        a_faire = travail.get("etapes") or []
        retraits = travail.get("retraits") or []
        maintenant = time.monotonic()
        releve = travail.get("releve_demande") or maintenant - self.dernier_releve >= self.cfg.releve_toutes
        if not a_faire and not retraits and not releve:
            return bilan
        c = self.annuaire.connexion()
        try:
            for e in a_faire:
                ok, res = self.executer(c, e)
                self.rapporter(f"/gestion/interne/etapes/{e['id']}", ok, res)
                LOG.info("Étape %s (%s) : %s", e["id"], e["action"], "faite" if ok else "échec")
                bilan["etapes"] += 1
            for x in retraits:
                try:
                    res = self.annuaire.retirer_membre(c, x["login"], x["groupe"])
                    self.rapporter(f"/gestion/interne/retraits/{x['id']}", True, res)
                except Exception as e:   # noqa: BLE001
                    self.rapporter(f"/gestion/interne/retraits/{x['id']}", False, f"Échec : {e}"[:300])
                bilan["retraits"] += 1
            if releve:
                comptes = self.annuaire.releve(c)
                self.http.post("/gestion/interne/releve", content=json.dumps({"comptes": comptes}),
                               headers={"Content-Type": "application/json"}).raise_for_status()
                self.dernier_releve = maintenant
                bilan["releve"] = True
                LOG.info("Relevé de l'annuaire envoyé : %d compte(s)", len(comptes))
        finally:
            c.unbind()
        return bilan


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    cfg = Config.depuis_env()
    con = Connecteur(cfg)
    LOG.info("Connecteur démarré : %s, OU confiée %s", cfg.ldap_url, cfg.base_ou)
    attente = cfg.intervalle
    while True:
        try:
            bilan = con.tour()
            attente = cfg.intervalle if bilan["etapes"] or bilan["retraits"] else cfg.intervalle
        except Exception as e:  # noqa: BLE001 — on réessaie plus tard, sans s'arrêter
            LOG.warning("Tour interrompu : %s", type(e).__name__)
            attente = min(attente * 2, 120)
        time.sleep(attente)


if __name__ == "__main__":
    main()
