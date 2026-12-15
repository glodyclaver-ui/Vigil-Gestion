// Salariés : fiches RH (création par les RH), matériel détenu, groupes de l'annuaire, demandes d'accès.
import { get, post, session } from "../api.js";
import { busy, card, dialog, field, h, icon, table, tag, toast } from "../dom.js";
import { crumbs, demandeTag, head, jour, TYPE_DEMANDE } from "../commun.js";

const AD = { a_creer: ["Compte à créer", "info"], desactive: ["Créé, pas encore activé", "warn"], actif: ["Actif", "ok"], suspendu: ["Suspendu", "bad"], parti: ["Parti", "bad"] };
export const adTag = (s) => tag(...(AD[s] || [s, ""]));

export async function personnesListe(main) {
  const [rows, depts] = await Promise.all([get("/gestion/api/personnes?partis=true"), get("/gestion/api/departements")]);
  const q = h("input", { type: "search", placeholder: "Nom, matricule, e-mail…", "aria-label": "Rechercher" });
  const zone = h("div");
  const afficher = () => {
    const f = q.value.trim().toLowerCase();
    const vis = rows.filter((p) => !f || `${p.nom} ${p.prenom} ${p.matricule} ${p.email || ""}`.toLowerCase().includes(f));
    zone.replaceChildren(card(`${vis.length} salarié(s)`, table([
      { label: "Nom", cell: (p) => h("div", {}, h("div", { class: "strong" }, `${p.prenom} ${p.nom}`), h("div", { class: "faint small mono" }, p.matricule)) },
      { label: "Poste", cell: (p) => h("div", {}, h("div", {}, p.poste), h("div", { class: "faint small" }, p.departement)) },
      { label: "Manager", cell: (p) => p.manager || "—", cls: "hide-m" },
      { label: "Compte", cell: (p) => adTag(p.statut_ad) },
      { label: "Matériel", cell: (p) => String(p.nb_equipements), cls: "num hide-m" },
    ], vis, { onRow: (p) => (location.hash = `#/personnes/${p.id}`) }), null, "flush"));
  };
  q.addEventListener("input", afficher);
  main.append(head("Salariés", "La fiche RH est la source : l'annuaire, le matériel et les licences suivent.",
      session.can("personnes:write") ? h("button", { class: "btn primary", onclick: () => nouvelle(rows, depts) }, icon("new", 16), "Nouvelle fiche") : null),
    h("div", { class: "filters" }, field("Recherche", q)), zone);
  afficher();
}

async function nouvelle(rows, depts) {
  const mat = h("input", { required: true, maxlength: 20, pattern: "[A-Z0-9\\-]{3,20}", placeholder: "A0011" });
  const prenom = h("input", { required: true, maxlength: 80 }), nom = h("input", { required: true, maxlength: 80 });
  const poste = h("input", { required: true, maxlength: 80 }), dept = h("select", {}, depts.map((d) => h("option", { value: d.id }, d.nom)));
  const man = h("select", {}, h("option", { value: "" }, "— Aucun —"), rows.filter((p) => p.statut_ad === "actif").map((p) => h("option", { value: p.id }, `${p.prenom} ${p.nom} · ${p.poste}`)));
  const entree = h("input", { type: "date", required: true, value: new Date(Date.now() + 14 * 864e5).toISOString().slice(0, 10) });
  const ok = await dialog((close) => [h("h2", {}, "Nouvelle fiche salarié"),
    h("div", { class: "form" }, h("div", { class: "form-row" }, field("Matricule", mat), field("Date d'entrée", entree)),
      h("div", { class: "form-row" }, field("Prénom", prenom), field("Nom", nom)), h("div", { class: "form-row" }, field("Poste", poste), field("Service", dept)),
      field("Manager (il validera les demandes)", man)),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { const r = await busy(ev.currentTarget, post("/gestion/api/personnes", { matricule: mat.value.trim().toUpperCase(), prenom: prenom.value, nom: nom.value,
          poste: poste.value, id_dept: Number(dept.value), manager: man.value || null, date_entree: entree.value })); close(r); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Créer la fiche"))]);
  if (ok) { toast("Fiche créée. Prochaine étape : la demande d'arrivée.", "ok"); location.hash = `#/personnes/${ok.id}`; }
}

export async function personneFiche(main, id) {
  const p = await get(`/gestion/api/personnes/${id}`);
  main.append(crumbs(["Salariés", "#/personnes"], `${p.prenom} ${p.nom}`),
    head(`${p.prenom} ${p.nom}`, `${p.poste} · ${p.departement} · matricule ${p.matricule}`,
      session.can("acces:request") && p.statut_ad === "a_creer" ? h("a", { class: "btn primary", href: `#/acces/nouvelle?type=arrivee&personne=${id}` }, icon("swap", 16), "Préparer l'arrivée") : null,
      session.can("acces:request") && ["actif", "desactive"].includes(p.statut_ad) ? h("a", { class: "btn", href: `#/acces/nouvelle?type=changement&personne=${id}` }, icon("swap", 16), "Changement de poste") : null,
      session.can("acces:request") && ["actif", "desactive", "suspendu"].includes(p.statut_ad) ? h("a", { class: "btn danger", href: `#/acces/nouvelle?type=depart&personne=${id}` }, icon("door", 16), "Départ") : null),
    h("div", { class: "grid g2" },
      card("Fiche", h("dl", { class: "dl" },
        h("dt", {}, "Compte annuaire"), h("dd", {}, adTag(p.statut_ad), p.login_ad ? h("span", { class: "mono small" }, ` ${p.login_ad}`) : null),
        h("dt", {}, "E-mail"), h("dd", {}, p.email || "— (créé à l'arrivée)"),
        h("dt", {}, "Manager"), h("dd", {}, p.manager_id ? h("a", { href: `#/personnes/${p.manager_id}` }, p.manager) : "—"),
        h("dt", {}, "Entrée"), h("dd", {}, jour(p.date_entree)), h("dt", {}, "Sortie"), h("dd", {}, jour(p.date_sortie)))),
      card("Groupes dans l'annuaire", p.groupes.length ? h("ul", { class: "timeline" }, p.groupes.map((g) => h("li", {}, icon("layers", 18),
        h("div", {}, g.libelle, g.sensible ? [" ", tag("sensible", "warn")] : null, h("div", { class: "faint small mono" }, g.dn_groupe))))) : h("p", { class: "muted" }, "Aucun (ou pas encore relevé)."))),
    h("div", { class: "grid g2" },
      card("Matériel détenu", table([
        { label: "Code", cell: (e) => session.can("parc:read") ? h("a", { href: `#/parc/equipement/${e.code_court}`, class: "mono" }, e.code_court) : h("span", { class: "mono" }, e.code_court) },
        { label: "Matériel", cell: (e) => `${e.fabricant} ${e.reference}` }, { label: "Depuis", cell: (e) => jour(e.date_debut), cls: "nowrap" },
        { label: "Bon signé", cell: (e) => e.bon_remise_signe ? tag("Oui", "ok") : tag("Non", "warn") },
      ], p.equipements, { empty: "Aucun matériel." }), null, "flush"),
      card("Demandes d'accès", table([
        { label: "Réf.", cell: (d) => h("a", { href: `#/acces/demande/${d.reference}`, class: "mono" }, d.reference) },
        { label: "Type", cell: (d) => TYPE_DEMANDE[d.type_demande] }, { label: "Effet", cell: (d) => jour(d.date_effet), cls: "nowrap" }, { label: "État", cell: (d) => demandeTag(d.etat) },
      ], p.demandes, { empty: "Aucune demande." }), null, "flush")));
}
