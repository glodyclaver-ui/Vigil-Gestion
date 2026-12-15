// Revue des accès : chaque manager confirme ou retire les groupes de son équipe ; le connecteur applique les retraits.
import { get, post, session } from "../api.js";
import { busy, card, dialog, field, h, icon, kpi, note, table, tag, toast } from "../dom.js";
import { crumbs, head, jour, quand } from "../commun.js";

export async function revuesListe(main) {
  const rows = await get("/gestion/api/revues");
  main.append(head("Revue des accès", "Une fois par trimestre, chaque manager confirme que les accès de son équipe sont toujours justifiés.",
      session.can("revue:manage") ? h("button", { class: "btn primary", onclick: ouvrir }, icon("new", 16), "Ouvrir une campagne") : null),
    card(null, table([
      { label: "Campagne", cell: (r) => h("span", { class: "strong" }, r.libelle) },
      { label: "Échéance", cell: (r) => jour(r.echeance), cls: "nowrap" },
      { label: "Avancement", cell: (r) => `${r.lignes - (r.a_faire || 0)} / ${r.lignes}` , cls: "num" },
      { label: "Retraits", cell: (r) => `${r.retraits || 0} (${r.appliques || 0} appliqué(s))`, cls: "hide-m" },
      { label: "État", cell: (r) => r.cloturee_le ? tag("Close", "") : tag("Ouverte", "info") },
    ], rows, { onRow: (r) => (location.hash = `#/acces/revue/${r.id}`), empty: "Aucune campagne." }), null, "flush"));
}

async function ouvrir() {
  const lib = h("input", { required: true, maxlength: 80, value: `Revue T${Math.floor(new Date().getMonth() / 3) + 1} ${new Date().getFullYear()}` });
  const ech = h("input", { type: "date", value: new Date(Date.now() + 15 * 864e5).toISOString().slice(0, 10) });
  const ok = await dialog((close) => [h("h2", {}, "Ouvrir une campagne"), h("div", { class: "form" }, field("Libellé", lib), field("Échéance", ech)),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { const r = await busy(ev.currentTarget, post("/gestion/api/revues", { libelle: lib.value, echeance: ech.value })); close(r); } catch (err) { toast(err.message, "bad"); }
      } }, "Ouvrir"))]);
  if (ok) location.hash = `#/acces/revue/${ok.id}`;
}

export async function revueFiche(main, id) {
  const r = await get(`/gestion/api/revues/${id}`);
  const ouverte = !r.cloturee_le;
  const decider = (l, d) => async (e) => {
    try { await busy(e.currentTarget, post(`/gestion/api/revues/${id}/lignes/${l.id}`, { decision: d })); location.reload(); } catch (err) { toast(err.message, "bad"); }
  };
  const aFaire = r.lignes.filter((l) => l.decision === "a_faire").length;
  main.append(crumbs(["Revue des accès", "#/acces/revues"], r.libelle),
    head(r.libelle, `Échéance le ${jour(r.echeance)}${r.cloturee_le ? ` · close le ${jour(r.cloturee_le)}` : ""}`,
      ouverte && session.can("revue:manage") ? h("button", { class: "btn", onclick: async (e) => { await busy(e.currentTarget, post(`/gestion/api/revues/${id}/cloturer`)); location.reload(); } }, "Clore la campagne") : null),
    h("div", { class: "grid g4" }, kpi("Lignes", String(r.lignes.length), "", "list"), kpi("Sans décision", String(aFaire), "", "clock", aFaire ? "warn" : "ok"),
      kpi("À retirer", String(r.lignes.filter((l) => l.decision === "retirer").length), "Appliqué par le connecteur", "x"),
      kpi("Hors profil", String(r.lignes.filter((l) => !Number(l.dans_profil)).length), "À regarder en premier", "diffs", r.lignes.some((l) => !Number(l.dans_profil)) ? "warn" : "")),
    note("Un accès « hors profil » ne correspond pas au poste actuel de la personne : c'est souvent un reste d'un ancien poste.", "", "review"),
    card(null, table([
      { label: "Salarié", cell: (l) => h("div", {}, h("div", { class: "strong" }, l.personne), h("div", { class: "faint small" }, l.poste)) },
      { label: "Groupe", cell: (l) => h("div", {}, l.groupe, " ", l.sensible ? tag("sensible", "warn") : null, Number(l.dans_profil) ? null : tag("hors profil", "bad")) },
      { label: "Manager", cell: (l) => l.reviseur, cls: "hide-m" },
      { label: "Décision", cell: (l) => l.decision === "a_faire" ? (ouverte && session.can("revue:decide") ? h("div", { class: "row" },
          h("button", { class: "btn small", onclick: decider(l, "garder") }, icon("check", 14), "Garder"),
          h("button", { class: "btn small danger", onclick: decider(l, "retirer") }, icon("x", 14), "Retirer")) : tag("À faire", "warn"))
        : l.decision === "garder" ? tag("Gardé", "ok") : h("div", {}, tag("Retiré", "bad"), h("div", { class: "faint small" }, l.applique_le ? `appliqué ${quand(l.applique_le)}` : "en attente du connecteur")) },
    ], r.lignes, { empty: "Aucune ligne pour vous dans cette campagne." }), null, "flush"));
}
