from app.schemas.party import PartyCreate


def test_bad_gstin_is_dropped_and_does_not_fail_the_push():
    party = PartyCreate(name="TEST", role="BUYER", gstin="QTUSHHXJWJANDHQ")
    assert party.gstin is None
    # Not in fields_set, so sync keeps a good GSTIN already on the server.
    assert "gstin" not in party.model_fields_set


def test_good_gstin_is_normalised_and_blank_still_clears():
    assert PartyCreate(name="T", role="BUYER", gstin=" 23aaaaa0000a1z5 ").gstin == "23AAAAA0000A1Z5"
    assert "gstin" in PartyCreate(name="T", role="BUYER", gstin="").model_fields_set
