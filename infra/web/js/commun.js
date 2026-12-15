// Éléments communs des pages de Vigil Gestion.
import { fmt, h, icon, tag } from "./dom.js";

export const head = (title, sub, ...actions) => h("div", { class: "page-head" }, h("div", {}, h("h1", {}, title), sub ? h("p", { class: "sub" }, sub) : null),
  actions.length ? h("div", { class: "row" }, actions) : null);

export const crumbs = (...parts) => h("div", { class: "crumbs" }, parts.flatMap((p, i) => [i ? " / " : null,
  Array.isArray(p) ? h("a", { href: p[1] }, p[0]) : p]));

export const euros = (n) => (n === null || n === undefined ? "—" : Number(n).toLocaleString("fr-FR", { style: "currency", currency: "EUR", maximumFractionDigits: 0 }));
export const jour = (d) => (d ? new Date(d.length === 10 ? d + "T00:00:00" : d).toLocaleDateString("fr-FR") : "—");
export const quand = (d) => (d ? fmt.date(d.endsWith?.("Z") || d.includes("+") ? d : d + "Z") : "—");

export const STATUTS = {
  commande: ["Commandé", "info"], en_stock: ["En stock", "ok"], attribue: ["Attribué", ""], attente_restitution: ["À restituer", "warn"],
  maintenance: ["Maintenance", "warn"], perdu_vole: ["Perdu / volé", "bad"], rebut: ["Rebut", "bad"],
};
export const statutTag = (s) => tag(...(STATUTS[s] || [s, ""]));
export const TYPES = { portable: "Portable", fixe: "Poste fixe", ecran: "Écran", serveur: "Serveur", imprimante: "Imprimante", telephone: "Téléphone", reseau: "Réseau", autre: "Autre" };
export const PRIO = { critique: ["Critique", "bad"], majeure: ["Majeure", "warn"], mineure: ["Mineure", "info"] };
export const prioTag = (p) => tag(...(PRIO[p] || [p, ""]));
export const TICKET = { ouvert: ["Ouvert", "info"], en_cours: ["En cours", ""], en_attente: ["En attente", "warn"], resolu: ["Résolu", "ok"], clos: ["Clos", ""] };
export const ticketTag = (s) => tag(...(TICKET[s] || [s, ""]));
export const DEMANDE = {
  brouillon: ["Brouillon", ""], a_valider: ["À valider (manager)", "warn"], a_approuver_it: ["À approuver (informatique)", "warn"],
  validee: ["Validée", "info"], en_cours: ["En cours", "info"], faite: ["Faite", "ok"], en_erreur: ["En erreur", "bad"], refusee: ["Refusée", "bad"],
};
export const demandeTag = (s) => tag(...(DEMANDE[s] || [s, ""]));
export const TYPE_DEMANDE = { arrivee: "Arrivée", changement: "Changement de poste", depart: "Départ" };
export const ETAPE = {
  creer_compte: "Créer le compte (désactivé)", ajouter_groupes: "Ajouter les groupes du profil", retirer_groupes: "Retirer les groupes",
  preparer_mail: "Préparer l'adresse e-mail", reserver_materiel: "Réserver le matériel du pack", code_activation: "Code d'activation remis par le manager",
  activer_compte: "Activation par le salarié (son code + son mot de passe)", desactiver_compte: "Désactiver le compte", changer_mot_de_passe: "Remplacer le mot de passe",
  fermer_sessions: "Fermer les sessions Vigil", revoquer_licences: "Libérer les licences", transferer_mail: "Transférer les e-mails",
  ticket_restitution: "Ticket de restitution du matériel", couper_vpn: "Couper le VPN",
};
export const ETAT_ETAPE = { a_faire: ["À faire", ""], en_cours: ["En cours", "info"], faite: ["Faite", "ok"], echec: ["Échec", "bad"], abandonnee: ["Abandonnée", "bad"] };

/** Barres horizontales simples (une seule échelle), valeur écrite à côté, accessibles. */
export function barres(items, { libelle = (x) => x.label, valeur = (x) => x.n } = {}) {
  const max = Math.max(1, ...items.map(valeur));
  // largeur posée par le CSSOM (autorisé par la CSP), jamais par un attribut style
  return h("div", { class: "bars", role: "list" }, items.map((x) => {
    const fill = h("span", { class: "bar-fill" });
    fill.style.width = `${Math.round((valeur(x) / max) * 100)}%`;
    return h("div", { class: "bar-row", role: "listitem" }, h("span", { class: "bar-label" }, libelle(x)),
      h("span", { class: "bar-track" }, fill), h("span", { class: "bar-val" }, String(valeur(x))));
  }));
}

export const vide = (texte, ic = "check") => h("div", { class: "empty" }, icon(ic, 22), h("p", {}, texte));
