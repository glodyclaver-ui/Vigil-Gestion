// Arrivées, changements et départs : circuit des quatre yeux, étapes automatisées, code d'activation.
import { ApiError, get, post, put, session } from "../api.js";
import { params } from "../app.js";
import { busy, card, clear, confirmDialog, dialog, field, h, icon, kpi, note, table, tag, toast } from "../dom.js";
import { crumbs, demandeTag, ETAPE, ETAT_ETAPE, head, jour, quand, TYPE_DEMANDE, TYPES, vide } from "../commun.js";

// ---------------------------------------------------------------- liste
export async function demandesListe(main) {
  const rows = await get("/gestion/api/demandes");
  const n = (e) => rows.filter((d) => d.etat === e).length;
  main.append(head("Arrivées et départs", "Les RH demandent, le manager valide, l'informatique approuve les accès sensibles. Personne ne valide sa propre demande.",
      session.can("acces:request") ? h("a", { class: "btn primary", href: "#/acces/nouvelle" }, icon("new", 16), "Nouvelle demande") : null),
    h("div", { class: "grid g4" }, kpi("À valider (manager)", String(n("a_valider")), "", "review", n("a_valider") ? "warn" : ""),
      kpi("À approuver (informatique)", String(n("a_approuver_it")), "Groupes sensibles, départs immédiats", "face", n("a_approuver_it") ? "warn" : ""),
      kpi("En cours", String(n("en_cours") + n("validee")), "Étapes automatiques en cours", "swap"),
      kpi("En erreur", String(n("en_erreur")), "Après 3 tentatives", "bang", n("en_erreur") ? "bad" : "ok")),
    card(null, table([
      { label: "Réf.", cell: (d) => h("span", { class: "mono" }, d.reference), cls: "hide-m" },
      { label: "Demande", cell: (d) => h("div", {}, h("div", { class: "strong" }, `${TYPE_DEMANDE[d.type_demande]} · ${d.personne}`),
          h("div", { class: "faint small" }, d.profil ? `${d.profil} · ${d.service}` : d.motif || "", d.depart_immediat ? " · IMMÉDIAT" : "")) },
      { label: "Effet", cell: (d) => jour(d.date_effet), cls: "nowrap" },
      { label: "État", cell: (d) => demandeTag(d.etat) },
      { label: "Demandée par", cell: (d) => d.demandeur, cls: "hide-m" },
    ], rows, { onRow: (d) => (location.hash = `#/acces/demande/${d.reference}`), empty: "Aucune demande." }), null, "flush"));
}

// ---------------------------------------------------------------- nouvelle demande
export async function demandeNouvelle(main) {
  const p = params();
  const [personnes, profils] = await Promise.all([get("/gestion/api/personnes"), get("/gestion/api/profils")]);
  const type = h("select", {}, Object.entries(TYPE_DEMANDE).map(([k, l]) => h("option", { value: k, selected: k === (p.get("type") || "arrivee") }, l)));
  const qui = h("select", { required: true });
  const profil = h("select", {});
  const effet = h("input", { type: "date", required: true, value: new Date(Date.now() + 864e5).toISOString().slice(0, 10) });
  const immediat = h("input", { type: "checkbox" });
  const motif = h("input", { maxlength: 255 });
  const cle = crypto.randomUUID();     // rejouer l'envoi (double clic, réseau coupé) ne crée pas de doublon
  const zoneProfil = field("Profil métier (poste + service)", profil, "Les groupes et le pack matériel viennent du profil validé par l'informatique.");
  const zoneImm = h("label", { class: "check" }, immediat, "Départ immédiat (licenciement, fin de période d'essai) : coupe tout dès l'approbation de l'informatique");
  const apercu = h("div");
  const remplir = () => {
    const t = type.value;
    const elig = personnes.filter((x) => (t === "arrivee" ? x.statut_ad === "a_creer" : ["actif", "desactive", "suspendu"].includes(x.statut_ad)));
    clear(qui, h("option", { value: "" }, "— Choisir —"), elig.map((x) => h("option", { value: x.id, selected: x.id === p.get("personne") }, `${x.prenom} ${x.nom} · ${x.poste} · ${x.departement}`)));
    clear(profil, profils.filter((x) => x.valide_par_it).map((x) => h("option", { value: x.id }, `${x.libelle_poste} · ${x.departement}`)));
    zoneProfil.hidden = t === "depart"; zoneImm.hidden = t !== "depart";
    montrer();
  };
  const montrer = () => {
    const pr = profils.find((x) => String(x.id) === profil.value);
    clear(apercu, type.value === "depart" ? note("Au départ : compte désactivé, mot de passe remplacé, groupes retirés, sessions Vigil fermées, licences libérées, ticket de restitution du matériel.", "", "door")
      : pr ? card("Ce que le profil accorde", h("div", { class: "stack" },
        h("ul", { class: "timeline" }, pr.groupes.map((g) => h("li", {}, icon("layers", 18), h("div", {}, g.libelle, g.sensible ? [" ", tag("sensible : approbation informatique", "warn")] : null)))),
        pr.pack.length ? h("p", { class: "muted small" }, `Pack matériel : ${pr.pack.length} équipement(s) réservé(s) automatiquement.`) : null)) : null);
  };
  type.addEventListener("change", remplir); profil.addEventListener("change", montrer);
  remplir();
  const msg = h("div", { "aria-live": "polite" });
  const form = h("form", { class: "form", onsubmit: async (ev) => {
    ev.preventDefault(); msg.replaceChildren();
    if (!qui.value) { qui.setAttribute("aria-invalid", "true"); return; }
    try {
      const r = await busy(form.querySelector("button[type=submit]"), post("/gestion/api/demandes", { type: type.value, personne: qui.value,
        profil: type.value === "depart" ? null : Number(profil.value), date_effet: effet.value, depart_immediat: type.value === "depart" && immediat.checked,
        motif: motif.value || null, cle_idempotence: cle }));
      toast(`Demande ${r.reference} envoyée.`, "ok"); location.hash = `#/acces/demande/${r.reference}`;
    } catch (err) { msg.append(note(err.message, "bad")); }
  } }, h("div", { class: "form-row" }, field("Type", type), field("Salarié", qui)), zoneProfil, h("div", { class: "form-row" }, field("Date d'effet", effet), field("Motif", motif)),
    zoneImm, msg, h("div", { class: "row" }, h("button", { class: "btn primary", type: "submit" }, icon("send", 16), "Envoyer pour validation")));
  main.append(crumbs(["Arrivées et départs", "#/acces"], "Nouvelle demande"), head("Nouvelle demande", "Le manager de la personne la validera ; vous ne pouvez pas la valider vous-même."),
    h("div", { class: "grid g21" }, card(null, form), apercu));
}

// ---------------------------------------------------------------- une demande
export async function demandeFiche(main, ref) {
  const [d, moi] = await Promise.all([get(`/gestion/api/demandes/${ref}`), get("/gestion/api/moi")]);
  const monEquipe = !!moi.fiche && d.manager_id === moi.fiche.id;
  const actions = [];
  if (d.etat === "a_valider" && session.can("acces:validate") && monEquipe) {
    actions.push(h("button", { class: "btn primary", onclick: async (e) => {
      try { await busy(e.currentTarget, post(`/gestion/api/demandes/${ref}/valider`)); location.reload(); } catch (err) { toast(err.message, "bad"); }
    } }, icon("check", 16), "Valider"));
  }
  if (d.etat === "a_approuver_it" && session.can("acces:approve")) {
    actions.push(h("button", { class: "btn primary", onclick: async (e) => {
      try { await busy(e.currentTarget, post(`/gestion/api/demandes/${ref}/approuver`, {}, { stepup: ref, why: `${TYPE_DEMANDE[d.type_demande]} de ${d.personne}` })); location.reload(); }
      catch (err) { if (!(err instanceof ApiError && err.status === 499)) toast(err.message, "bad"); }
    } }, icon("face", 16), "Approuver (code + visage)"));
  }
  if ((d.etat === "a_valider" && monEquipe) || (d.etat === "a_approuver_it" && session.can("acces:approve"))) {
    actions.push(h("button", { class: "btn danger", onclick: () => refuser(ref) }, icon("x", 16), "Refuser"));
  }
  if (d.etat === "en_erreur" && session.can("acces:approve")) {
    actions.push(h("button", { class: "btn", onclick: async (e) => { await busy(e.currentTarget, post(`/gestion/api/demandes/${ref}/relancer`)); location.reload(); } }, icon("restore", 16), "Relancer"));
  }
  const attenteCode = d.type_demande === "arrivee" && d.etat === "en_cours" && d.etapes.some((x) => x.action === "creer_compte" && x.statut === "faite");
  const zoneCode = h("div");
  if (attenteCode && monEquipe) {
    zoneCode.append(card("Code d'activation", h("div", { class: "stack" },
      h("p", { class: "muted" }, "Remettez ce code EN MAIN PROPRE au nouvel arrivant le jour J (jamais par e-mail). Il l'utilisera une seule fois, avec son identifiant, pour choisir son mot de passe."),
      d.code_genere ? note("Un code a déjà été généré. En générer un nouveau annule l'ancien.", "") : null,
      h("button", { class: "btn primary", onclick: async (e) => {
        if (d.code_genere && !(await confirmDialog("Nouveau code ?", "L'ancien code ne fonctionnera plus."))) return;
        try {
          const r = await busy(e.currentTarget, post(`/gestion/api/demandes/${ref}/code`));
          zoneCode.replaceChildren(card("Code d'activation (affiché une seule fois)", h("div", { class: "stack" },
            h("dl", { class: "dl" }, h("dt", {}, "Identifiant"), h("dd", { class: "mono" }, r.identifiant), h("dt", {}, "Valable jusqu'au"), h("dd", {}, quand(r.expire_le))),
            h("div", { class: "code-big" }, r.code),
            h("p", { class: "muted small" }, `Le jour J, le salarié ouvre ${location.origin}/#/activation. 5 essais, puis le code est détruit.`))));
        } catch (err) { toast(err.message, "bad"); }
      } }, icon("key", 16), d.code_genere ? "Générer un nouveau code" : "Générer le code"))));
  }
  const fin = d.etapes.filter((x) => x.statut === "faite").length;
  main.append(crumbs(["Arrivées et départs", "#/acces"], ref),
    head(`${TYPE_DEMANDE[d.type_demande]} · ${d.personne}`, `${ref} · effet le ${jour(d.date_effet)}${d.depart_immediat ? " · départ immédiat" : ""}`, ...actions),
    h("div", { class: "grid g4" }, h("div", { class: "card kpi" }, h("div", { class: "label" }, "État"), demandeTag(d.etat)),
      kpi("Demandée par", d.demandeur || "—", "RH", "badge"), kpi("Validée par", d.valideur || "—", d.manager ? `Manager : ${d.manager}` : "", "review"),
      kpi("Approuvée par", d.approbateur || (d.groupes_sensibles || d.depart_immediat ? "En attente" : "Non requis"), "Informatique", "face")),
    zoneCode,
    h("div", { class: "grid g21" },
      card(`Étapes automatiques${d.etapes.length ? ` (${fin}/${d.etapes.length})` : ""}`, d.etapes.length ? h("ol", { class: "etapes" }, d.etapes.map((x) =>
        h("li", {}, h("span", { class: `num ${x.statut === "faite" ? "ok" : x.statut === "echec" ? "bad" : ""}` }, x.statut === "faite" ? "✓" : String(x.ordre)),
          h("div", {}, h("div", { class: "strong" }, ETAPE[x.action] || x.action), h("div", { class: "muted small" }, x.resultat || (x.executee_le ? quand(x.executee_le) : ""))),
          tag(...(ETAT_ETAPE[x.statut] || [x.statut, ""])))))
        : vide(["refusee"].includes(d.etat) ? "Demande refusée." : "Les étapes sont créées à la date d'effet, une fois la demande validée.", "clock")),
      h("div", { class: "stack" },
        d.groupes ? card("Groupes du profil", h("ul", { class: "timeline" }, d.groupes.map((g) => h("li", {}, icon("layers", 18), h("div", {}, g.libelle, g.sensible ? [" ", tag("sensible", "warn")] : null))))) : null,
        d.motif ? card("Motif", h("p", { class: "texte" }, d.motif)) : null,
        note("Les étapes de l'annuaire sont faites par le connecteur (compte de service délégué, LDAPS). 3 tentatives au plus, puis l'informatique est alertée.", "", "swap"))));
}

async function refuser(ref) {
  const motif = h("input", { required: true, maxlength: 255 });
  const ok = await dialog((close) => [h("h2", {}, "Refuser la demande"), field("Motif (visible par les RH)", motif),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn danger", onclick: async (ev) => {
        if (!motif.value.trim()) return;
        try { await busy(ev.currentTarget, post(`/gestion/api/demandes/${ref}/refuser`, { motif: motif.value })); close(true); } catch (err) { toast(err.message, "bad"); }
      } }, "Refuser"))]);
  if (ok) location.reload();
}

// ---------------------------------------------------------------- profils et groupes
export async function profilsPage(main) {
  const [profils, groupes, depts, modeles] = await Promise.all([get("/gestion/api/profils"), get("/gestion/api/groupes"), get("/gestion/api/departements"),
    session.can("parc:read") || session.can("profils:write") ? get("/gestion/api/modeles").catch(() => []) : []]);
  const ecrire = session.can("profils:write");
  main.append(head("Profils et groupes", "Un profil = un poste dans un service : ses groupes d'annuaire et son pack matériel. Modifier un profil le remet « à valider ».",
      ecrire ? h("button", { class: "btn primary", onclick: () => editer(null, groupes, depts, modeles) }, icon("new", 16), "Nouveau profil") : null),
    card("Profils métier", table([
      { label: "Poste", cell: (p) => h("div", {}, h("div", { class: "strong" }, p.libelle_poste), h("div", { class: "faint small" }, p.departement)) },
      { label: "Groupes", cell: (p) => h("div", { class: "row" }, p.groupes.map((g) => tag(g.libelle, g.sensible ? "warn" : ""))) },
      { label: "Pack", cell: (p) => p.pack.map((id) => modeles.find((m) => m.id === id)).filter(Boolean).map((m) => `${m.reference}`).join(", ") || "—", cls: "hide-m" },
      { label: "Validation", cell: (p) => p.valide_par_it ? tag("Validé", "ok") : session.can("profils:validate") ? h("button", { class: "btn small primary", onclick: async (e) => {
          try { await busy(e.currentTarget, post(`/gestion/api/profils/${p.id}/valider`, {}, { stepup: String(p.id), why: p.libelle_poste })); location.reload(); }
          catch (err) { if (!(err instanceof ApiError && err.status === 499)) toast(err.message, "bad"); } } }, icon("face", 14), "Valider") : tag("À valider", "warn") },
      { label: "", cell: (p) => ecrire ? h("button", { class: "btn small", onclick: () => editer(p, groupes, depts, modeles) }, "Modifier") : "" },
    ], profils), null, "flush"),
    card("Groupes de l'annuaire", table([
      { label: "Groupe", cell: (g) => h("div", {}, h("div", { class: "strong" }, g.libelle), h("div", { class: "faint small mono" }, g.dn)) },
      { label: "Membres", cell: (g) => String(g.membres), cls: "num" },
      { label: "", cell: (g) => g.interdit ? tag("Interdit : jamais accordé", "bad") : g.sensible ? tag("Sensible", "warn") : tag("Standard", "") },
    ], groupes), ecrire ? h("button", { class: "btn small", onclick: nouveauGroupe }, icon("new", 14), "Déclarer un groupe") : null, "flush"),
    note("Les groupes à privilèges (Domain Admins, Enterprise Admins, Administrators…) sont interdits à trois niveaux : l'application, la base de données et le connecteur. Le compte de service n'a de toute façon aucun droit dessus.", "", "face"));
}

async function editer(p, groupes, depts, modeles) {
  const poste = h("input", { required: true, maxlength: 80, value: p?.libelle_poste || "" });
  const dept = h("select", {}, depts.map((d) => h("option", { value: d.id, selected: p?.id_dept === d.id }, d.nom)));
  const gs = groupes.filter((g) => !g.interdit).map((g) => [h("input", { type: "checkbox", value: g.id, checked: p?.groupes.some((x) => x.id === g.id) }), g]);
  const ms = modeles.map((m) => [h("input", { type: "checkbox", value: m.id, checked: p?.pack.includes(m.id) }), m]);
  const ok = await dialog((close) => [h("h2", {}, p ? `Modifier ${p.libelle_poste}` : "Nouveau profil"),
    h("div", { class: "form" }, h("div", { class: "form-row" }, field("Poste", poste), field("Service", dept)),
      h("h3", {}, "Groupes accordés"), h("div", { class: "stack" }, gs.map(([c, g]) => h("label", { class: "check" }, c, g.libelle, g.sensible ? [" ", tag("sensible", "warn")] : null))),
      ms.length ? [h("h3", {}, "Pack matériel"), h("div", { class: "stack" }, ms.map(([c, m]) => h("label", { class: "check" }, c, `${m.fabricant} ${m.reference} (${TYPES[m.type_materiel]})`)))] : null),
    note("Après enregistrement, l'informatique doit valider le profil (code + visage) avant qu'il serve.", "", "face"),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        const corps = { libelle_poste: poste.value, id_dept: Number(dept.value), groupes: gs.filter(([c]) => c.checked).map(([c]) => Number(c.value)),
          pack: ms.filter(([c]) => c.checked).map(([c]) => Number(c.value)) };
        try { await busy(ev.currentTarget, p ? put(`/gestion/api/profils/${p.id}`, corps) : post("/gestion/api/profils", corps)); close(true); } catch (err) { toast(err.message, "bad"); }
      } }, "Enregistrer"))], { wide: true });
  if (ok) location.reload();
}

async function nouveauGroupe() {
  const dn = h("input", { required: true, maxlength: 255, placeholder: "CN=GG-Nom,OU=Groupes,OU=Vigil,DC=vigil,DC=local" });
  const lib = h("input", { required: true, maxlength: 120 }), sens = h("input", { type: "checkbox" });
  const ok = await dialog((close) => [h("h2", {}, "Déclarer un groupe de l'annuaire"),
    h("div", { class: "form" }, field("Nom distinctif (DN)", dn), field("Libellé", lib), h("label", { class: "check" }, sens, "Sensible : l'informatique approuve chaque attribution")),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { const r = await busy(ev.currentTarget, post("/gestion/api/groupes", { dn: dn.value.trim(), libelle: lib.value, sensible: sens.checked }));
              if (r.interdit) toast("Groupe à privilèges : enregistré comme INTERDIT, il ne sera jamais accordé.", "bad"); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Déclarer"))]);
  if (ok) location.reload();
}

// ---------------------------------------------------------------- écarts annuaire ↔ RH
const ECART = { groupe_interdit: ["Groupe à privilèges", "bad"], parti_mais_actif: ["Parti mais actif", "bad"], compte_orphelin: ["Compte sans fiche RH", "bad"],
  groupe_hors_profil: ["Accès hors profil", "warn"], compte_manquant: ["Compte manquant", "info"] };

export async function ecartsPage(main) {
  const [ouverts, etat] = await Promise.all([get("/gestion/api/ecarts"), get("/gestion/api/annuaire/etat")]);
  main.append(head("Écarts de l'annuaire", "Chaque relevé compare l'annuaire réel aux fiches RH et aux profils. Rien n'est corrigé tout seul : une personne décide.",
      h("button", { class: "btn", onclick: async (e) => { await busy(e.currentTarget, post("/gestion/api/annuaire/releve")); toast("Relevé demandé au connecteur (moins d'une minute).", "ok"); } }, icon("restore", 16), "Relever maintenant")),
    h("div", { class: "grid g4" },
      kpi("Écarts ouverts", String(ouverts.length), "", "diffs", ouverts.length ? "warn" : "ok"),
      kpi("Critiques", String(ouverts.filter((e) => ECART[e.type_ecart]?.[1] === "bad").length), "Privilèges, comptes fantômes", "bang", ouverts.some((e) => ECART[e.type_ecart]?.[1] === "bad") ? "bad" : "ok"),
      kpi("Connecteur vu", etat.connecteur_vu_le ? quand(etat.connecteur_vu_le) : "jamais", "Il interroge Vigil toutes les 10 s", "swap", etat.connecteur_vu_le ? "ok" : "bad"),
      kpi("Étapes en attente", String(etat.etapes_en_attente), "Pour l'annuaire", "clock")),
    card(null, table([
      { label: "Type", cell: (e) => tag(...(ECART[e.type_ecart] || [e.type_ecart, ""])) },
      { label: "Compte", cell: (e) => h("div", {}, h("div", { class: "mono strong" }, e.login_ad), e.personne ? h("div", { class: "faint small" }, e.personne) : null) },
      { label: "Détail", cell: (e) => h("span", { class: "small" }, e.detail) },
      { label: "Trouvé", cell: (e) => quand(e.trouve_le), cls: "nowrap hide-m" },
      { label: "", cell: (e) => session.can("acces:approve") ? h("button", { class: "btn small", onclick: async (ev) => {
          if (!(await confirmDialog("Marquer comme traité ?", "Confirmez que l'écart a été corrigé dans l'annuaire (ou qu'il est justifié)."))) return;
          await busy(ev.currentTarget, post(`/gestion/api/ecarts/${e.id}/traiter`)); location.reload(); } }, "Traité") : "" },
    ], ouverts, { empty: "Aucun écart : l'annuaire correspond aux fiches RH." }), null, "flush"));
}
