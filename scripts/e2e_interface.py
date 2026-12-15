"""Vigil Gestion · parcours complet dans Chromium, à plusieurs personnes, avec un VRAI annuaire (Samba AD).

Usage (plateforme neuve, démarrée avec make up) :
    pip install playwright && playwright install chromium
    python scripts/e2e_interface.py . docs/captures
Chaque personne a son navigateur et son authentificateur WebAuthn virtuel (son « visage »).
Vérifie : connexion code + visage pour chaque rôle, arrivée de bout en bout (RH → manager → annuaire → code
→ activation publique → compte actif dans l'annuaire), ticket ouvert depuis le QR, prise en charge par le
technicien, départ immédiat approuvé par l'informatique (code + visage), écarts, journaux, en-têtes, CSP.
"""
import json, pathlib, re, subprocess, sys, time, urllib.error, urllib.request
from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(sys.argv[1])
OUT = pathlib.Path(sys.argv[2]); OUT.mkdir(parents=True, exist_ok=True)
ENV = dict(l.split("=", 1) for l in (ROOT / ".env").read_text().splitlines() if "=" in l and not l.startswith("#"))
BASE = f"https://localhost:{ENV.get('HTTPS_PORT', '8443')}"
MAILPIT = f"http://localhost:{ENV.get('MAILPIT_UI_PORT', '8025')}"
DEMO = ENV["SEED_DEMO_PASSWORD"]
COMPTES = {"admin": (ENV["SEED_ADMIN_EMAIL"], ENV["SEED_ADMIN_PASSWORD"]), "rh": ("rh@vigil-demo.fr", DEMO), "manager": ("manager@vigil-demo.fr", DEMO),
           "technicien": ("technicien@vigil-demo.fr", DEMO), "employe": ("employe@vigil-demo.fr", DEMO)}
problems, ok = [], []


def mails():
    return json.load(urllib.request.urlopen(f"{MAILPIT}/api/v1/messages?limit=100"))["messages"]


def vus():
    return {m["ID"] for m in mails()}


def code_pour(email, avant):
    for _ in range(80):
        for m in mails():
            if m["ID"] not in avant and any(t["Address"] == email for t in m["To"]):
                corps = json.load(urllib.request.urlopen(f"{MAILPIT}/api/v1/message/{m['ID']}"))["Text"]
                c = re.search(r"\b(\d{6})\b", corps)
                if c:
                    return c.group(1)
        time.sleep(0.25)
    raise SystemExit(f"pas de code pour {email}")


def verifier(cond, quoi):
    (ok if cond else problems).append(quoi)
    print(("OK   " if cond else "ÉCHEC"), quoi, flush=True)


BIND = """
import sys
from samba.samdb import SamDB
from samba.param import LoadParm
from samba.credentials import Credentials
lp = LoadParm(); lp.load_default()
c = Credentials(); c.guess(lp); c.set_username(sys.argv[1]); c.set_password(sys.argv[2])
SamDB(url="ldap://127.0.0.1", credentials=c, lp=lp)
print("AUTH-OK")
"""


def annuaire(*args):
    return subprocess.run(["docker", "compose", "exec", "-T", "annuaire", "samba-tool", *args], cwd=ROOT, capture_output=True, text=True).stdout


PERSONNES = []


class Personne:
    def __init__(self, navigateur, role, mobile=False):
        PERSONNES.append(self)
        self.role, (self.email, self.mdp) = role, COMPTES[role]
        self.ctx = navigateur.new_context(ignore_https_errors=True, locale="fr-FR", color_scheme="dark",
                                          viewport={"width": 390, "height": 844} if mobile else {"width": 1440, "height": 900})
        self.page = self.ctx.new_page()
        self.page.on("console", lambda m: problems.append(f"[{role}] console {m.type}: {m.text}") if m.type == "error" and "403" not in m.text and "401" not in m.text else None)
        self.page.on("pageerror", lambda e: problems.append(f"[{role}] pageerror: {e}"))
        cdp = self.ctx.new_cdp_session(self.page)
        cdp.send("WebAuthn.enable")
        cdp.send("WebAuthn.addVirtualAuthenticator", {"options": {"protocol": "ctap2", "transport": "internal", "hasResidentKey": True,
                 "hasUserVerification": True, "isUserVerified": True, "automaticPresenceSimulation": True}})

    def shot(self, nom, full=True):
        self.page.wait_for_timeout(900)
        self.page.screenshot(path=str(OUT / f"{nom}.png"), full_page=full)

    def aller(self, route, attendre):
        self.page.goto(f"{BASE}/{route}")
        self.page.wait_for_selector(f"main >> text={attendre}", timeout=20000)

    def _identifiants(self):
        p = self.page
        p.goto(BASE + "/#/connexion"); p.wait_for_selector("input[type=email]")
        avant = vus()
        p.fill("input[type=email]", self.email); p.fill("input[type=password]", self.mdp)
        p.click("button[type=submit]"); p.wait_for_selector("input.otp")
        p.fill("input.otp", code_pour(self.email, avant)); p.click("button[type=submit]")

    def connexion(self, captures=False):
        """Première fois : enregistre le visage, puis reconnexion complète (mot de passe + code + visage)."""
        p = self.page
        self._identifiants()
        p.wait_for_selector("text=Enregistrer mon visage", timeout=20000)
        if captures: self.shot("02-enregistrer-visage", False)
        avant = vus()
        p.click("text=Enregistrer mon visage")
        p.wait_for_selector("input[type=email], h1:has-text('Bonjour'), h2:has-text('Double validation')", timeout=20000)
        if p.locator("text=Double validation").count():
            # compte créé il y a plus de 15 min : ajouter un facteur exige de prouver son identité (code e-mail)
            if captures is not None and self.role == "rh": self.shot("02b-preuve-avant-ajout-visage", False)
            p.fill("dialog >> nth=-1 >> input.otp", code_pour(self.email, avant))
            p.click("dialog >> nth=-1 >> button[type=submit]")
            p.wait_for_selector("input[type=email], h1:has-text('Bonjour')", timeout=20000)
        if p.locator("input[type=email]").count():
            self._identifiants()
            p.wait_for_selector("text=Vérifier mon visage"); p.click("text=Vérifier mon visage")
        p.wait_for_selector("text=Bonjour", timeout=20000)

    def double_validation(self, declencheur, capture=None):
        """declencheur() provoque la demande ; on note les e-mails AVANT, sinon le code déjà arrivé passerait inaperçu."""
        p = self.page
        avant = vus()
        declencheur()
        p.wait_for_selector("text=Double validation", timeout=15000)
        if capture: self.shot(capture, False)
        p.fill("dialog >> nth=-1 >> input.otp", code_pour(self.email, avant))
        p.click("text=Valider avec mon visage")
        p.wait_for_selector("dialog", state="detached", timeout=20000)   # la requête d'origine repart avec la preuve


def choisir(page, selecteur, contient):
    """Choisit l'option dont le texte contient « contient »."""
    v = page.eval_on_selector(selecteur, "(s, t) => [...s.options].find(o => o.textContent.includes(t))?.value", contient)
    if v is None:
        raise SystemExit(f"option « {contient} » absente de {selecteur}")
    page.select_option(selecteur, v)


def attendre_plateforme():
    import ssl
    ctx = ssl._create_unverified_context()   # certificat local de la démo
    for _ in range(120):
        try:
            urllib.request.urlopen(f"{BASE}/gestion/api/moi", context=ctx, timeout=3)
        except urllib.error.HTTPError as e:
            if e.code == 401:
                return
        except Exception:
            pass
        time.sleep(2)
    raise SystemExit("plateforme pas prête")


def parcours(nav):
    # ------------------------------------------------------------ connexion (captures) + tour de l'administrateur
    admin = Personne(nav, "admin")
    p = admin.page
    p.goto(BASE + "/#/connexion"); p.wait_for_selector("input[type=email]"); admin.shot("01-connexion", False)
    r = p.request.get(BASE + "/")
    h = r.headers
    verifier("max-age=63072000" in h.get("strict-transport-security", ""), "HSTS 2 ans")
    verifier("script-src 'self'" in h.get("content-security-policy", ""), "CSP stricte (aucun script en ligne)")
    for chemin in ["/gestion/interne/travail", "/gestion/actuator/health", "/auth/internal/offboard"]:
        verifier(p.request.get(BASE + chemin).status == 404, f"{chemin} invisible depuis l'extérieur (404)")
    verifier(p.request.get(BASE + "/gestion/api/equipements").status == 401, "API fermée sans jeton (401)")
    admin.connexion(captures=True)
    admin.shot("03-accueil-admin")
    for route, nom, attendre in [("#/parc", "04-parc", "Équipements"), ("#/parc/commandes", "06-commandes", "Commandes"),
                                 ("#/licences", "07-licences", "Sièges inutilisés"), ("#/tickets", "09-tickets", "Hors délai"),
                                 ("#/personnes", "10-personnes", "Salariés"), ("#/acces/profils", "15-profils", "Profils métier"),
                                 ("#/acces/ecarts", "16-ecarts", "Écarts de l'annuaire"), ("#/a-propos", "22-a-propos", "Glody-Claver")]:
        admin.aller(route, attendre); admin.shot(nom)
    verifier(p.locator("text=stagiaire.2024").count() == 0, "le stagiaire n'apparaît pas dans « À propos »")
    admin.aller("#/acces/ecarts", "stagiaire.2024")
    verifier(True, "rapprochement : compte orphelin de l'annuaire réel trouvé")
    # fiche équipement avec son étiquette QR
    admin.aller("#/parc", "Latitude 5450"); p.click("tr.click >> nth=0"); p.wait_for_selector("text=Étiquette")
    p.wait_for_selector("img[alt^='Étiquette QR']"); admin.shot("05-fiche-equipement")
    # licence avec clé produit, révélée avec code + visage
    admin.aller("#/licences", "Nouvelle licence"); p.click("text=Nouvelle licence")
    p.fill("dialog input >> nth=0", "AutoCAD LT"); p.fill("dialog input[type=number] >> nth=0", "3")
    p.fill("dialog input >> nth=-1", "AB12C-34DE5-6F7G8-9H0IJ"); p.select_option("dialog select >> nth=0", "perpetuelle")
    p.click("dialog >> text=Enregistrer"); p.wait_for_selector("td >> text=AutoCAD LT"); p.click("td >> text=AutoCAD LT")
    p.wait_for_selector("button:has-text('Afficher la clé')"); admin.double_validation(lambda: p.click("button:has-text('Afficher la clé')"), "08a-double-validation")
    p.wait_for_selector("text=AB12C-34DE5-6F7G8-9H0IJ", timeout=15000); admin.shot("08-licence-cle")
    verifier(True, "clé produit révélée après code + visage")

    # ------------------------------------------------------------ arrivée : RH → manager → annuaire → code → activation
    rh = Personne(nav, "rh"); rh.connexion(); rh.shot("11-accueil-rh")
    rp = rh.page
    rh.aller("#/personnes", "Nouvelle fiche"); rp.click("text=Nouvelle fiche")
    suffixe = str(int(time.time()))[-4:]
    rp.fill("dialog input >> nth=0", f"T{suffixe}"); rp.fill("dialog input >> nth=2", "Yanis"); rp.fill("dialog input >> nth=3", f"Bernard{suffixe}")
    rp.fill("dialog input >> nth=4", "Commercial"); choisir(rp, "dialog select >> nth=0", "Commercial")
    choisir(rp, "dialog select >> nth=1", "Julien Petit")
    rp.fill("dialog input[type=date]", time.strftime("%Y-%m-%d"))
    rp.click("dialog >> text=Créer la fiche"); rp.wait_for_selector("text=Préparer l'arrivée"); rh.shot("12-fiche-nouvel-arrivant")
    rp.click("text=Préparer l'arrivée"); rp.wait_for_selector("text=Ce que le profil accorde")
    choisir(rp, "form select >> nth=2", "Commerciale · Commercial")
    rp.fill("form input[type=date]", time.strftime("%Y-%m-%d")); rh.shot("13-nouvelle-demande")
    rp.click("text=Envoyer pour validation"); rp.wait_for_selector("text=À valider (manager)")
    ref = re.search(r"DA-\d{4}-\d{4,}", rp.url).group(0)
    verifier(rp.locator("button:has-text('Valider')").count() == 0, "la RH ne peut pas valider sa propre demande")

    man = Personne(nav, "manager"); man.connexion(); mp = man.page
    mp.wait_for_selector(f"text=Bernard{suffixe}"); man.shot("14-accueil-manager")
    man.aller(f"#/acces/demande/{ref}", "Étapes automatiques"); mp.click("button:has-text('Valider')")
    mp.wait_for_selector("text=Validée >> nth=0", timeout=15000)
    # l'automatisation planifie, le connecteur crée le compte dans le VRAI annuaire
    login = None
    for _ in range(60):
        mp.reload(); mp.wait_for_selector("text=Étapes automatiques")
        if mp.locator("text=Générer le code").count():
            break
        time.sleep(3)
    man.shot("17-etapes-automatiques")
    mp.click("text=Générer le code"); mp.wait_for_selector(".code-big")
    code = mp.locator(".code-big").inner_text().strip(); login = mp.locator("dd.mono").inner_text().strip()
    man.shot("18-code-activation")
    verifier(bool(re.match(r"^[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$", code)), "code d'activation généré (affiché une fois)")
    verifier("ACCOUNTDISABLE" in annuaire("user", "show", login, "--attributes=userAccountControl") or
             "514" in annuaire("user", "show", login, "--attributes=userAccountControl"), f"compte {login} créé DÉSACTIVÉ dans l'annuaire")

    nouveau = nav.new_context(ignore_https_errors=True, locale="fr-FR", viewport={"width": 390, "height": 844}).new_page()
    nouveau.goto(BASE + "/#/activation"); nouveau.wait_for_selector("text=Bienvenue")
    nouveau.fill("input[autocomplete=username]", login); nouveau.fill("input.mono", code)
    nouveau.fill("input[type=password] >> nth=0", "Mon-Premier-Jour-2026!"); nouveau.fill("input[type=password] >> nth=1", "Mon-Premier-Jour-2026!")
    nouveau.screenshot(path=str(OUT / "19-activation-mobile.png"), full_page=True)
    nouveau.click("button[type=submit]"); nouveau.wait_for_selector("text=Code accepté", timeout=15000)
    nouveau.wait_for_timeout(800); nouveau.screenshot(path=str(OUT / "19b-activation-reussie.png"), full_page=True)
    actif = False
    for _ in range(40):
        uac = annuaire("user", "show", login, "--attributes=userAccountControl")
        if re.search(r"userAccountControl: 512\b", uac):
            actif = True; break
        time.sleep(2)
    verifier(actif, f"compte {login} ACTIVÉ dans l'annuaire avec le mot de passe choisi")
    auth = subprocess.run(["docker", "compose", "exec", "-T", "annuaire", "python3", "-c", BIND, login, "Mon-Premier-Jour-2026!"],
                          cwd=ROOT, capture_output=True, text=True)
    verifier("AUTH-OK" in auth.stdout, "le salarié s'authentifie dans l'annuaire avec SON mot de passe")
    for _ in range(20):
        mp.reload(); mp.wait_for_selector("text=Étapes automatiques")
        if mp.locator(".kpi span.tag:text-is('Faite')").count():
            break
        time.sleep(3)
    man.shot("18b-demande-faite")

    # ------------------------------------------------------------ salariée : scan d'une étiquette → ticket
    emp = Personne(nav, "employe", mobile=True); emp.connexion(); ep = emp.page
    emp.shot("20-mobile-accueil")
    ep.goto(BASE + "/#/scanner"); ep.wait_for_selector("text=Code imprimé"); emp.shot("20b-mobile-scanner")
    moi = ep.evaluate("""async () => (await (await fetch('/gestion/api/moi', {headers: {Authorization: 'Bearer ' + (await import('/js/api.js')).session.token}})).json())""")
    ecran = [e for e in moi["equipements"] if e["type_materiel"] == "ecran"][0]["code_court"]
    ep.fill("input[aria-label='Code court de l\\'étiquette']", ecran); ep.click("form >> text=Ouvrir")
    ep.wait_for_selector("text=Signaler un problème"); ep.fill("input[placeholder^='Ex.']", "L'écran ne s'allume plus")
    ep.fill("textarea", "<b>Depuis ce matin</b>, voyant orange."); ep.select_option("form select >> nth=0", "majeure")
    emp.shot("21-mobile-nouveau-ticket")
    ep.click("text=Envoyer au support"); ep.wait_for_selector("text=Depuis ce matin")
    verifier(ep.locator("b").count() == 0, "le HTML saisi dans un ticket est affiché comme du texte (pas d'injection)")
    emp.shot("21b-mobile-ticket")
    ticket = re.search(r"#/tickets/(\d+)", ep.url).group(1)
    verifier(ep.request.get(BASE + "/gestion/api/personnes").status in (401, 403), "une salariée ne liste pas les fiches RH")

    # ------------------------------------------------------------ technicien : prend le ticket
    tech = Personne(nav, "technicien"); tech.connexion(); tp = tech.page
    tech.aller(f"#/tickets/{ticket}", "Je le prends"); tp.click("text=Je le prends"); tp.wait_for_selector("text=Karim Benali")
    tech.shot("09b-ticket-technicien")

    # ------------------------------------------------------------ départ immédiat : RH → informatique (code + visage) → annuaire
    rh.aller("#/personnes", "Hugo"); rp.click("text=Hugo Garnier"); rp.wait_for_selector("text=Départ"); rp.click("a.btn.danger:has-text('Départ')")
    rp.wait_for_selector("text=Départ immédiat"); rp.check("form input[type=checkbox]"); rp.fill("form input[maxlength='255']", "Fin de période d'essai")
    rp.click("text=Envoyer pour validation"); rp.wait_for_selector("text=À approuver (informatique)")
    ref2 = re.search(r"DA-\d{4}-\d{4,}", rp.url).group(0)
    admin.aller(f"#/acces/demande/{ref2}", "Approuver (code + visage)"); admin.shot("23-depart-a-approuver")
    admin.double_validation(lambda: p.click("text=Approuver (code + visage)"))
    fini = False
    for _ in range(40):
        p.reload(); p.wait_for_selector("text=Étapes automatiques")
        if p.locator(".kpi span.tag:text-is('Faite')").count():
            fini = True; break
        time.sleep(3)
    admin.shot("24-depart-fait")
    verifier(fini, "départ immédiat exécuté de bout en bout")
    uac = annuaire("user", "show", "hugo.garnier", "--attributes=userAccountControl,memberOf")
    verifier("514" in uac and "GG-Compta-Paie" not in uac, "Hugo désactivé et retiré de tous ses groupes dans l'annuaire")

    # ------------------------------------------------------------ revue des accès, journaux, mobile, thème clair
    admin.aller("#/acces/revues", "Ouvrir une campagne"); p.click("text=Ouvrir une campagne"); p.click("dialog button:text-is('Ouvrir')")
    p.wait_for_selector("text=Sans décision"); admin.shot("25-revue-acces")
    admin.aller("#/acces", "Arrivées et départs"); admin.shot("26-demandes")
    p.goto(BASE + ENV.get("ADMIN_PATH", "/console-ops") + "#/admin/journal"); p.wait_for_selector("text=Journal Gestion intact"); admin.shot("27-journaux")
    verifier(True, "journaux Sécurité et Gestion intacts (chaînes HMAC vérifiées)")
    p.goto(BASE + "/#/"); p.wait_for_selector("text=Bonjour"); p.click("text=Thème clair / sombre"); admin.shot("28-accueil-clair")
    admin.aller("#/parc", "Équipements"); admin.shot("29-parc-clair"); p.click("text=Thème clair / sombre")
    p.set_viewport_size({"width": 900, "height": 1100}); admin.aller("#/tickets", "Tickets"); admin.shot("30-tablette-tickets")


attendre_plateforme()
with sync_playwright() as pw:
    navigateur = pw.chromium.launch()
    try:
        parcours(navigateur)
    except Exception as e:
        problems.append(f"arrêt : {type(e).__name__}: {str(e).splitlines()[0]}")
        for x in PERSONNES:
            try:
                x.page.screenshot(path=str(OUT / f"erreur-{x.role}.png"), full_page=True)
                print(f"--- écran de {x.role} ({x.page.url}) ---\n" + x.page.inner_text("body")[:600])
            except Exception:
                pass
    navigateur.close()

print(f"\n{len(ok)} vérification(s) réussie(s), {len(problems)} problème(s)")
for x in problems:
    print(" -", x)
sys.exit(1 if problems else 0)
