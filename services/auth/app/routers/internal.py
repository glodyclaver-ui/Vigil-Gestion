"""Appels internes entre services Vigil (jamais exposés par le proxy public : Caddy ne route pas /auth/internal).

Vigil Gestion appelle /auth/internal/offboard lors du départ d'un salarié : le compte Vigil est
désactivé et toutes ses sessions sont fermées. Clé de service partagée (.env), comparée en temps constant.
"""
import hmac

from fastapi import APIRouter, Depends, Header, HTTPException, status
from pydantic import EmailStr
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..deps import ClientInfo, Services, client_info, db_session, services
from ..models import User
from ..schemas import Strict
from ..sessions import revoke_all_for_user

router = APIRouter(prefix="/auth/internal", tags=["interne"])


class OffboardIn(Strict):
    email: EmailStr


def _check(svc: Services, key: str) -> None:
    expected = svc.settings.internal_service_key
    if len(expected) < 32 or not hmac.compare_digest(expected.encode(), (key or "").encode()):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Appel interne refusé.")


@router.post("/offboard")
async def offboard(body: OffboardIn, x_internal_key: str = Header(default=""), svc: Services = Depends(services),
                   session: AsyncSession = Depends(db_session), client: ClientInfo = Depends(client_info)) -> dict:
    _check(svc, x_internal_key)
    user = (await session.execute(select(User).where(User.email == body.email.lower()))).scalar_one_or_none()
    if user is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Aucun compte Vigil.")
    user.is_active = False
    n = await revoke_all_for_user(session, svc, user.id)
    await svc.audit.append(session, action="internal.offboard", outcome="success", actor_id=None, actor_label="vigil-gestion",
                           ip=client.ip, user_agent=client.user_agent, details={"target": user.id, "sessions": n})
    await session.commit()
    return {"desactive": True, "sessions_fermees": n}
