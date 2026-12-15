// Administration (adresse dédiée, réseau interne seulement) : comptes, rôles, sessions, journaux d'audit.
import { del, get, post, put, session } from "../api.js";
import { busy, card, confirmDialog, dialog, fmt, h, icon, note, table, tag, toast } from "../dom.js";
import { head } from "../commun.js";

const ROLES = [["employe", "Salarié"], ["manager", "Manager"], ["rh", "Ressources humaines"], ["technicien", "Technicien"],
  ["admin", "Administrateur (informatique)"], ["superadmin", "Super-administrateur"]];

export async function adminUsers(main) {
  const users = await get("/auth/admin/users");
  main.append(head("Utilisateurs et rôles", "Changer un rôle ou supprimer un compte demande votre code et votre visage."),
    note("Chaque droit est revérifié par le serveur à chaque requête : retirer un rôle prend effet immédiatement.", "", "face"),
    card(null, table([
      { label: "Compte", cell: (u) => h("span", { class: "strong" }, u.email) },
      { label: "Rôles", cell: (u) => h("div", { class: "row" }, u.roles.map((r) => tag(ROLES.find((x) => x[0] === r)?.[1] || r, r.includes("admin") ? "warn" : ""))) },
      { label: "Visage", cell: (u) => u.passkeys ? tag(`${u.passkeys} appareil(s)`, "ok") : tag("Aucun", "bad") },
      { label: "", cell: (u) => u.id === session.me.id ? h("span", { class: "faint small" }, "vous") : h("div", { class: "row" },
          session.can("roles:write") ? h("button", { class: "btn small", onclick: () => editRoles(u) }, "Rôles") : null,
          session.can("sessions:revoke") ? h("button", { class: "btn small", onclick: async () => { const r = await post(`/auth/admin/users/${u.id}/sessions/revoke`); toast(`${r.revoked} session(s) fermée(s).`, "ok"); } }, "Fermer ses sessions") : null,
          session.can("users:delete") ? h("button", { class: "btn small danger", onclick: async () => {
            if (!(await confirmDialog(`Supprimer ${u.email} ?`, "Le compte et toutes ses sessions sont supprimés. Code + visage demandés.", { ok: "Supprimer", danger: true }))) return;
            try { await del(`/auth/admin/users/${u.id}`, { stepup: u.id, why: `supprimer ${u.email}` }); location.reload(); } catch (e) { toast(e.message, "bad"); }
          } }, "Supprimer") : null) },
    ], users), null, "flush"));
}

async function editRoles(u) {
  const boxes = ROLES.map(([r, l]) => [h("input", { type: "checkbox", value: r, checked: u.roles.includes(r) }), l]);
  const ok = await dialog((close) => [h("h2", {}, `Rôles de ${u.email}`),
    h("div", { class: "stack" }, boxes.map(([c, l]) => h("label", { class: "check" }, c, l))),
    note("Administrateur et super-administrateur : connexion avec le visage obligatoire.", "", "face"),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (e) => {
        try { await busy(e.currentTarget, put(`/auth/admin/users/${u.id}/roles`, { roles: boxes.filter(([c]) => c.checked).map(([c]) => c.value) }, { stepup: u.id, why: `changer les rôles de ${u.email}` })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, icon("face", 16), "Enregistrer (code + visage)"))]);
  if (ok) location.reload();
}

export async function adminAudit(main) {
  const sec = session.can("audit:read"), ges = session.can("gestion:audit");
  const [a, g, va, vg] = await Promise.all([sec ? get("/auth/admin/audit?limit=200") : [], ges ? get("/gestion/api/journal?limite=300").catch(() => []) : [],
    sec ? get("/auth/admin/audit/verify") : null, ges ? get("/gestion/api/journal/verifier").catch(() => null) : null]);
  const rows = [...a.map((x) => ({ ...x, module: "sécurité" })),
    ...g.map((x) => ({ ts: x.horodatage.replace(" ", "T") + "Z", module: "gestion", action: x.action, actor: x.acteur, outcome: "success",
      cible: `${x.entite}${x.id_cible ? ` ${x.id_cible}` : ""}`, ip: x.ip || "", user_agent: x.appareil || "" }))].sort((x, y) => (x.ts < y.ts ? 1 : -1));
  const chain = (v, label, n, k) => v ? (v.intact ? note(`Journal ${label} intact : ${v[n]} entrées vérifiées (chaîne HMAC).`, "ok", "check")
    : note(`Journal ${label} ALTÉRÉ à l'entrée ${v[k]} : la chaîne est rompue.`, "bad")) : null;
  main.append(head("Journaux d'audit", "Chaque connexion, validation et modification, avec l'adresse IP et l'appareil. En ajout seul : personne ne peut les modifier."),
    h("div", { class: "grid g2" }, chain(va, "Sécurité", "checked", "broken_at"), chain(vg, "Gestion", "entrees", "rupture_a")),
    card(null, table([
      { label: "Quand", cell: (e) => h("span", { class: "nowrap" }, fmt.date(e.ts)) },
      { label: "Module", cell: (e) => tag(e.module), cls: "hide-m" },
      { label: "Action", cell: (e) => h("div", {}, h("span", { class: "mono small" }, e.action), e.cible ? h("div", { class: "faint small" }, e.cible) : null) },
      { label: "Qui", cell: (e) => e.actor || "—" },
      { label: "Résultat", cell: (e) => e.outcome === "success" ? tag("OK", "ok") : tag(e.outcome, e.outcome === "refused" ? "warn" : "bad") },
      { label: "IP · appareil", cell: (e) => h("div", {}, h("div", { class: "mono small" }, e.ip), h("div", { class: "faint small" }, (e.user_agent || "").slice(0, 48))), cls: "hide-m" },
    ], rows.slice(0, 400)), null, "flush"));
}
