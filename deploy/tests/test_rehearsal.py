"""External HTTPS probes must not equate launch or an unsigned history with execution."""
from base64 import b64encode
from unittest import TestCase
from unittest.mock import call, patch

from rehearsal import faults, probes


class RehearsalTest(TestCase):
    @patch("rehearsal.probes.HTTPSConnection")
    @patch("rehearsal.probes.context", None, create=True)
    def test_send_exact_signed_envelope_without_browser_cookie(self, connection):
        response = connection.return_value.getresponse.return_value
        response.status = 202
        response.read.return_value = b'{"accepted":true}'
        raw = b' { "payload" : "signed" }\n'
        probes.dispatch({"mandate": b64encode(raw).decode()})
        args, options = connection.return_value.request.call_args
        self.assertEqual(args, ("POST", "/run/v1/runs"))
        self.assertEqual(options["body"], raw)
        self.assertNotIn("Cookie", options["headers"])

    @patch("time.sleep")
    @patch("rehearsal.probes.request")
    def test_untrusted_end_fails_and_polling_is_bounded(self, request, sleep):
        graph = {"integrity": {"trusted": False}, "state": "ENDED"}
        request.return_value = graph
        with self.assertRaises(AssertionError):
            probes.wait_run("task", "cookie")
        graph["integrity"]["trusted"] = True
        graph["state"] = "RUNNING"
        with self.assertRaises(TimeoutError):
            probes.wait_run("task", "cookie")
        self.assertLessEqual(request.call_count, 10)

    @patch("rehearsal.probes.request")
    def test_external_review_requires_signed_execution(self, request):
        review = {"currentEventId":"pay", "integrity":{"trusted":True},
                  "backwardTrace":{"focusEventId":"pay","ancestorEventIds":["grant"]},
                  "proposals":[{"id":"pay","assessment":{"value":"TRUSTED"},"executed":True}]}
        request.return_value = review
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
