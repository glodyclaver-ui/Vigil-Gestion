"""Départ d'un salarié demandé par Vigil Gestion : compte désactivé, sessions fermées, clé de service exigée."""
from tests.conftest import ADMIN_EMAIL, ADMIN_PASSWORD, full_login

KEY = "k-interne-de-test-0123456789abcdef0123"


async def test_offboard_requires_service_key(env):
    async with env["client"]() as c:
        assert (await c.post("/auth/internal/offboard", json={"email": ADMIN_EMAIL})).status_code == 403
        assert (await c.post("/auth/internal/offboard", json={"email": ADMIN_EMAIL},
                             headers={"X-Internal-Key": "mauvaise-cle-mauvaise-cle-mauvaise-cle"})).status_code == 403


async def test_offboard_disables_account_and_closes_sessions(env):
    async with env["client"]() as c:
        token = await full_login(c, env["svc"], ADMIN_EMAIL, ADMIN_PASSWORD)
        assert (await c.get("/auth/me", headers={"Authorization": f"Bearer {token}"})).status_code == 200
        r = await c.post("/auth/internal/offboard", json={"email": ADMIN_EMAIL}, headers={"X-Internal-Key": KEY})
        assert r.status_code == 200 and r.json()["desactive"] is True and r.json()["sessions_fermees"] >= 1
        # le jeton d'accès encore valide ne sert plus à rien : /auth/me relit l'état du compte
        assert (await c.get("/auth/me", headers={"Authorization": f"Bearer {token}"})).status_code == 401
        assert (await c.post("/auth/internal/offboard", json={"email": "inconnu@exemple.fr"},
                             headers={"X-Internal-Key": KEY})).status_code == 404



def test_demo_accounts_spec():
    from app.migrate import parse_demo_accounts
    # « technicien » existe dans tous les profils ; un rôle inconnu est ignoré ; une entrée sans rôle aussi
    assert parse_demo_accounts("t@x.fr=technicien,inconnu;bad;vide@x.fr=") == [("t@x.fr", ["technicien"])]
