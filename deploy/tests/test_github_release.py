"""Exercise the GitHub trust boundary without network requests or real credentials."""
import hashlib
import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock
from zipfile import ZipFile

from github_release import BUNDLE, GitHub, REPO, SecureRedirect

SHA = "a" * 40


class GitHubTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.stage = Path(tmp.name)
        token = self.stage / "token"
        token.write_text("fake")
        token.chmod(0o600)
        self.client = GitHub(token)
        self.run = dict(id=8, run_number=1, run_attempt=2, event="push", head_branch="deploy",
                        head_repository={"full_name": REPO}, head_sha=SHA, path=".github/workflows/ci.yml",
                        status="completed", conclusion="success")
        self.item = dict(id=9, name=f"agent-trust-demo-{SHA}-2", expired=False)

    def test_release_head(self):
        self.client.get = Mock(return_value={"object": {"sha": SHA}})
        self.assertEqual(self.client.head(), SHA)
        self.client.get.assert_called_once_with("/git/ref/heads/deploy")

    def test_only_current_attempt(self):
        self.client.get = Mock(side_effect=[{"workflow_runs": [self.run]}, {"artifacts": [self.item]}])
        self.assertEqual(self.item, self.client.candidate(SHA))
        self.assertIn("?branch=deploy&event=push&", self.client.get.call_args_list[0].args[0])
        self.assertIn("head_sha=" + SHA, self.client.get.call_args_list[0].args[0])
        self.assertIn("/runs/8/artifacts?", self.client.get.call_args.args[0])

    def test_reject_untrusted_or_unsuccessful_push_even_with_older_success(self):
        for change in (dict(event="pull_request"), dict(event="workflow_dispatch"), dict(head_branch="dev"),
                       dict(head_branch="deployment"), dict(head_sha="f" * 40), dict(status="queued"), dict(conclusion="failure"),
                       dict(head_repository={"full_name": "fork/project"}), dict(path="other.yml")):
            newer = dict(self.run, run_number=2, **change)
            self.client.get = Mock(return_value={"workflow_runs": [self.run, newer]})
            self.assertIsNone(self.client.candidate(SHA))

    def test_expired_or_wrong_attempt(self):
        for item in [dict(self.item, expired=True), dict(self.item, name=f"agent-trust-demo-{SHA}-1")]:
            self.client.get = Mock(side_effect=[{"workflow_runs": [self.run]}, {"artifacts": [item]}])
            with self.assertRaises(ValueError):
                self.client.candidate(SHA)

    def test_no_token_on_redirect(self):
        self.client.opener = Mock()
        self.client.request("/actions/artifacts/9/zip")
        req = self.client.opener.open.call_args.args[0]
        self.assertEqual(req.get_header("Authorization"), "Bearer fake")
        redirect = SecureRedirect()
        forwarded = redirect.redirect_request(req, None, 302, "", {}, "https://example.org/download")
        self.assertFalse(forwarded.has_header("Authorization"))
        with self.assertRaises(ValueError):
            redirect.redirect_request(req, None, 302, "", {}, "http://example.org/download")

    def test_zip_digest_and_contents(self):
        data = io.BytesIO()
        with ZipFile(data, "w") as archive:
            archive.writestr(BUNDLE, b"package")
        content = data.getvalue()
        self.client.request = Mock(return_value=io.BytesIO(content))
        item = dict(self.item, digest="sha256:" + hashlib.sha256(content).hexdigest())
        self.assertEqual(self.client.download(item, self.stage).read_bytes(), b"package")

    def test_corruption_never_unpack(self):
        self.client.request = Mock(return_value=io.BytesIO(b"modified"))
        with self.assertRaisesRegex(ValueError, "digest"):
            self.client.download(dict(self.item, digest="sha256:invalid"), self.stage)
        self.assertFalse((self.stage / BUNDLE).exists())
