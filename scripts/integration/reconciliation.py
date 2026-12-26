"""Separate executor availability, empty responses and invalid evidence on a real stack."""
import json

from scripts.integration.key_retirement import purchase
from scripts.integration.manifest_test import running
from scripts.integration.wire60 import exchange, stop


def verify(s):
    user = purchase(s)
    view = user.api()
    order, payment = view["proposals"]
    assert order["executionStatus"] == "RECEIPTED" and payment["executionStatus"] == "UNKNOWN"
    assert order["latestSignedAssessment"]["value"] == "TRUSTED"
    assert payment["currentAssessment"]["value"] == "NEEDS_APPROVAL"
    user.api("/revoke", dict(version=1))
    revoked = user.api()
    assert revoked["revoked"] and not revoked["expired"]
    assert revoked["proposals"][0]["latestSignedAssessment"] == order["latestSignedAssessment"]
    assert revoked["proposals"][0]["currentAssessment"]["reasonCode"] == "REVOKED"

    def compare():
        result = json.loads(exchange(s.base+18, user.path.replace("/api/", "/trace-api/") +
                                     "/reconciliation", browser=user.browser))
        assert user.api() == revoked
        return result

    def statuses():
        return {item["agentId"]: item["status"] for item in compare()["executors"]}

    assert statuses() == {"Merchant": "COMPARED", "Calendar": "EMPTY"}
    config = s.identities / "executors.json"
    merchant, calendar = json.loads(config.read_text())
    config.write_text("[]")
    s.restart("Platform")
    assert compare()["status"] == "NOT_CONFIGURED" and statuses()["Merchant"] == "NOT_CONFIGURED"
    config.write_text(json.dumps([calendar | dict(agentId="Merchant")]))
    s.restart("Platform")
    assert statuses()["Merchant"] == "FAILED" and not compare()["entries"]
    config.write_text(json.dumps([merchant]))
    stop(s.peers["Merchant"])
    s.restart("Platform")
    assert statuses()["Merchant"] == "UNAVAILABLE" and not compare()["entries"]
    print("Reconciliation states and signed versus current assessment passed")


if __name__ == "__main__":
    with running() as stack:
        verify(stack)
