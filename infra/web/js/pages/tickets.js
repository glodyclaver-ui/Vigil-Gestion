// Support : tickets avec délai selon la priorité (SLA), escalade, ouverture depuis le QR d'un équipement.
import { get, post, session } from "../api.js";
import { params } from "../app.js";
import { busy, card, field, h, icon, kpi, note, table, tag, toast } from "../dom.js";
import { crumbs, head, prioTag, quand, TICKET, ticketTag } from "../commun.js";

function delai(t) {
  if (["resolu", "clos"].includes(t.statut)) return tag(t.date_cloture && t.echeance_sla && t.date_cloture <= t.echeance_sla ? "Dans le délai" : "Clôturé", "ok");
  const m = Number(t.minutes_restantes);
  const txt = (x) => (Math.abs(x) >= 1440 ? `${Math.round(Math.abs(x) / 1440)} j` : Math.abs(x) >= 60 ? `${Math.floor(Math.abs(x) / 60)} h ${String(Math.abs(x) % 60).padStart(2, "0")}` : `${Math.abs(x)} min`);
  if (m < 0) return tag(`Hors délai de ${txt(m)}`, "bad");
  return tag(`Reste ${txt(m)}`, t.a_escalader ? "warn" : "info");
}

export async function ticketsListe(main) {
  const support = session.can("tickets:read");
  const p = params();
  const filtre = p.get("vue") || "ouverts";
  const vues = support ? [["ouverts", "Ouverts"], ["miens", "Assignés à moi"], ["tous", "Tous"]] : [["ouverts", "En cours"], ["tous", "Tous"]];
  const qs = filtre === "ouverts" ? "?statut=ouverts" : filtre === "miens" ? "?statut=ouverts&miens=true" : "";
  const [rows, syn, sla] = await Promise.all([get(`/gestion/api/tickets${qs}`), support ? get("/gestion/api/tickets/synthese") : null, get("/gestion/api/tickets/sla")]);
  const dur = (m) => (m >= 1440 ? `${m / 1440} j` : `${m / 60} h`);
  main.append(head(support ? "Tickets" : "Mes demandes au support", `Délais : ${sla.map((s) => `${s.priorite} ${dur(s.delai_minutes)}`).join(" · ")}.`,
      h("a", { class: "btn primary", href: "#/tickets/nouveau" }, icon("new", 16), "Nouveau ticket")),
    support ? h("div", { class: "grid g4" },
      kpi("Ouverts", String(syn.ouverts || 0), "", "ticket"), kpi("Hors délai", String(syn.en_retard || 0), "À traiter en priorité", "clock", syn.en_retard ? "bad" : "ok"),
      kpi("Non assignés", String(syn.non_assignes || 0), "Personne ne s'en occupe", "bang", syn.non_assignes ? "warn" : ""),
      kpi("Délais respectés", syn.respect_sla_pct === null ? "—" : `${syn.respect_sla_pct} %`, "Sur les tickets clôturés", "check")) : null,
    h("div", { class: "seg", role: "tablist" }, vues.map(([k, l]) => h("a", { href: `#/tickets?vue=${k}`, role: "tab", "aria-selected": k === filtre ? "true" : "false", class: k === filtre ? "on" : "" }, l))),
    card(null, table([
      { label: "N°", cell: (t) => h("span", { class: "mono" }, `#${t.id}`), cls: "hide-m" },
      { label: "Ticket", cell: (t) => h("div", {}, h("div", { class: "strong" }, t.titre), h("div", { class: "faint small" }, t.createur, t.equipement ? ` · ${t.equipement}` : "", t.ouvert_par_qr ? " · via QR" : "")) },
      { label: "Priorité", cell: (t) => prioTag(t.priorite) },
      { label: "État", cell: (t) => ticketTag(t.statut) },
      { label: "Délai", cell: delai },
      { label: "Technicien", cell: (t) => t.technicien || h("span", { class: "faint" }, "—"), cls: "hide-m" },
    ], rows, { onRow: (t) => (location.hash = `#/tickets/${t.id}`), empty: "Aucun ticket." }), null, "flush"));
}

export async function ticketNouveau(main) {
  const p = params();
  const moi = await get("/gestion/api/moi");
  const titre = h("input", { required: true, maxlength: 160, placeholder: "Ex. : l'écran reste noir au démarrage" });
  const desc = h("textarea", { required: true, maxlength: 5000, placeholder: "Que se passe-t-il ? Depuis quand ? Un message d'erreur ?" });
  const prio = h("select", {}, h("option", { value: "mineure" }, "Mineure — gênant, je peux travailler"), h("option", { value: "majeure", selected: true }, "Majeure — je suis bloqué en partie"),
    h("option", { value: "critique" }, "Critique — plus rien ne fonctionne / plusieurs personnes"));
  const eqs = moi.equipements || [];
  const code = p.get("equipement") || "";
  const equip = h("select", {}, h("option", { value: "" }, "— Aucun en particulier —"),
    eqs.map((e) => h("option", { value: e.code_court, selected: e.code_court === code }, `${e.fabricant} ${e.reference} (${e.code_court})`)),
    code && !eqs.some((e) => e.code_court === code) ? h("option", { value: code, selected: true }, code) : null);
  const msg = h("div", { "aria-live": "polite" });
  const form = h("form", { class: "form", onsubmit: async (ev) => {
    ev.preventDefault(); msg.replaceChildren();
    try {
      const r = await busy(form.querySelector("button[type=submit]"), post("/gestion/api/tickets", { titre: titre.value, description: desc.value, priorite: prio.value,
        equipement: equip.value || null, ouvert_par_qr: p.get("qr") === "1" }));
      toast("Ticket ouvert : le support est prévenu.", "ok"); location.hash = `#/tickets/${r.id}`;
    } catch (err) { msg.append(note(err.message, "bad")); }
  } }, field("Titre", titre), field("Description", desc, "Texte simple : rien n'est interprété (pas de HTML)."),
    h("div", { class: "form-row" }, field("Priorité", prio), field("Équipement concerné", equip)), msg,
    h("div", { class: "row" }, h("button", { class: "btn primary", type: "submit" }, icon("send", 16), "Envoyer au support")));
  main.append(crumbs(["Tickets", "#/tickets"], "Nouveau"), head("Signaler un problème", p.get("qr") === "1" ? "Ouvert depuis l'étiquette de l'équipement." : ""),
    h("div", { class: "grid g21" }, card(null, form), card("Les délais", h("ul", { class: "timeline" },
      h("li", {}, tag("Critique", "bad"), h("div", {}, "Prise en charge et résolution sous 4 h")),
      h("li", {}, tag("Majeure", "warn"), h("div", {}, "Sous 1 jour")), h("li", {}, tag("Mineure", "info"), h("div", {}, "Sous 3 jours"))))));
}

async function envoyerPiece(id, fichier) {
  const fd = new FormData();
  fd.append("fichier", fichier);
  const res = await fetch(`/gestion/api/tickets/${id}/pieces`, { method: "POST", body: fd, headers: { Authorization: `Bearer ${session.token}` }, credentials: "same-origin" });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.detail || "Envoi refusé.");
  return data;
}

async function telecharger(id, p) {
  const res = await fetch(`/gestion/api/tickets/${id}/pieces/${p.id}`, { headers: { Authorization: `Bearer ${session.token}` }, credentials: "same-origin" });
  if (!res.ok) { toast((await res.json().catch(() => ({}))).detail || "Téléchargement refusé.", "bad"); return; }
  const url = URL.createObjectURL(await res.blob());
  const a = h("a", { href: url, download: p.nom_affiche });
  document.body.append(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(url), 2000);
}

export async function ticketFiche(main, id) {
  const t = await get(`/gestion/api/tickets/${id}`);
  const support = session.can("tickets:work");
  const ferme = t.statut === "clos";
  const suivants = { ouvert: ["en_cours", "en_attente", "resolu"], en_cours: ["en_attente", "resolu"], en_attente: ["en_cours", "resolu"], resolu: ["clos", "en_cours"], clos: [] }[t.statut]
    .filter((s) => support || s === "clos" || (t.statut === "resolu" && s === "en_cours"));
  const com = h("textarea", { maxlength: 2000, placeholder: "Votre message", "aria-label": "Commentaire" });
  const fichier = h("input", { type: "file", accept: "image/png,image/jpeg,application/pdf,text/plain", "aria-label": "Pièce jointe" });
  main.append(crumbs(["Tickets", "#/tickets"], `#${t.id}`),
    head(t.titre, `Ouvert par ${t.createur} · ${quand(t.date_creation)}${t.equipement ? ` · ${t.equipement}` : ""}`,
      support && !ferme && !t.technicien ? h("button", { class: "btn primary", onclick: async (e) => { await busy(e.currentTarget, post(`/gestion/api/tickets/${id}/prendre`)); location.reload(); } }, icon("tool", 16), "Je le prends") : null,
      suivants.map((s) => h("button", { class: "btn", onclick: async (e) => {
        try { await busy(e.currentTarget, post(`/gestion/api/tickets/${id}/statut`, { statut: s, commentaire: com.value || null })); location.reload(); } catch (err) { toast(err.message, "bad"); }
      } }, s === "clos" ? "Clore" : s === "en_cours" && t.statut === "resolu" ? "Rouvrir" : TICKET[s][0]))),
    h("div", { class: "grid g4" }, h("div", { class: "card kpi" }, h("div", { class: "label" }, "Priorité"), prioTag(t.priorite)),
      h("div", { class: "card kpi" }, h("div", { class: "label" }, "État"), ticketTag(t.statut)),
      h("div", { class: "card kpi" }, h("div", { class: "label" }, "Délai"), delai(t), h("div", { class: "hint" }, `Échéance ${quand(t.echeance_sla)}`)),
      h("div", { class: "card kpi" }, h("div", { class: "label" }, "Technicien"), h("div", {}, t.technicien || "Pas encore assigné"))),
    t.a_escalader && !["resolu", "clos"].includes(t.statut) ? note("Ce ticket approche de son échéance : il est remonté au responsable du support.", "warn") : null,
    h("div", { class: "grid g21" },
      h("div", { class: "stack" },
        card("Description", h("p", { class: "texte" }, t.description)),
        card("Échanges", h("div", { class: "stack" },
          t.commentaires.length ? h("ul", { class: "timeline" }, t.commentaires.map((c) => h("li", {}, icon("chat", 18),
            h("div", {}, h("div", { class: "muted small" }, `${c.auteur} · ${quand(c.le)}`), h("p", { class: "texte" }, c.texte))))) : h("p", { class: "muted" }, "Aucun échange pour l'instant."),
          ferme ? null : h("div", { class: "stack" }, com, h("div", { class: "row" }, h("button", { class: "btn", onclick: async (e) => {
            if (!com.value.trim()) return;
            try { await busy(e.currentTarget, post(`/gestion/api/tickets/${id}/commentaires`, { texte: com.value })); location.reload(); } catch (err) { toast(err.message, "bad"); }
          } }, icon("send", 16), "Envoyer")))))),
      card("Pièces jointes", h("div", { class: "stack" },
        t.pieces.length ? h("ul", { class: "timeline" }, t.pieces.map((p) => h("li", {}, icon("clip", 18), h("div", {},
          p.analyse_av === "saine" ? h("a", { href: "#", onclick: (e) => { e.preventDefault(); telecharger(id, p); } }, p.nom_affiche) : h("span", {}, p.nom_affiche),
          h("div", { class: "small" }, p.analyse_av === "saine" ? tag("Vérifiée", "ok") : p.analyse_av === "infectee" ? tag("Bloquée", "bad") : tag("En attente d'analyse antivirus", "warn")))))) :
          h("p", { class: "muted" }, "Aucune."),
        ferme ? null : h("div", { class: "stack" }, fichier, h("button", { class: "btn small", onclick: async (e) => {
          if (!fichier.files[0]) return;
          try { await busy(e.currentTarget, envoyerPiece(id, fichier.files[0])); toast("Pièce jointe ajoutée.", "ok"); location.reload(); } catch (err) { toast(err.message, "bad"); }
        } }, icon("clip", 16), "Joindre (PNG, JPEG, PDF, texte · 10 Mo)"),
          h("p", { class: "faint small" }, "Le type est vérifié sur le contenu ; les images sont nettoyées ; les PDF attendent l'antivirus."))))));
}
