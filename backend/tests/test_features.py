import pytest

from app.config import settings


@pytest.mark.asyncio
async def test_features_default_disabled(client):
    res = await client.get("/api/v1/features")
    assert res.status_code == 200
    assert res.json() == {"emandi_6r_9r_enabled": False}


@pytest.mark.asyncio
async def test_features_emandi_6r_9r_enabled(client, monkeypatch):
    monkeypatch.setattr(settings, "EMANDI_6R_9R_ENABLED", True)
    res = await client.get("/api/v1/features")
    assert res.status_code == 200
    assert res.json() == {"emandi_6r_9r_enabled": True}
