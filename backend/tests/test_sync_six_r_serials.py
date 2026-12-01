import pytest


def _six_r(serial, revision=2, status="ISSUED", **extra):
    return {"id": "buy-1:lot-1", "buy_entry_id": "buy-1", "lot_id": "lot-1", "status": status,
            "serial_number": serial, "revision": revision, **extra}


async def _push(client, headers, row):
    res = await client.post("/api/v1/sync/push", json={"six_r_entries": [row]}, headers=headers)
    assert res.status_code == 200
    assert row["id"] in res.json()["synced_six_r_entries"]


async def _pull(client, headers):
    res = await client.get("/api/v1/sync/pull?after_seq=0", headers=headers)
    return res.json()["six_r_entries"][0]


@pytest.mark.asyncio
@pytest.mark.parametrize("second_revision", [1, 2, 9])
async def test_second_serial_is_kept_and_first_stays_primary(client, auth_headers, second_revision):
    await _push(client, auth_headers, _six_r("1001"))
    before = await _pull(client, auth_headers)
    await _push(client, auth_headers, _six_r("1002", revision=second_revision))
    row = await _pull(client, auth_headers)
    assert row["serial_number"] == "1001"
    assert row["other_serials"] == "1002"
    assert row["server_seq"] > before["server_seq"]


@pytest.mark.asyncio
async def test_other_serials_merge_and_are_never_dropped(client, auth_headers):
    await _push(client, auth_headers, _six_r("1001"))
    await _push(client, auth_headers, _six_r("1001", revision=3, other_serials="1002"))
    await _push(client, auth_headers, _six_r("1003", revision=4))
    await _push(client, auth_headers, _six_r("1001", revision=5))
    await _push(client, auth_headers, _six_r(None, revision=6, status="DRAFT"))
    row = await _pull(client, auth_headers)
    assert (row["status"], row["serial_number"], row["other_serials"]) == ("ISSUED", "1001", "1002,1003")
