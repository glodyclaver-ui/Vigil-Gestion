// Accueil : ce qui attend la personne connectée, selon ses droits (salarié, manager, RH, technicien, informatique).
import { get, session } from "../api.js";
import { peut } from "../app.js";
import { card, h, icon, kpi, note, table } from "../dom.js";
import { barres, demandeTag, euros, head, jour, prioTag, statutTag, TYPES, TYPE_DEMANDE, ticketTag, vide } from "../commun.js";

export async function accueil(main) {
  const me = session.me;
  const parc = peut("parc:read"), tk = peut("tickets:read"), lic = peut("lic:read");
  const acces = peut(["acces:read", "acces:request", "acces:validate"]);
  const [moi, syn, tsyn, lics, dem, mesTickets] = await Promise.all([
    get("/gestion/api/moi"), parc ? get("/gestion/api/parc/synthese") : null, tk ? get("/gestion/api/tickets/synthese") : null,
    lic ? get("/gestion/api/licences") : [], acces ? get("/gestion/api/demandes") : [],
    peut(["tickets:open", "tickets:read"]) ? get(`/gestion/api/tickets?statut=ouverts${tk ? "&miens=true" : ""}`) : []]);
  const prenom = moi.fiche?.prenom || me.email.split("@")[0];
  const proofs = me.amr.filter((m) => !(m === "otp" && me.amr.includes("totp")))
    .map((m) => ({ pwd: "mot de passe", otp: "code e-mail", totp: "code de l'application", webauthn: "visage", recovery: "code de secours" }[m] || m));

  const aFaire = dem.filter((d) => (d.etat === "a_valider" && peut("acces:validate") && moi.fiche && d.manager_id === moi.fiche.id)
    || (d.etat === "a_approuver_it" && peut("acces:approve")) || (d.etat === "en_erreur" && peut("acces:approve")));
  const statut = (k) => syn?.par_statut.find((x) => x.statut === k)?.n || 0;
  const alertesLic = lics.filter((l) => ["depassement", "expiree", "echeance_proche"].includes(l.conformite));

  main.append(head(`Bonjour ${prenom}`, `Connecté avec : ${proofs.join(" + ")}.`,
      peut(["tickets:open", "tickets:work"]) ? h("a", { class: "btn primary", href: "#/tickets/nouveau" }, icon("ticket", 16), "Signaler un problème") : null),
    !moi.fiche ? note("Aucune fiche salarié n'est liée à votre compte : certaines actions (attribuer, demander, valider) vous seront refusées. Les RH créent la fiche avec votre e-mail.", "warn") : null,
    h("div", { class: "grid g4" },
      parc ? kpi("Matériel attribué", String(statut("attribue")), `${statut("en_stock")} en stock · ${statut("maintenance")} en maintenance`, "box") : null,
      parc ? kpi("Garanties < 90 jours", String(syn.garanties_90j.length), "À renouveler ou remplacer", "clock", syn.garanties_90j.length ? "warn" : "ok") : null,
      tk ? kpi("Tickets ouverts", String(tsyn.ouverts || 0), `${tsyn.en_retard || 0} hors délai · ${tsyn.non_assignes || 0} non assigné(s)`, "ticket", tsyn.en_retard ? "bad" : "") : null,
      tk ? kpi("Délais respectés (30 j)", tsyn.respect_sla_pct === null ? "—" : `${tsyn.respect_sla_pct} %`, "Tickets résolus dans le délai", "check", (tsyn.respect_sla_pct ?? 100) < 80 ? "warn" : "ok") : null,
      !parc ? kpi("Mon matériel", String(moi.equipements?.length || 0), "Équipements à mon nom", "box") : null,
      !tk ? kpi("Mes tickets ouverts", String(mesTickets.length), "Suivi par le support", "ticket") : null),
    h("div", { class: "grid g21" },
      h("div", { class: "stack" },
        acces ? card("Demandes qui attendent votre action", aFaire.length ? table([
          { label: "Demande", cell: (d) => h("a", { href: `#/acces/demande/${d.reference}`, class: "strong" }, `${TYPE_DEMANDE[d.type_demande]} · ${d.personne}`) },
          { label: "Effet", cell: (d) => jour(d.date_effet), cls: "nowrap" },
          { label: "État", cell: (d) => demandeTag(d.etat) },
        ], aFaire) : vide("Aucune demande en attente de vous."), null, aFaire.length ? "flush" : "") : null,
        parc && syn.a_restituer.length ? card("Matériel à récupérer (départs)", table([
          { label: "Code", cell: (e) => h("a", { href: `#/parc/equipement/${e.code}`, class: "mono" }, e.code) },
          { label: "Matériel", cell: (e) => e.reference },
          { label: "Salarié", cell: (e) => e.personne },
          { label: "Sortie", cell: (e) => jour(e.date_sortie), cls: "nowrap" },
        ], syn.a_restituer), null, "flush") : null,
        mesTickets.length ? card(tk ? "Mes tickets en cours" : "Mes demandes au support", table([
          { label: "Ticket", cell: (t) => h("a", { href: `#/tickets/${t.id}`, class: "strong" }, t.titre) },
          { label: "Priorité", cell: (t) => prioTag(t.priorite) },
          { label: "État", cell: (t) => ticketTag(t.statut) },
        ], mesTickets), null, "flush") : null,
        parc ? card("Matériel par type", barres(syn.par_type.map((x) => ({ label: TYPES[x.type_materiel] || x.type_materiel, n: x.n })))) : null),
      h("div", { class: "stack" },
        card("Mon matériel", (moi.equipements || []).length ? h("ul", { class: "timeline" }, moi.equipements.map((e) =>
          h("li", {}, icon("box", 18), h("div", {}, h("div", { class: "strong" }, `${e.fabricant} ${e.reference}`),
            h("div", { class: "muted small mono" }, e.code_court, " · depuis le ", jour(e.date_debut)))))) : vide("Aucun matériel à votre nom.", "box")),
        (moi.licences || []).length ? card("Mes logiciels", h("ul", { class: "timeline" }, moi.licences.map((l) => h("li", {}, icon("key", 18), h("div", {}, l.logiciel))))) : null,
        (moi.equipe || []).length ? card("Mon équipe", h("ul", { class: "timeline" }, moi.equipe.map((p) => h("li", {}, icon("badge", 18),
          h("div", {}, peut("personnes:read") ? h("a", { href: `#/personnes/${p.id}`, class: "strong" }, `${p.prenom} ${p.nom}`) : h("span", { class: "strong" }, `${p.prenom} ${p.nom}`),
            h("div", { class: "muted small" }, p.poste)))))) : null,
        alertesLic.length ? card("Licences à surveiller", h("ul", { class: "timeline" }, alertesLic.map((l) => h("li", {}, icon("key", 18),
          h("div", {}, h("a", { href: `#/licences/${l.id}`, class: "strong" }, l.logiciel), h("div", { class: "muted small" },
            l.conformite === "depassement" ? `${l.ecart} siège(s) de trop` : l.conformite === "expiree" ? "Expirée" : `Échéance dans ${l.jours_avant_echeance} jour(s)`)))))) : null,
        parc && Number(syn.non_chiffres) ? note(`${syn.non_chiffres} ordinateur(s) attribué(s) sans chiffrement du disque.`, "warn") : null,
        parc ? card("Valeur du parc", h("dl", { class: "dl" }, h("dt", {}, "Achat (HT)"), h("dd", {}, euros(syn.valeur.achat_ht)),
          h("dt", {}, "Valeur résiduelle"), h("dd", {}, euros(syn.valeur.residuelle_ht)), h("dt", {}, "Amortissement"), h("dd", {}, "Linéaire, 36 mois par défaut"))) : null)));
  void statutTag;
}
