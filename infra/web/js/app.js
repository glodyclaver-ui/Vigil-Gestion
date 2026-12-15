// Vigil Gestion · application d'une seule page, routes dans l'ancre (#/…).
// L'interface n'affiche que ce que les droits permettent, mais c'est le SERVEUR qui décide :
// chaque requête est revérifiée (jeton + droits relus auprès de Vigil Sécurité).
import { loadMe, logout, refresh, session } from "./api.js";
import { clear, h, icon } from "./dom.js";
import { authPage } from "./pages/auth.js";
import { accueil } from "./pages/accueil.js";
import { parcListe, parcFiche, parcNouveau, parcCommandes } from "./pages/parc.js";
import { licencesListe, licenceFiche } from "./pages/licences.js";
import { ticketsListe, ticketFiche, ticketNouveau } from "./pages/tickets.js";
import { personnesListe, personneFiche } from "./pages/personnes.js";
import { demandesListe, demandeFiche, demandeNouvelle, profilsPage, ecartsPage } from "./pages/acces.js";
import { revuesListe, revueFiche } from "./pages/revue.js";
import { scanPage } from "./pages/scan.js";
import { activationPage } from "./pages/activation.js";
import { accountPage } from "./pages/compte.js";
import { adminUsers, adminAudit } from "./pages/admin.js";
import { aboutPage } from "./pages/apropos.js";

export const ADMIN_MODE = location.pathname !== "/" && location.pathname !== "/index.html";

const ROUTES = [
  [/^\/$/, accueil, "accueil"],
  [/^\/parc$/, parcListe, "parc"],
  [/^\/parc\/nouveau$/, parcNouveau, "parc"],
  [/^\/parc\/commandes$/, parcCommandes, "commandes"],
  [/^\/parc\/equipement\/(EQ-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4})$/, parcFiche, "parc"],
  [/^\/licences$/, licencesListe, "licences"],
  [/^\/licences\/(\d+)$/, licenceFiche, "licences"],
  [/^\/tickets$/, ticketsListe, "tickets"],
  [/^\/tickets\/nouveau$/, ticketNouveau, "tickets"],
  [/^\/tickets\/(\d+)$/, ticketFiche, "tickets"],
  [/^\/personnes$/, personnesListe, "personnes"],
  [/^\/personnes\/([0-9a-f-]{36})$/, personneFiche, "personnes"],
  [/^\/acces$/, demandesListe, "demandes"],
  [/^\/acces\/nouvelle$/, demandeNouvelle, "demandes"],
  [/^\/acces\/demande\/(DA-\d{4}-\d{4,})$/, demandeFiche, "demandes"],
  [/^\/acces\/profils$/, profilsPage, "profils"],
  [/^\/acces\/ecarts$/, ecartsPage, "ecarts"],
  [/^\/acces\/revues$/, revuesListe, "revues"],
  [/^\/acces\/revue\/(\d+)$/, revueFiche, "revues"],
  [/^\/q\/([0-9a-f-]{36})$/, scanPage, "scan"],
  [/^\/scanner$/, scanPage, "scan"],
  [/^\/compte$/, accountPage, "compte"],
  [/^\/admin\/utilisateurs$/, adminUsers, "admin-users"],
  [/^\/admin\/journal$/, adminAudit, "admin-audit"],
  [/^\/a-propos$/, aboutPage, "apropos"],
];

const NAV = [
  [null, [["accueil", "#/", "grid", "Accueil"], ["scan", "#/scanner", "qr", "Scanner une étiquette"]]],
  ["Parc", [["parc", "#/parc", "box", "Équipements", "parc:read"], ["commandes", "#/parc/commandes", "cart", "Commandes", "parc:read"],
            ["licences", "#/licences", "key", "Licences", "lic:read"]]],
  ["Support", [["tickets", "#/tickets", "ticket", "Tickets", ["tickets:read", "tickets:open"]]]],
  ["Personnes et accès", [["personnes", "#/personnes", "badge", "Salariés", "personnes:read"],
            ["demandes", "#/acces", "swap", "Arrivées et départs", ["acces:read", "acces:request", "acces:validate"]],
            ["profils", "#/acces/profils", "layers", "Profils et groupes", ["acces:read", "profils:write"]],
            ["ecarts", "#/acces/ecarts", "diffs", "Écarts de l'annuaire", "acces:read"],
            ["revues", "#/acces/revues", "review", "Revue des accès", ["revue:decide", "revue:manage"]]]],
  ["Sécurité", [["compte", "#/compte", "face", "Mon compte et mon visage"]]],
];
const ADMIN_NAV = ["Administration", [["admin-users", "#/admin/utilisateurs", "face", "Utilisateurs et rôles", "users:read"],
                                      ["admin-audit", "#/admin/journal", "list", "Journaux d'audit", ["audit:read", "gestion:audit"]]]];
const TABS = [["accueil", "#/", "grid", "Accueil"], ["parc", "#/parc", "box", "Parc", "parc:read"], ["tickets", "#/tickets", "ticket", "Tickets"],
              ["scan", "#/scanner", "qr", "Scanner"], ["compte", "#/compte", "face", "Compte"]];

export const peut = (perm) => !perm || (Array.isArray(perm) ? perm.some((p) => session.can(p)) : session.can(perm));

// ---------------------------------------------------------------- thème
const THEME_KEY = "vigil-theme";       // préférence d'affichage seulement (aucune donnée sensible)
function readTheme() { try { return localStorage.getItem(THEME_KEY); } catch { return null; } }
export function applyTheme(t) {
  document.documentElement.dataset.theme = t || (matchMedia("(prefers-color-scheme: light)").matches ? "clair" : "sombre");
}
function toggleTheme() {
  const next = document.documentElement.dataset.theme === "clair" ? "sombre" : "clair";
  try { localStorage.setItem(THEME_KEY, next); } catch { /* navigation privée */ }
  applyTheme(next);
}

// ---------------------------------------------------------------- squelette
function shell(active) {
  const groups = [...NAV, ...(ADMIN_MODE ? [ADMIN_NAV] : [])];
  const me = session.me;
  const navEl = h("nav", { class: "side", "aria-label": "Menu principal" },
    h("a", { class: "brand", href: "#/" }, h("span", { class: "logo" }, icon("face", 22)), h("span", {}, "Vigil Gestion")),
    groups.map(([title, items]) => {
      const vis = items.filter((i) => peut(i[4]));
      if (!vis.length) return null;
      return [title ? h("div", { class: "nav-group" }, title) : null,
        vis.map(([key, href, ic, label]) => h("a", { class: "nav", href, "aria-current": key === active ? "page" : null, title: label },
          icon(ic, 18), h("span", { class: "lbl" }, label)))];
    }),
    h("div", { class: "side-foot" },
      h("a", { class: "nav", href: "#/a-propos", "aria-current": active === "apropos" ? "page" : null, title: "À propos" }, icon("chip", 18), h("span", { class: "lbl" }, "À propos")),
      h("button", { class: "nav btn ghost", type: "button", onclick: toggleTheme, title: "Thème clair ou sombre" }, icon("theme", 18), h("span", { class: "lbl" }, "Thème clair / sombre")),
      h("div", { class: "whoami" }, icon("face", 18), h("span", { class: "who" }, me?.email || "")),
      h("button", { class: "nav btn ghost", type: "button", onclick: logout, title: "Se déconnecter" }, icon("door", 18), h("span", { class: "lbl" }, "Se déconnecter"))));
  const main = h("main", { class: "main", id: "main", tabindex: -1 });
  main.append = (...kids) => Element.prototype.append.apply(main, kids.flat(Infinity).filter((k) => k !== null && k !== undefined && k !== false));
  const tabs = h("nav", { class: "tabbar", "aria-label": "Navigation" },
    TABS.filter((t) => peut(t[4])).map(([key, href, ic, label]) => h("a", { href, "aria-current": key === active ? "page" : null }, icon(ic, 22), label)));
  return { root: h("div", { class: "app" }, navEl, main, tabs), main };
}

let cleanup = null;
async function render() {
  if (cleanup) { try { cleanup(); } catch { /* page déjà quittée */ } cleanup = null; }
  const path = (location.hash.replace(/^#/, "") || "/").split("?")[0];
  const root = document.getElementById("app");
  if (path === "/connexion" || path === "/inscription") {
    cleanup = await authPage(root, path === "/inscription" ? "register" : "login");
    return;
  }
  if (path === "/activation") {           // premier jour : pas encore de compte, page publique
    cleanup = await activationPage(root);
    return;
  }
  if (!session.token && !(await refresh())) {
    if (path.startsWith("/q/")) { try { sessionStorage.setItem("vigil-apres", path); } catch { /* privé */ } }
    location.hash = "#/connexion"; return;
  }
  if (!session.me) {
    try { await loadMe(); } catch { location.hash = "#/connexion"; return; }
  }
  if (session.me.must_enroll_passkey || session.me.amr.includes("recovery") ||
      ((session.me.roles.includes("admin") || session.me.roles.includes("superadmin")) && !session.me.amr.includes("webauthn"))) {
    cleanup = await authPage(root, "enroll");
    return;
  }
  let apres = null;
  try { apres = sessionStorage.getItem("vigil-apres"); sessionStorage.removeItem("vigil-apres"); } catch { /* privé */ }
  if (apres && /^\/q\/[0-9a-f-]{36}$/.test(apres) && path === "/") { location.hash = "#" + apres; return; }
  const hit = ROUTES.map(([rx, fn, key]) => [path.match(rx), fn, key]).find(([m]) => m);
  const [m, page, key] = hit || [null, null, null];
  const { root: shellEl, main } = shell(key);
  clear(root, shellEl);
  if (!page) { main.append(h("h1", {}, "Page introuvable")); return; }
  if (key?.startsWith("admin") && !ADMIN_MODE) {
    main.append(h("h1", {}, "Administration"), h("p", { class: "muted" }, "L'espace d'administration s'ouvre uniquement par son adresse dédiée, depuis le réseau de l'entreprise."));
    return;
  }
  try {
    cleanup = await page(main, ...m.slice(1));
  } catch (e) {
    main.append(h("div", { class: "note bad", role: "alert" }, e.message || "Erreur."));
  }
  main.focus({ preventScroll: true });
}

export function go(hash) { if (location.hash === hash) render(); else location.hash = hash; }
export const params = () => new URLSearchParams((location.hash.split("?")[1]) || "");

applyTheme(readTheme());
window.addEventListener("hashchange", render);
render();
