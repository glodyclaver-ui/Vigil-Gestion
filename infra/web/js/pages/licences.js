// Licences : sièges achetés / utilisés, échéances, affectations, clé produit (révélée avec code + visage).
import { ApiError, del, get, patch, post, session } from "../api.js";
import { busy, card, dialog, field, h, icon, kpi, note, table, tag, toast } from "../dom.js";
import { crumbs, euros, head, jour } from "../commun.js";

const CONF = { depassement: ["Dépassement", "bad"], expiree: ["Expirée", "bad"], echeance_proche: ["Échéance proche", "warn"],
  sous_utilisee: ["Sous-utilisée", "info"], conforme: ["Conforme", "ok"] };
const confTag = (c) => tag(...(CONF[c] || [c, ""]));

export async function licencesListe(main) {
  const l = await get("/gestion/api/licences");
  const cout = l.reduce((a, x) => a + Number(x.cout_annuel_ht || 0), 0);
  const inutil = l.reduce((a, x) => a + (x.cout_annuel_ht ? Number(x.cout_annuel_ht) * Math.max(0, x.nb_postes_max - x.postes_utilises) / x.nb_postes_max : 0), 0);
  main.append(head("Licences", "Sièges achetés contre sièges utilisés, échéances à 60 jours, clés produit chiffrées.",
      session.can("lic:write") ? h("button", { class: "btn primary", onclick: nouvelle }, icon("new", 16), "Nouvelle licence") : null),
    h("div", { class: "grid g4" },
      kpi("Logiciels suivis", String(l.length), `${l.filter((x) => x.conformite === "conforme").length} conforme(s)`, "key"),
      kpi("Dépassements", String(l.filter((x) => x.conformite === "depassement").length), "Plus d'utilisateurs que de sièges", "bang", l.some((x) => x.conformite === "depassement") ? "bad" : "ok"),
      kpi("Coût annuel", euros(cout), "Abonnements HT", "cart"),
      kpi("Sièges inutilisés", euros(inutil), "Coût annuel des sièges libres", "diffs", inutil > 500 ? "warn" : "")),
    card(null, table([
      { label: "Logiciel", cell: (x) => h("span", { class: "strong" }, x.logiciel) },
      { label: "Sièges", cell: (x) => `${x.postes_utilises} / ${x.nb_postes_max}`, cls: "num" },
      { label: "Mode", cell: (x) => x.mode_attribution === "par_poste" ? "Par poste" : "Par personne", cls: "hide-m" },
      { label: "Échéance", cell: (x) => x.date_expiration ? jour(x.date_expiration) : "Perpétuelle", cls: "nowrap" },
      { label: "Coût / an", cell: (x) => euros(x.cout_annuel_ht), cls: "num hide-m" },
      { label: "Conformité", cell: (x) => confTag(x.conformite) },
    ], l, { onRow: (x) => (location.hash = `#/licences/${x.id}`) }), null, "flush"));
}

async function nouvelle() {
  const nom = h("input", { required: true, maxlength: 120 }), type = h("select", {}, h("option", { value: "abonnement" }, "Abonnement"), h("option", { value: "perpetuelle" }, "Perpétuelle"));
  const mode = h("select", {}, h("option", { value: "par_personne" }, "Par personne"), h("option", { value: "par_poste" }, "Par poste"));
  const postes = h("input", { type: "number", min: 1, value: 10 }), cout = h("input", { type: "number", min: 0, step: "0.01" });
  const exp = h("input", { type: "date" }), cle = h("input", { maxlength: 200, autocomplete: "off", placeholder: "Facultatif : chiffrée dès l'enregistrement" });
  const ok = await dialog((close) => [h("h2", {}, "Nouvelle licence"),
    h("div", { class: "form" }, field("Logiciel", nom), h("div", { class: "form-row" }, field("Type", type), field("Attribution", mode)),
      h("div", { class: "form-row" }, field("Sièges achetés", postes), field("Coût annuel HT (€)", cout)), field("Échéance", exp), field("Clé produit", cle)),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { await busy(ev.currentTarget, post("/gestion/api/licences", { logiciel: nom.value, type_licence: type.value, mode_attribution: mode.value,
          nb_postes_max: Number(postes.value), cout_annuel_ht: cout.value || null, date_expiration: exp.value || null, cle_produit: cle.value || null })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Enregistrer"))]);
  if (ok) { toast("Licence enregistrée.", "ok"); location.reload(); }
}

export async function licenceFiche(main, id) {
  const l = await get(`/gestion/api/licences/${id}`);
  const ecrire = session.can("lic:write");
  const parPoste = l.mode_attribution === "par_poste";
  const cle = h("div");
  main.append(crumbs(["Licences", "#/licences"], l.logiciel),
    head(l.logiciel, `${l.type_licence === "abonnement" ? "Abonnement" : "Perpétuelle"} · ${parPoste ? "par poste" : "par personne"}`,
      ecrire ? h("button", { class: "btn primary", onclick: () => affecter(l) }, icon("new", 16), "Affecter un siège") : null,
      ecrire ? h("button", { class: "btn", onclick: () => sieges(l) }, icon("cart", 16), "Sièges / renouvellement") : null),
    h("div", { class: "grid g4" },
      kpi("Sièges utilisés", `${l.postes_utilises} / ${l.nb_postes_max}`, l.ecart > 0 ? `${l.ecart} de trop` : `${-l.ecart} libre(s)`, "key", l.ecart > 0 ? "bad" : "ok"),
      kpi("Échéance", l.date_expiration ? jour(l.date_expiration) : "—", "", "cal"),
      kpi("Coût annuel", euros(l.cout_annuel_ht), "HT", "cart"),
      kpi("Clé produit", l.a_une_cle ? "Chiffrée" : "Aucune", "AES-256-GCM", "key")),
    l.a_une_cle && session.can("lic:reveal") ? card("Clé produit", h("div", { class: "stack" },
      note("Afficher la clé demande votre code et votre visage ; l'affichage est inscrit au journal.", "", "face"), cle,
      h("button", { class: "btn", onclick: async (ev) => {
        try { const r = await busy(ev.currentTarget, post(`/gestion/api/licences/${id}/cle`, {}, { stepup: String(id), why: l.logiciel }));
              cle.replaceChildren(h("div", { class: "code-big" }, r.cle_produit)); setTimeout(() => cle.replaceChildren(note("Clé masquée de nouveau.", "")), 60000); }
        catch (err) { if (!(err instanceof ApiError && err.status === 499)) toast(err.message, "bad"); }
      } }, icon("eye", 16), "Afficher la clé (60 s)"))) : null,
    card("Affectations", table([
      { label: parPoste ? "Poste" : "Salarié", cell: (a) => parPoste ? h("a", { href: `#/parc/equipement/${a.equipement}`, class: "mono" }, a.equipement)
          : h("span", {}, a.personne, a.statut_ad === "parti" ? [" ", tag("parti", "bad")] : null) },
      { label: "Depuis", cell: (a) => jour(a.date_debut), cls: "nowrap" },
      { label: "", cell: (a) => ecrire ? h("button", { class: "btn small", onclick: async () => { await del(`/gestion/api/licences/${id}/affectations/${a.id}`); toast("Siège libéré.", "ok"); location.reload(); } }, "Libérer") : "" },
    ], l.affectations, { empty: "Aucun siège affecté." }), null, "flush"));
}

async function affecter(l) {
  const parPoste = l.mode_attribution === "par_poste";
  const liste = parPoste ? await get("/gestion/api/equipements?statut=attribue") : await get("/gestion/api/personnes");
  const sel = h("select", {}, liste.map((x) => parPoste ? h("option", { value: x.code }, `${x.code} · ${x.reference} · ${x.detenteur || ""}`)
    : h("option", { value: x.id }, `${x.nom} ${x.prenom} · ${x.departement}`)));
  const ok = await dialog((close) => [h("h2", {}, `Affecter ${l.logiciel}`), field(parPoste ? "Poste" : "Salarié", sel),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { await busy(ev.currentTarget, post(`/gestion/api/licences/${l.id}/affectations`, parPoste ? { equipement: sel.value } : { personne: sel.value })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Affecter"))]);
  if (ok) { toast("Siège affecté.", "ok"); location.reload(); }
}

async function sieges(l) {
  const n = h("input", { type: "number", min: 1, value: l.nb_postes_max }), exp = h("input", { type: "date", value: l.date_expiration || "" });
  const cout = h("input", { type: "number", min: 0, step: "0.01", value: l.cout_annuel_ht ?? "" });
  const ok = await dialog((close) => [h("h2", {}, "Sièges et renouvellement"),
    h("div", { class: "form" }, field("Sièges achetés", n), field("Échéance", exp), field("Coût annuel HT (€)", cout)),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { await busy(ev.currentTarget, patch(`/gestion/api/licences/${l.id}`, { nb_postes_max: Number(n.value), date_expiration: exp.value || null, cout_annuel_ht: cout.value || null })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Enregistrer"))]);
  if (ok) location.reload();
}
