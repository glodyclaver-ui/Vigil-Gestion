// À propos de Vigil Gestion.
import { card, h, icon, note } from "../dom.js";
import { head } from "../commun.js";

export async function aboutPage(main) {
  main.append(head("À propos de Vigil Gestion", "Parc informatique, licences, support et accès des employés, sécurisés par Vigil Sécurité."),
    h("div", { class: "grid g2" },
      card("Auteur", h("div", { class: "stack" },
        h("p", {}, "Conçu et développé par ", h("strong", {}, "OLEKO DIOMBA Glodi-Placide"), ", dit ", h("strong", {}, "« Glody-Claver »"), "."),
        h("p", {}, h("a", { href: "https://glodyclaver-ui.github.io/glodyclaver.github.io/", target: "_blank", rel: "noopener noreferrer" },
          "glodyclaver-ui.github.io/glodyclaver.github.io")),
        h("p", { class: "muted small" }, "Projet de portfolio : analyse (MCD/MLD, règles de gestion), architecture, sécurité (OWASP), développement Java / Python, tests."))),
      card("Modules", h("ul", { class: "timeline" },
        h("li", {}, icon("face", 18), h("div", {}, h("strong", {}, "Vigil Sécurité"), h("div", { class: "muted small" }, "Connexion par mot de passe Argon2id + code ou application, reconnaissance faciale (passkeys), codes de secours, jetons de 15 min, droits relus à chaque requête."))),
        h("li", {}, icon("box", 18), h("div", {}, h("strong", {}, "Parc et licences"), h("div", { class: "muted small" }, "Cycle de vie du matériel, étiquettes QR, garanties, amortissement, sièges de licences, clés produit chiffrées."))),
        h("li", {}, icon("ticket", 18), h("div", {}, h("strong", {}, "Support"), h("div", { class: "muted small" }, "Tickets avec délais selon la priorité, ouverture depuis le QR, pièces jointes contrôlées."))),
        h("li", {}, icon("swap", 18), h("div", {}, h("strong", {}, "Accès"), h("div", { class: "muted small" }, "Arrivées, changements et départs à quatre yeux, connecteur Active Directory (LDAPS, compte délégué), rapprochement et revue des accès.")))))),
    card("Technologies", h("p", { class: "muted" }, "Java 21 · Spring Boot 3.5 · MySQL 8.4 (Flyway) · Redis · Python (FastAPI, ldap3) · Samba AD · Caddy (TLS 1.3) · Docker Compose · JavaScript sans framework.")),
    note("Toutes les communications passent par HTTPS (TLS 1.3 uniquement, HSTS). Aucun secret dans le code : tout est dans le fichier .env, généré à l'installation.", "", "face"));
}
