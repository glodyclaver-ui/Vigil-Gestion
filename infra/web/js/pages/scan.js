// Scanner une étiquette : caméra du téléphone (si le navigateur sait lire les QR) ou saisie du code court.
// Le QR contient une adresse aléatoire : sans être connecté, il ne révèle rien.
import { get, session } from "../api.js";
import { card, field, h, icon, note, toast } from "../dom.js";
import { head } from "../commun.js";

const UUID = /\/q\/([0-9a-f-]{36})/i;
const CODE = /^EQ-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$/;

export async function scanPage(main, uuid) {
  if (uuid) return resultat(main, uuid);
  const code = h("input", { placeholder: "EQ-XXXX-XXXX", maxlength: 12, autocapitalize: "characters", "aria-label": "Code court de l'étiquette" });
  const video = h("video", { playsinline: true, muted: true, class: "scan-video", "aria-label": "Aperçu de la caméra" });
  const zone = h("div", { class: "stack" });
  let flux = null, actif = true;
  const ouvrirCode = (c) => {
    c = c.trim().toUpperCase();
    if (!CODE.test(c)) { toast("Code invalide (format EQ-XXXX-XXXX).", "bad"); return; }
    if (session.can("parc:read")) location.hash = `#/parc/equipement/${c}`;
    else location.hash = `#/tickets/nouveau?equipement=${c}&qr=1`;
  };
  async function camera() {
    if (!("BarcodeDetector" in window) || !navigator.mediaDevices?.getUserMedia) {
      zone.replaceChildren(note("Ce navigateur ne lit pas les QR codes : utilisez l'appareil photo du téléphone (il ouvre directement le lien) ou saisissez le code imprimé sous le QR.", ""));
      return;
    }
    try {
      flux = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" }, audio: false });
      video.srcObject = flux; await video.play();
      zone.replaceChildren(video);
      const det = new window.BarcodeDetector({ formats: ["qr_code"] });
      const boucle = async () => {
        if (!actif) return;
        try {
          const r = await det.detect(video);
          const m = r[0]?.rawValue?.match(UUID);
          if (m) { arreter(); location.hash = `#/q/${m[1].toLowerCase()}`; return; }
        } catch { /* image pas prête */ }
        setTimeout(boucle, 250);
      };
      boucle();
    } catch { zone.replaceChildren(note("Caméra refusée ou indisponible. Saisissez le code imprimé sous le QR.", "warn")); }
  }
  const arreter = () => { actif = false; flux?.getTracks().forEach((t) => t.stop()); };
  main.append(head("Scanner une étiquette", "Visez le QR collé sur l'équipement, ou tapez le code imprimé dessous."),
    h("div", { class: "grid g2" },
      card("Caméra", h("div", { class: "stack" }, zone, h("button", { class: "btn", onclick: camera }, icon("qr", 16), "Activer la caméra"))),
      card("Code imprimé", h("form", { class: "form", onsubmit: (e) => { e.preventDefault(); ouvrirCode(code.value); } },
        field("Code court", code), h("button", { class: "btn primary", type: "submit" }, "Ouvrir")))));
  return arreter;
}

async function resultat(main, uuid) {
  const r = await get(`/gestion/api/q/${uuid}`);
  if (r.fiche) { location.replace(`#/parc/equipement/${r.code}`); return; }
  main.append(head(`${r.fabricant} ${r.reference}`, `Étiquette ${r.code}`),
    card(null, h("div", { class: "stack" },
      r.le_mien ? note("Cet équipement est à votre nom.", "ok", "check") : note("Cet équipement n'est pas à votre nom : signalez quand même un problème si besoin.", ""),
      h("a", { class: "btn primary big", href: `#/tickets/nouveau?equipement=${r.code}&qr=1` }, icon("ticket", 18), "Signaler un problème sur cet équipement"))));
}
