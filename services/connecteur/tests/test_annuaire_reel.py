"""Contre un VRAI annuaire (Samba AD de démonstration). Lancé seulement si LDAP_TEST_URL est défini :
    LDAP_TEST_URL=ldaps://dc1.vigil.local:636 LDAP_TEST_CA=/chemin/annuaire-ca.pem LDAP_TEST_PASSWORD=... pytest
"""
import os
import uuid

import pytest
from ldap3 import MODIFY_ADD

from connecteur.annuaire import Annuaire
from connecteur.regles import Refus

URL = os.environ.get("LDAP_TEST_URL")
pytestmark = pytest.mark.skipif(not URL, reason="pas d'annuaire de test")
BASE = "OU=Vigil,DC=vigil,DC=local"
GROUPES = "OU=Groupes," + BASE


@pytest.fixture
def ann():
    return Annuaire(URL, "svc-vigil@vigil.local", os.environ["LDAP_TEST_PASSWORD"], os.environ["LDAP_TEST_CA"], BASE, "vigil.local")


def test_cycle_complet_et_delegation_limitee(ann):
    login = "t." + uuid.uuid4().hex[:8]
    c = ann.connexion()
    p = {"login": login, "prenom": "Test", "nom": login[2:], "mail": f"{login}@vigil.local", "matricule": "T1", "poste": "Testeur",
         "service": "Commercial", "ou": "OU=Commercial,OU=Employes," + BASE}
    assert "créé" in ann.creer_compte(c, p)
    assert "déjà" in ann.creer_compte(c, p)                                  # idempotent
    u = ann.trouver(c, login)
    assert u["uac"] & 2                                                      # créé désactivé
    ann.ajouter_groupes(c, {"login": login, "groupes": [f"CN=GG-Tous,{GROUPES}", f"CN=GG-VPN,{GROUPES}"]})
    ann.ajouter_groupes(c, {"login": login, "groupes": [f"CN=GG-Tous,{GROUPES}"]})   # rejouer : sans erreur
    assert len(ann.trouver(c, login)["groupes"]) == 2
    with pytest.raises(RuntimeError):
        ann.activer_compte(c, {"login": login}, "court")                    # politique du domaine
    assert "activé" in ann.activer_compte(c, {"login": login}, "Ete-A-Lisbonne-2026!")
    assert not ann.trouver(c, login)["uac"] & 2
    # changement de service : déplacement d'OU
    ann.ajouter_groupes(c, {"login": login, "groupes": [], "ou": "OU=Comptabilite,OU=Employes," + BASE, "service": "Comptabilité"})
    assert ",OU=Comptabilite," in ann.trouver(c, login)["dn"]
    # départ
    ann.desactiver_compte(c, {"login": login})
    ann.changer_mot_de_passe(c, {"login": login})
    ann.retirer_groupes(c, {"login": login, "groupes": [f"CN=GG-Tous,{GROUPES}", f"CN=GG-VPN,{GROUPES}", "CN=Domain Admins,CN=Users,DC=vigil,DC=local"]})
    u = ann.trouver(c, login)
    assert u["uac"] & 2 and u["groupes"] == []
    # garde-fou du connecteur
    with pytest.raises(Refus):
        ann.ajouter_groupes(c, {"login": login, "groupes": ["CN=Domain Admins,CN=Users,DC=vigil,DC=local"]})
    # et même en contournant le connecteur, l'annuaire refuse au compte délégué (hors de son OU)
    c.modify("CN=Domain Admins,CN=Users,DC=vigil,DC=local", {"member": [(MODIFY_ADD, [u["dn"]])]})
    assert c.result["result"] != 0
    c.unbind()


def test_releve_voit_les_anomalies(ann):
    c = ann.connexion()
    comptes = {x["login"]: x for x in ann.releve(c)}
    assert "stagiaire.2024" in comptes and comptes["stagiaire.2024"]["actif"]
    assert any("GG-Compta-Paie" in g for g in comptes["hugo.garnier"]["groupes"])
    c.unbind()
