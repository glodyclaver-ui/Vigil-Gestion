// Premier jour : le nouvel arrivant active sa session Windows avec le code remis par son manager.
// Page publique (il n'a encore aucun compte). Le mot de passe part en HTTPS et est scellé aussitôt
// pour le connecteur : Vigil Gestion ne peut pas le relire et ne le garde pas.
import { ApiError, post } from "../api.js";
import { clear, faceHero, field, h, icon, note } from "../dom.js";

export async function activationPage(root) {
  const ident = h("input", { required: true, autocomplete: "username", placeholder: "prenom.nom", maxlength: 20, autocapitalize: "none" });
  const code = h("input", { required: true, autocomplete: "off", placeholder: "XXXX-XXXX", maxlength: 9, autocapitalize: "characters", class: "mono" });
  const mdp = h("input", { type: "password", required: true, autocomplete: "new-password", minlength: 12, maxlength: 128 });
  const mdp2 = h("input", { type: "password", required: true, autocomplete: "new-password", minlength: 12, maxlength: 128 });
  const msg = h("div", { "aria-live": "polite" });
  const btn = h("button", { class: "btn primary big", type: "submit" }, icon("key", 18), "Activer ma session");
  const form = h("form", { class: "form", onsubmit: async (e) => {
    e.preventDefault(); msg.replaceChildren();
    if (mdp.value !== mdp2.value) { mdp2.setAttribute("aria-invalid", "true"); msg.append(note("Les deux mots de passe sont différents.", "bad")); return; }
    btn.disabled = true;
    try {
      const r = await post("/gestion/public/activation", { identifiant: ident.value.trim().toLowerCase(), code: code.value.trim(), mot_de_passe: mdp.value });
      mdp.value = mdp2.value = "";
      clear(form, note(r.detail, "ok", "check"), h("p", { class: "muted" }, "Ensuite, à votre première connexion à Vigil, enregistrez votre visage (passkey) : il remplacera les codes."),
        h("a", { class: "btn", href: "#/connexion" }, "Aller à la connexion"));
    } catch (err) {
      msg.append(note(err instanceof ApiError ? err.message : "Service indisponible.", "bad"));
      btn.disabled = false;
    }
  } }, field("Identifiant", ident, "Donné par votre manager avec le code."), field("Code d'activation", code, "8 caractères, à usage unique, 5 essais."),
    field("Nouveau mot de passe", mdp, "12 caractères minimum, trois types parmi : minuscules, majuscules, chiffres, symboles. Ni votre nom ni votre identifiant."),
    field("Confirmer le mot de passe", mdp2), msg, btn);
  clear(root, h("div", { class: "auth" }, h("div", { class: "auth-card card" },
    h("div", { class: "brand" }, h("span", { class: "logo" }, icon("face", 22)), h("span", {}, "Vigil Gestion")),
    h("h1", {}, "Bienvenue !"), h("p", { class: "muted" }, "Votre manager vous a remis un code en main propre. Il active votre session Windows et votre adresse e-mail."),
    faceHero(false), form, h("p", { class: "faint small" }, "Le mot de passe est chiffré pour l'annuaire dès sa réception : personne, pas même l'informatique, ne peut le lire."))));
  setTimeout(() => ident.focus(), 30);
}
