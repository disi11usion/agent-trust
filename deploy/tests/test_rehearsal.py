"""External HTTPS probes must not equate launch or an unsigned history with execution."""
from unittest import TestCase
from unittest.mock import call, patch

from rehearsal import faults, probes


class RehearsalTest(TestCase):

    @patch("rehearsal.probes.time.time_ns", return_value=123_000_000)
    @patch("rehearsal.probes.request")
    def test_external_review_requires_signed_execution(self, request, _clock):
        eligibility = {"source":"CURRENT_REQUEST", "requestEventId":"pay", "historicalTime":100}
        review = {"currentEventId":"pay", "integrity":{"trusted":True},
                  "completeness":{"executionEligibility": eligibility},
                  "backwardTrace":{"focusEventId":"pay","ancestorEventIds":["grant"]},
                  "proposals":[{"id":"pay","assessment":{"value":"TRUSTED"},"executed":True}]}
        def response(at):
            return review | {"completeness":{"executionEligibility": eligibility | {"evaluationTime": at}}}

        request.return_value = response(122)
        with self.assertRaises(AssertionError):
            probes.review("pay", "cookie")
        request.return_value = response(123)
        self.assertEqual(probes.review("pay", "cookie"), review)
        review["backwardTrace"]["focusEventId"] = "other"
        with self.assertRaises(AssertionError):
            probes.review("pay", "cookie")
        review["backwardTrace"]["focusEventId"] = "pay"
        review["proposals"][0]["executed"] = False
        with self.assertRaises(AssertionError):
            probes.review("pay", "cookie")
        review["proposals"][0]["executed"] = True
        review["integrity"]["trusted"] = False
        with self.assertRaises(AssertionError):
            probes.review("pay", "cookie")

    @patch("rehearsal.faults.infra", return_value="infra")
    @patch("rehearsal.faults.podman")
    @patch("rehearsal.faults.verify_blocked", side_effect=AssertionError)
    def test_partition_is_repaired_even_on_failure(self, check, podman, infra):
        with self.assertRaises(AssertionError):
            faults.disconnected()
        network = faults.PROJECT + "_quote1"
        self.assertEqual(podman.call_args_list, [
            call("network", "disconnect", network, "infra"),
            call("network", "connect", "--alias", "searchagent-b", network, "infra")])
