import pytest

P = "9876512345"
URL = "/api/v1/auth"


async def signup(client, phone=P, mpin="4826", shop="गणपति ट्रेडर्स"):
    return await client.post(f"{URL}/signup", json={
        "phone": phone, "shop_name": shop,
        "owner_name": "रमेश", "mandi_name": "मथुरा मंडी", "mpin": mpin})


async def login(client, mpin, phone=P):
    return await client.post(f"{URL}/login", json={"phone": phone, "mpin": mpin})


@pytest.mark.asyncio
async def test_new_number_signs_up_and_gets_server_shop_id(client):
    r = await client.post(f"{URL}/check-phone", json={"phone": "9876500011"})
    assert r.status_code == 200 and r.json() == {"is_new_user": True}
    r = await signup(client, phone="9876500011")
    body = r.json()
    assert r.status_code == 200 and len(body["shop"]["id"]) == 36
    assert body["access_token"] and body["refresh_token"]


@pytest.mark.asyncio
async def test_existing_number_logs_in_with_mpin(client):
    await signup(client)
    r = await client.post(f"{URL}/check-phone", json={"phone": P})
    assert r.json() == {"is_new_user": False}
    r = await login(client, "4826")
    assert r.status_code == 200 and r.json()["shop"]["shop_name"] == "गणपति ट्रेडर्स"


@pytest.mark.asyncio
async def test_wrong_mpin_counts_down(client):
    await signup(client)
    for left in [9, 8, 7]:
        r = await login(client, "0000")
        assert r.status_code == 401
        assert r.json()["detail"] == {"code": "MPIN_INVALID", "attempts_left": left}
    assert (await login(client, "4826")).status_code == 200


@pytest.mark.asyncio
async def test_unknown_number_cannot_log_in(client):
    r = await login(client, "4826", phone="9876500099")
    assert r.status_code == 401 and r.json()["detail"]["code"] == "MPIN_INVALID"


@pytest.mark.asyncio
async def test_refresh_rotates_and_rejects_replay(client):
    s = (await signup(client)).json()
    r1 = await client.post(f"{URL}/refresh", json={"refresh_token": s["refresh_token"]})
    assert r1.status_code == 200 and r1.json()["refresh_token"] != s["refresh_token"]
    replay = await client.post(f"{URL}/refresh", json={"refresh_token": s["refresh_token"]})
    assert replay.status_code == 401


@pytest.mark.asyncio
async def test_logout_revokes_refresh_token(client):
    s = (await signup(client)).json()
    assert (await client.post(f"{URL}/logout", json={"refresh_token": s["refresh_token"]})).status_code == 204
    assert (await client.post(f"{URL}/refresh", json={"refresh_token": s["refresh_token"]})).status_code == 401


@pytest.mark.asyncio
async def test_access_token_carries_shop_id_for_sync(client):
    s = (await signup(client)).json()
    from app.core.security import decode_token
    assert decode_token(s["access_token"])["shop_id"] == s["shop"]["id"]


@pytest.mark.asyncio
async def test_bad_phone_is_400(client):
    for path, body in [("check-phone", {"phone": "12345"}),
                       ("login", {"phone": "12345", "mpin": "1111"}),
                       ("signup", {"phone": "12345", "shop_name": "अ", "owner_name": "ब",
                                   "mandi_name": "स", "mpin": "1111"})]:
        r = await client.post(f"{URL}/{path}", json=body)
        assert r.status_code == 400 and r.json()["detail"] == "INVALID_PHONE"


@pytest.mark.asyncio
async def test_signup_rejects_bad_mpin_and_existing_phone(client):
    r = await signup(client, phone="9876500033", mpin="12a4")
    assert r.status_code == 422
    assert (await signup(client)).status_code == 200
    r = await signup(client, shop="कब्ज़ा")
    assert r.status_code == 409 and r.json()["detail"] == {"code": "ACCOUNT_EXISTS"}
    assert "access_token" not in r.text
    assert (await login(client, "4826")).json()["shop"]["shop_name"] == "गणपति ट्रेडर्स"


@pytest.mark.asyncio
async def test_access_token_cannot_be_refreshed_and_logout_is_idempotent(client):
    s = (await signup(client)).json()
    assert (await client.post(f"{URL}/refresh", json={"refresh_token": s["access_token"]})).status_code == 401
    for _ in range(2):
        assert (await client.post(f"{URL}/logout", json={"refresh_token": s["refresh_token"]})).status_code == 204


@pytest.mark.asyncio
async def test_account_locks_after_too_many_wrong_mpins(client):
    await signup(client)
    for _ in range(10):
        assert (await login(client, "0000")).status_code == 401
    r = await login(client, "4826")  # correct MPIN, but the phone is locked
    assert r.status_code == 401 and r.json()["detail"] == {"code": "ACCOUNT_LOCKED"}


@pytest.mark.asyncio
async def test_successful_login_resets_per_phone_counter(client):
    await signup(client)
    for _ in range(3):  # 27 failures + 3 successes would lock if the counter were not reset
        for _ in range(9):
            await login(client, "0000")
        assert (await login(client, "4826")).status_code == 200


@pytest.mark.asyncio
async def test_refresh_token_is_not_a_bearer_token(client):
    s = (await signup(client)).json()
    r = await client.get("/api/v1/sync/pull", headers={"Authorization": f"Bearer {s['refresh_token']}"})
    assert r.status_code == 401


def _sha256_pin(pin: str = "4826") -> str:
    import hashlib
    return hashlib.sha256(pin.encode("utf-8")).hexdigest()


async def _seed_legacy_user(db_sessionmaker, phone, mpin_hash, role="OWNER", is_active=True, shop_pin_hash="legacy-pin-hash"):
    from app.models.user import User, ShopProfile
    stored = _sha256_pin() if mpin_hash == "sha" else mpin_hash
    async with db_sessionmaker() as s:
        shop = ShopProfile(
            id="legacy-shop-1", shop_name="पुरानी दुकान", owner_name="पुराना",
            mandi_name="पुरानी मंडी", phone_number=phone, pin_hash=shop_pin_hash,
        )
        s.add(shop)
        await s.flush()
        s.add(User(
            phone_number=phone, name="पुराना", role=role, shop_id=shop.id, is_active=is_active,
            mpin_hash=stored,
        ))
        await s.commit()
    return stored


async def _stored_account(db_sessionmaker, phone=P):
    from sqlalchemy import select
    from app.models.user import User, ShopProfile
    async with db_sessionmaker() as s:
        user = (await s.execute(select(User).where(User.phone_number == phone))).scalars().first()
        shop = await s.get(ShopProfile, user.shop_id) if user and user.shop_id else None
        return {
            "mpin_hash": user.mpin_hash if user else None,
            "name": user.name if user else None,
            "shop_id": shop.id if shop else None,
            "shop_name": shop.shop_name if shop else None,
            "owner_name": shop.owner_name if shop else None,
            "mandi_name": shop.mandi_name if shop else None,
            "pin_hash": shop.pin_hash if shop else None,
        }


@pytest.mark.parametrize("legacy_hash", ["sha", None])
@pytest.mark.asyncio
async def test_signup_existing_legacy_phone_is_refused_and_stored_hash_untouched(client, db_sessionmaker, legacy_hash):
    await _seed_legacy_user(db_sessionmaker, P, legacy_hash)
    before = await _stored_account(db_sessionmaker)
    checked = await client.post(f"{URL}/check-phone", json={"phone": P})
    assert checked.json() == {"is_new_user": False}
    r = await signup(client, mpin="1357", shop="नई दुकान")
    assert r.status_code == 409, r.text
    assert r.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}
    assert "access_token" not in r.text and "नई दुकान" not in r.text
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.asyncio
async def test_signup_existing_bcrypt_phone_is_refused_and_stored_hash_untouched(client, db_sessionmaker):
    assert (await signup(client)).status_code == 200
    before = await _stored_account(db_sessionmaker)
    assert before["mpin_hash"].startswith("$2")
    r = await signup(client, mpin="1357", shop="कब्ज़ा")
    assert r.status_code == 409, r.text
    assert r.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}
    assert await _stored_account(db_sessionmaker) == before
    logged_in = await login(client, "4826")
    assert logged_in.status_code == 200
    assert logged_in.json()["shop"]["shop_name"] == "गणपति ट्रेडर्स"


@pytest.mark.asyncio
async def test_new_phone_signup_still_issues_a_session(client):
    r = await signup(client, phone="9876500077")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["access_token"] and body["refresh_token"]
    assert len(body["shop"]["id"]) == 36


@pytest.mark.asyncio
async def test_legacy_sha256_pin_login_still_works_and_leaves_hash(client, db_sessionmaker):
    await _seed_legacy_user(db_sessionmaker, P, "sha")
    before = await _stored_account(db_sessionmaker)
    assert before["mpin_hash"] == _sha256_pin()
    r = await login(client, "4826")
    assert r.status_code == 200, r.text
    assert r.json()["shop"]["id"] == "legacy-shop-1"
    assert r.json()["shop"]["shop_name"] == "पुरानी दुकान"
    assert await _stored_account(db_sessionmaker) == before
    bad = await login(client, "0000")
    assert bad.status_code == 401 and bad.json()["detail"]["code"] == "MPIN_INVALID"
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.asyncio
async def test_bcrypt_user_signup_still_409(client):
    await signup(client)
    r = await signup(client, mpin="1111")
    assert r.status_code == 409 and r.json()["detail"] == {"code": "ACCOUNT_EXISTS"}


@pytest.mark.parametrize("role,is_active", [("OWNER", False), ("MUNIM", True), ("VIEWER", True)])
@pytest.mark.asyncio
async def test_legacy_disabled_or_non_owner_signup_refuses_without_changing_account(client, db_sessionmaker, role, is_active):
    await _seed_legacy_user(db_sessionmaker, P, "sha", role=role, is_active=is_active)
    before = await _stored_account(db_sessionmaker)
    checked = await client.post(f"{URL}/check-phone", json={"phone": P})
    assert checked.json() == {"is_new_user": False}
    r = await signup(client, shop="कब्ज़ा")
    assert r.status_code == 409 and r.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.parametrize("raw", [
    "+91 98765 12345",
    "+919876512345",
    "98765 12345",
    "91 9876512345",
    "９８７６５１２３４５",
    "९८७६५१२३४५",
    "+91 ९८７६５ १２３４５",
    "٩٨٧٦٥١٢٣٤٥",
    "+91 ٩٨٧٦٥ ١٢٣٤٥",
])
@pytest.mark.asyncio
async def test_signup_same_number_other_forms_is_409_and_hash_unchanged(client, db_sessionmaker, raw):
    await signup(client)
    before = await _stored_account(db_sessionmaker)
    r = await client.post(f"{URL}/signup", json={
        "phone": raw, "shop_name": "कब्ज़ा",
        "owner_name": "अन्य", "mandi_name": "अन्य मंडी", "mpin": "1357",
    })
    assert r.status_code == 409, r.text
    assert r.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}
    assert "mpin" not in r.text and "$2" not in r.text
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.asyncio
async def test_signup_duplicate_insert_hits_integrity_error_and_returns_409(client, db_sessionmaker, monkeypatch):
    import app.api.v1.endpoints.auth as auth
    await signup(client)
    before = await _stored_account(db_sessionmaker)

    async def miss(_db, _phone):
        return None

    monkeypatch.setattr(auth, "_user_for_phone", miss)
    r = await signup(client, mpin="1357", shop="कब्ज़ा")
    assert r.status_code == 409, r.text
    assert r.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.asyncio
async def test_concurrent_signup_duplicate_insert_returns_409(client, monkeypatch):
    import asyncio
    import app.api.v1.endpoints.auth as auth
    phone = "9876500088"

    async def miss(_db, _phone):
        return None

    monkeypatch.setattr(auth, "_user_for_phone", miss)
    first, second = await asyncio.gather(
        signup(client, phone=phone),
        signup(client, phone=phone),
    )
    statuses = sorted(r.status_code for r in (first, second))
    assert statuses == [200, 409], (first.text, second.text)
    conflict = first if first.status_code == 409 else second
    assert conflict.json() == {"detail": {"code": "ACCOUNT_EXISTS"}}


@pytest.mark.asyncio
async def test_legacy_sha256_login_locks_after_too_many_wrong_pins(client, db_sessionmaker):
    await _seed_legacy_user(db_sessionmaker, P, "sha")
    before = await _stored_account(db_sessionmaker)
    for _ in range(10):
        assert (await login(client, "0000")).status_code == 401
    locked = await login(client, "4826")
    assert locked.status_code == 401 and locked.json()["detail"] == {"code": "ACCOUNT_LOCKED"}
    assert await _stored_account(db_sessionmaker) == before


@pytest.mark.asyncio
async def test_lockout_counter_is_shared_across_phone_forms(client):
    await signup(client)
    forms = [
        "+91 98765 12345",
        "98765 12345",
        "９８７６５１２３４５",
        "९८७६५१२३४５",
        "٩٨٧٦٥١٢٣٤٥",
        "+91 ٩٨٧٦٥ ١٢٣٤٥",
        "91 9876512345",
        "+919876512345",
        "9876512345",
        "９８７６５ １２３４５",
    ]
    for n, raw in enumerate(forms, start=1):
        r = await client.post(f"{URL}/login", json={"phone": raw, "mpin": "0000"})
        assert r.status_code == 401, r.text
        if n < 10:
            assert r.json()["detail"] == {"code": "MPIN_INVALID", "attempts_left": 10 - n}
        else:
            assert r.json()["detail"] == {"code": "ACCOUNT_LOCKED"}
    still = await client.post(f"{URL}/login", json={"phone": "+91 98765 12345", "mpin": "4826"})
    assert still.status_code == 401 and still.json()["detail"] == {"code": "ACCOUNT_LOCKED"}
    from app.main import app
    from app.core.redis_client import get_redis
    redis = app.dependency_overrides[get_redis]()
    assert await redis.get("mpin_fail:9876512345") == "10"
    keys = await redis.keys("mpin_fail:*")
    assert keys == ["mpin_fail:9876512345"]
