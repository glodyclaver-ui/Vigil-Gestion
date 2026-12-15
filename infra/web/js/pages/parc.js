// Parc : équipements (cycle de vie, attributions, étiquettes QR), commandes et réception.
import { ApiError, get, post, session } from "../api.js";
import { busy, card, dialog, field, h, icon, kpi, note, table, tag, toast } from "../dom.js";
import { crumbs, euros, head, jour, quand, STATUTS, statutTag, TYPES, prioTag, ticketTag } from "../commun.js";

const ETATS = [["neuf", "Neuf"], ["bon", "Bon état"], ["use", "Usé"], ["abime", "Abîmé"]];
const opt = (pairs, cur) => pairs.map(([v, l]) => h("option", { value: v, selected: v === cur }, l));

// ---------------------------------------------------------------- liste
export async function parcListe(main) {
  const p = new URLSearchParams(location.hash.split("?")[1] || "");
  const statut = h("select", { "aria-label": "Statut" }, h("option", { value: "" }, "Tous (hors rebut)"), opt(Object.entries(STATUTS).map(([k, v]) => [k, v[0]]), p.get("statut") || ""));
  const type = h("select", { "aria-label": "Type" }, h("option", { value: "" }, "Tous les types"), opt(Object.entries(TYPES), p.get("type") || ""));
  const q = h("input", { type: "search", placeholder: "Code, n° de série, nom, modèle…", value: p.get("q") || "", "aria-label": "Rechercher" });
  const garantie = h("label", { class: "check" }, h("input", { type: "checkbox", checked: p.has("garantie") }), "Garantie qui finit dans 90 jours");
  const zone = h("div");
  async function charger() {
    const qs = new URLSearchParams();
    if (statut.value) qs.set("statut", statut.value);
    if (type.value) qs.set("type", type.value);
    if (q.value.trim()) qs.set("q", q.value.trim());
    if (garantie.firstChild.checked) qs.set("garantie_jours", "90");
    const rows = await get(`/gestion/api/equipements?${qs}`);
    zone.replaceChildren(card(`${rows.length} équipement(s)`, table([
      { label: "Code", cell: (e) => h("span", { class: "mono strong" }, e.code) },
      { label: "Matériel", cell: (e) => h("div", {}, h("div", {}, `${e.fabricant} ${e.reference}`), h("div", { class: "faint small" }, TYPES[e.type_materiel], e.hostname ? ` · ${e.hostname}` : "")) },
      { label: "Statut", cell: (e) => statutTag(e.statut) },
      { label: "Détenteur", cell: (e) => e.detenteur || h("span", { class: "faint" }, e.emplacement || "—") },
      { label: "Garantie", cell: (e) => h("span", { class: new Date(e.fin_garantie) < new Date(Date.now() + 90 * 864e5) ? "warn" : "" }, jour(e.fin_garantie)), cls: "hide-m nowrap" },
      { label: "Valeur", cell: (e) => euros(e.valeur_residuelle_ht), cls: "num hide-m" },
      { label: "Disque", cell: (e) => ["portable", "fixe", "serveur"].includes(e.type_materiel) ? (e.disque_chiffre ? tag("Chiffré", "ok") : tag("En clair", "warn")) : "", cls: "hide-m" },
    ], rows, { onRow: (e) => (location.hash = `#/parc/equipement/${e.code}`), empty: "Aucun équipement ne correspond." }), null, "flush"));
  }
  let t;
  q.addEventListener("input", () => { clearTimeout(t); t = setTimeout(charger, 250); });
  for (const el of [statut, type, garantie.firstChild]) el.addEventListener("change", charger);
  main.append(head("Équipements", "Du bon de commande au rebut : chaque changement est tracé.",
      session.can("parc:write") ? h("a", { class: "btn primary", href: "#/parc/nouveau" }, icon("new", 16), "Ajouter au parc") : null),
    h("div", { class: "filters" }, field("Statut", statut), field("Type", type), field("Recherche", q), garantie), zone);
  await charger();
}

// ---------------------------------------------------------------- fiche
async function etiquette(code) {
  const res = await fetch(`/gestion/api/equipements/${code}/etiquette.svg`, { headers: { Authorization: `Bearer ${session.token}` }, credentials: "same-origin" });
  if (!res.ok) return null;
  return URL.createObjectURL(await res.blob());
}

export async function parcFiche(main, code) {
  const e = await get(`/gestion/api/equipements/${code}`);
  const ecrire = session.can("parc:write");
  const url = await etiquette(code);
  const img = url ? h("img", { src: url, alt: `Étiquette QR de ${code}` }) : null;
  const actions = [];
  if (ecrire && ["en_stock", "maintenance"].includes(e.statut)) actions.push(h("button", { class: "btn primary", onclick: () => attribuer(e) }, icon("badge", 16), "Attribuer"));
  if (ecrire && ["attribue", "attente_restitution"].includes(e.statut)) actions.push(h("button", { class: "btn primary", onclick: () => restituer(e) }, icon("restore", 16), "Restitution"));
  if (ecrire && e.statut !== "rebut") actions.push(h("button", { class: "btn", onclick: () => changerStatut(e) }, icon("tool", 16), "Changer le statut"));
  if (session.can("tickets:open") || session.can("tickets:work")) actions.push(h("a", { class: "btn", href: `#/tickets/nouveau?equipement=${code}` }, icon("ticket", 16), "Ouvrir un ticket"));
  const actuelle = e.attributions.find((a) => !a.date_fin);
  main.append(crumbs(["Équipements", "#/parc"], code),
    head(`${e.fabricant} ${e.reference}`, `${TYPES[e.type_materiel]} · n° de série ${e.num_serie}${e.hostname ? ` · ${e.hostname}` : ""}`, ...actions),
    h("div", { class: "grid g4" },
      kpi("Statut", statutTag(e.statut), actuelle ? `Chez ${actuelle.personne}` : e.emplacement || "", "box"),
      kpi("Fin de garantie", jour(e.fin_garantie), e.jours_avant_fin_garantie === null ? "" : e.jours_avant_fin_garantie < 0 ? "Expirée" : `Dans ${e.jours_avant_fin_garantie} jour(s)`, "clock",
        e.jours_avant_fin_garantie !== null && e.jours_avant_fin_garantie < 90 ? "warn" : ""),
      kpi("Valeur résiduelle", euros(e.valeur_residuelle_ht), `Achat ${euros(e.prix_achat_ht)} HT · ${e.duree_amortissement_mois} mois`, "cart"),
      kpi("Disque", e.disque_chiffre ? "Chiffré" : "En clair", e.disque_chiffre ? "BitLocker / FileVault" : "À chiffrer avant attribution", "disk", e.disque_chiffre ? "ok" : "warn")),
    h("div", { class: "grid g21" },
      h("div", { class: "stack" },
        card("Attributions", table([
          { label: "Salarié", cell: (a) => a.personne_id && session.can("personnes:read") ? h("a", { href: `#/personnes/${a.personne_id}` }, a.personne) : a.personne },
          { label: "Du", cell: (a) => jour(a.date_debut), cls: "nowrap" },
          { label: "Au", cell: (a) => a.date_fin ? jour(a.date_fin) : tag("En cours", "ok"), cls: "nowrap" },
          { label: "État remis", cell: (a) => ETATS.find((x) => x[0] === a.etat_remise)?.[1] || a.etat_remise },
          { label: "Bon signé", cell: (a) => a.bon_remise_signe ? tag("Oui", "ok") : tag("Non", "warn"), cls: "hide-m" },
        ], e.attributions, { empty: "Jamais attribué." }), null, "flush"),
        card("Historique du cycle de vie", h("ul", { class: "timeline" }, e.historique.map((x) => h("li", {}, icon("clock", 18),
          h("div", {}, h("div", {}, x.ancien_statut ? [statutTag(x.ancien_statut), " → "] : null, statutTag(x.nouveau_statut)),
            h("div", { class: "muted small" }, `${quand(x.le)} · ${x.par}${x.motif ? ` · ${x.motif}` : ""}${x.certificat_effacement ? ` · certificat ${x.certificat_effacement}` : ""}`)))))),
        e.tickets.length ? card("Tickets", table([
          { label: "Ticket", cell: (t) => h("a", { href: `#/tickets/${t.id}` }, t.titre) },
          { label: "Priorité", cell: (t) => prioTag(t.priorite) }, { label: "État", cell: (t) => ticketTag(t.statut) },
        ], e.tickets), null, "flush") : null),
      h("div", { class: "stack" },
        card("Étiquette", h("div", { class: "qr-box" }, img, h("div", { class: "stack" },
          h("div", { class: "mono strong" }, code), h("p", { class: "muted small" }, "Le QR mène à une adresse aléatoire : il ne révèle ni le numéro de série ni le détenteur. Scanner exige d'être connecté."),
          url ? h("a", { class: "btn small", href: url, download: `etiquette-${code}.svg` }, icon("print", 16), "Télécharger pour impression") : null))),
        card("Fiche", h("dl", { class: "dl" },
          h("dt", {}, "Commande"), h("dd", {}, e.commande ? `${e.commande} · ${e.fournisseur}` : "—"),
          h("dt", {}, "Achat"), h("dd", {}, jour(e.date_achat)),
          h("dt", {}, "Emplacement"), h("dd", {}, e.emplacement || "—"),
          h("dt", {}, "Vu sur le réseau"), h("dd", {}, e.vu_sur_reseau ? `${e.vu_sur_reseau} (${quand(e.vu_le)})` : "— (Vigil Suite)"))),
        e.licences.length ? card("Logiciels installés (licences par poste)", h("ul", { class: "timeline" }, e.licences.map((l) => h("li", {}, icon("key", 18), l.logiciel)))) : null)));
  return () => url && URL.revokeObjectURL(url);
}

async function choisirPersonne() {
  const personnes = await get("/gestion/api/personnes");
  const sel = h("select", { required: true, "aria-label": "Salarié" }, h("option", { value: "" }, "— Choisir —"),
    personnes.filter((p) => p.statut_ad !== "parti").map((p) => h("option", { value: p.id }, `${p.nom} ${p.prenom} · ${p.matricule} · ${p.departement}`)));
  return sel;
}

async function attribuer(e) {
  const qui = await choisirPersonne();
  const etat = h("select", {}, opt(ETATS, "bon"));
  const bon = h("input", { type: "checkbox" });
  const com = h("input", { maxlength: 255 });
  const ok = await dialog((close) => [h("h2", {}, `Attribuer ${e.code}`),
    h("div", { class: "form" }, field("Bénéficiaire", qui), field("État à la remise", etat), field("Commentaire", com),
      h("label", { class: "check" }, bon, "Bon de remise signé par le salarié")),
    e.disque_chiffre || !["portable", "fixe"].includes(e.type_materiel) ? null : note("Le disque n'est pas chiffré : chiffrez-le avant la remise.", "warn"),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        if (!qui.value) { qui.setAttribute("aria-invalid", "true"); return; }
        try { await busy(ev.currentTarget, post(`/gestion/api/equipements/${e.code}/attribuer`, { personne: qui.value, etat_remise: etat.value, bon_remise_signe: bon.checked, commentaire: com.value || null })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Attribuer"))]);
  if (ok) { toast("Équipement attribué.", "ok"); location.reload(); }
}

async function restituer(e) {
  const etat = h("select", {}, opt(ETATS, "bon"));
  const com = h("input", { maxlength: 255, placeholder: "Ex. : rayure sur le capot" });
  const ok = await dialog((close) => [h("h2", {}, `Restitution de ${e.code}`),
    h("div", { class: "form" }, field("État constaté", etat, "« Abîmé » envoie l'équipement en maintenance."), field("Commentaire", com)),
    note("Avant toute réattribution : effacement sécurisé des disques.", "", "disk"),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try { await busy(ev.currentTarget, post(`/gestion/api/equipements/${e.code}/restituer`, { etat: etat.value, commentaire: com.value || null })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Enregistrer le retour"))]);
  if (ok) { toast("Restitution enregistrée.", "ok"); location.reload(); }
}

const SUIVANTS = { commande: ["en_stock"], en_stock: ["maintenance", "perdu_vole"], attribue: ["maintenance", "perdu_vole"],
  attente_restitution: ["perdu_vole"], maintenance: ["en_stock", "rebut"], perdu_vole: ["en_stock"] };

async function changerStatut(e) {
  const choix = SUIVANTS[e.statut] || [];
  if (!choix.length) { toast("Aucun changement possible depuis ce statut.", "bad"); return; }
  const sel = h("select", {}, opt(choix.map((c) => [c, STATUTS[c][0]]), choix[0]));
  const motif = h("input", { maxlength: 255 });
  const cert = h("input", { maxlength: 120, placeholder: "N° du certificat d'effacement" });
  const zoneCert = field("Certificat d'effacement des disques", cert, "Obligatoire pour la mise au rebut.");
  const majCert = () => { zoneCert.hidden = sel.value !== "rebut"; };
  sel.addEventListener("change", majCert); majCert();
  const ok = await dialog((close) => [h("h2", {}, `Statut de ${e.code}`),
    h("div", { class: "form" }, field("Nouveau statut", sel), field("Motif", motif), zoneCert),
    note("La mise au rebut est définitive : elle demande votre code et votre visage.", "", "face"),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        try {
          await busy(ev.currentTarget, post(`/gestion/api/equipements/${e.code}/statut`, { statut: sel.value, motif: motif.value || null, certificat_effacement: cert.value || null },
            { stepup: e.code, why: `${e.fabricant} ${e.reference} (${e.code})` }));
          close(true);
        } catch (err) { if (!(err instanceof ApiError && err.status === 499)) toast(err.message, "bad"); }
      } }, "Enregistrer"))]);
  if (ok) { toast("Statut mis à jour.", "ok"); location.reload(); }
}

// ---------------------------------------------------------------- ajout au parc
export async function parcNouveau(main) {
  const modeles = await get("/gestion/api/modeles");
  const modele = h("select", { required: true }, h("option", { value: "" }, "— Choisir —"), modeles.map((m) => h("option", { value: m.id }, `${m.fabricant} ${m.reference} (${TYPES[m.type_materiel]})`)));
  const serie = h("input", { required: true, maxlength: 60, pattern: "[A-Za-z0-9._/\\-]+" });
  const date = h("input", { type: "date", required: true, value: new Date().toISOString().slice(0, 10) });
  const prix = h("input", { type: "number", min: 0, step: "0.01", required: true });
  const empl = h("input", { maxlength: 120, value: "Réserve DSI" });
  const host = h("input", { maxlength: 63, pattern: "[A-Za-z0-9\\-]*" });
  const chiffre = h("input", { type: "checkbox", checked: true });
  const msg = h("div", { "aria-live": "polite" });
  const form = h("form", { class: "form", onsubmit: async (ev) => {
    ev.preventDefault(); msg.replaceChildren();
    try {
      const r = await busy(form.querySelector("button[type=submit]"), post("/gestion/api/equipements", { id_modele: Number(modele.value), num_serie: serie.value.trim(),
        date_achat: date.value, prix_achat_ht: prix.value, emplacement: empl.value || null, hostname: host.value || "", disque_chiffre: chiffre.checked }));
      toast(`Équipement ${r.code} ajouté : imprimez son étiquette.`, "ok");
      location.hash = `#/parc/equipement/${r.code}`;
    } catch (err) { msg.append(note(err.message, "bad")); }
  } }, h("div", { class: "form-row" }, field("Modèle", modele), field("N° de série", serie)),
    h("div", { class: "form-row" }, field("Date d'achat", date), field("Prix d'achat HT (€)", prix)),
    h("div", { class: "form-row" }, field("Emplacement", empl), field("Nom réseau (facultatif)", host)),
    h("label", { class: "check" }, chiffre, "Disque chiffré"), msg,
    h("div", { class: "row" }, h("button", { class: "btn primary", type: "submit" }, icon("new", 16), "Ajouter et générer l'étiquette")));
  const mf = h("input", { required: true, maxlength: 60, placeholder: "Fabricant" }), mr = h("input", { required: true, maxlength: 80, placeholder: "Référence" });
  const mt = h("select", {}, opt(Object.entries(TYPES), "portable")), mg = h("input", { type: "number", min: 0, max: 120, value: 36 });
  main.append(crumbs(["Équipements", "#/parc"], "Ajouter"), head("Ajouter un équipement", "Il entre « en stock » ; le code court et le QR sont générés aléatoirement."),
    h("div", { class: "grid g21" }, card(null, form),
      card("Nouveau modèle", h("form", { class: "form", onsubmit: async (ev) => {
        ev.preventDefault();
        try { await post("/gestion/api/modeles", { fabricant: mf.value, reference: mr.value, type_materiel: mt.value, duree_garantie_mois: Number(mg.value) });
              toast("Modèle ajouté.", "ok"); location.reload(); } catch (err) { toast(err.message, "bad"); }
      } }, field("Fabricant", mf), field("Référence", mr), field("Type", mt), field("Garantie (mois)", mg), h("button", { class: "btn", type: "submit" }, "Ajouter le modèle")))));
}

// ---------------------------------------------------------------- commandes
export async function parcCommandes(main) {
  const [cmds, modeles] = await Promise.all([get("/gestion/api/commandes"), get("/gestion/api/modeles")]);
  const ecrire = session.can("parc:write");
  main.append(head("Commandes", "Une commande crée ses équipements « commandés » ; la réception les met en stock.",
      ecrire ? h("button", { class: "btn primary", onclick: () => nouvelleCommande(modeles) }, icon("cart", 16), "Nouvelle commande") : null),
    card(null, table([
      { label: "N°", cell: (c) => h("span", { class: "mono strong" }, c.numero) },
      { label: "Fournisseur", cell: (c) => c.fournisseur },
      { label: "Date", cell: (c) => jour(c.date_commande), cls: "nowrap" },
      { label: "Montant HT", cell: (c) => euros(c.montant_ht), cls: "num" },
      { label: "Équipements", cell: (c) => String(c.nb_equipements), cls: "num" },
      { label: "", cell: (c) => Number(c.a_recevoir) ? (ecrire ? h("button", { class: "btn small primary", onclick: async (ev) => {
          const r = await busy(ev.currentTarget, post(`/gestion/api/commandes/${c.id}/reception`, { emplacement: "Réserve DSI" }));
          toast(`${r.recus.length} équipement(s) reçus et mis en stock.`, "ok"); location.reload();
        } }, `Réceptionner (${c.a_recevoir})`) : tag(`${c.a_recevoir} à recevoir`, "info")) : tag("Reçue", "ok") },
    ], cmds), null, "flush"));
}

async function nouvelleCommande(modeles) {
  const numero = h("input", { required: true, maxlength: 30, placeholder: "CMD-2026-001" }), four = h("input", { required: true, maxlength: 120 });
  const date = h("input", { type: "date", value: new Date().toISOString().slice(0, 10) }), montant = h("input", { type: "number", min: 0, step: "0.01" });
  const lignes = h("div", { class: "stack" });
  const ligne = () => lignes.append(h("div", { class: "form-row" },
    h("select", { "aria-label": "Modèle" }, modeles.map((m) => h("option", { value: m.id }, `${m.fabricant} ${m.reference}`))),
    h("input", { "aria-label": "N° de série", placeholder: "N° de série", maxlength: 60 })));
  ligne();
  const ok = await dialog((close) => [h("h2", {}, "Nouvelle commande"),
    h("div", { class: "form" }, h("div", { class: "form-row" }, field("N° de commande", numero), field("Fournisseur", four)),
      h("div", { class: "form-row" }, field("Date", date), field("Montant HT (€)", montant)), h("h3", {}, "Équipements (un par ligne)"), lignes,
      h("button", { class: "btn small", type: "button", onclick: ligne }, icon("new", 14), "Ajouter une ligne")),
    h("div", { class: "dlg-actions" }, h("button", { class: "btn", onclick: () => close() }, "Annuler"),
      h("button", { class: "btn primary", onclick: async (ev) => {
        const ls = [...lignes.children].map((r) => ({ id_modele: Number(r.children[0].value), num_serie: r.children[1].value.trim() })).filter((l) => l.num_serie);
        try { await busy(ev.currentTarget, post("/gestion/api/commandes", { numero: numero.value, fournisseur: four.value, date_commande: date.value, montant_ht: montant.value || "0", lignes: ls })); close(true); }
        catch (err) { toast(err.message, "bad"); }
      } }, "Enregistrer"))], { wide: true });
  if (ok) { toast("Commande enregistrée.", "ok"); location.reload(); }
}
