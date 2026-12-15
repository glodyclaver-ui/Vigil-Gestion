.PHONY: up certificat identifiants down logs reset test antivirus

up: .env
	docker compose up -d --build
	@echo ""
	@echo "  Vigil Gestion   : https://localhost:$$(grep ^HTTPS_PORT .env | cut -d= -f2)"
	@echo "  Boîte mail démo : http://localhost:$$(grep ^MAILPIT_UI_PORT .env | cut -d= -f2)   (codes à 6 chiffres)"
	@$(MAKE) --no-print-directory identifiants
	@echo ""
	@echo "  Guide : docs/documentation/Premier-jour.pdf"

certificat:   ## copie l'autorité de certification locale (à installer dans le navigateur, voir Premier-jour)
	docker compose cp proxy:/data/caddy/pki/authorities/local/root.crt ./vigil-ca.crt
	@echo "Certificat copié dans ./vigil-ca.crt"

identifiants:   ## réaffiche les comptes de démonstration
	@echo "  Administrateur  : $$(grep ^SEED_ADMIN_EMAIL .env | cut -d= -f2) / $$(grep ^SEED_ADMIN_PASSWORD .env | cut -d= -f2)"
	@echo "  RH, manager, technicien, salarié : rh@ / manager@ / technicien@ / employe@vigil-demo.fr"
	@echo "  Mot de passe commun (démo)       : $$(grep ^SEED_DEMO_PASSWORD .env | cut -d= -f2)"

antivirus:   ## lance ClamAV pour analyser les pièces jointes PDF (~1 Go de signatures)
	@grep -q '^CLAMAV_HOST=clamav:3310' .env || sed -i.bak 's/^CLAMAV_HOST=.*/CLAMAV_HOST=clamav:3310/' .env
	docker compose --profile antivirus up -d

.env:
	@sh scripts/init-env.sh

down:
	docker compose down

logs:
	docker compose logs -f --tail=100

reset:   ## efface TOUTES les données de la démo
	docker compose down -v

test:
	cd services/gestion && mvn -q -B test
	cd services/auth && python -m pytest -q
	cd services/connecteur && python -m pytest -q
