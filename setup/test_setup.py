import unittest
from unittest.mock import patch, Mock
import json
import setup as s
import moonshot


class SetupTests(unittest.TestCase):
    def test_retention(self):
        self.assertEqual(s.DEFAULTS["LOCAL_RETENTION_DAYS"], "30")
        for days in ("0", "90", "365"):
            s.validate(dict(s.DEFAULTS, LOCAL_RETENTION_DAYS=days))
        for days in ("", "-1", "1.5", "five"):
            with self.assertRaises(ValueError):
                s.validate(dict(s.DEFAULTS, LOCAL_RETENTION_DAYS=days))

    def test_ambiguous(self):
        with patch.object(s, "adb", return_value=b"a device\nb device\nc unauthorized"):
            with self.assertRaises(RuntimeError):
                s.select(None)
            self.assertEqual(s.select("b"), "b")
            with self.assertRaises(RuntimeError):
                s.select("c")

    def test_refuse_invalid_providers(self):
        for changes in [dict(LLM_API_KEY="fake", LLM_BASE_URL="http://bad"),
                        dict(GITHUB_TOKEN="fake"), dict(TENCENT_SECRET_ID="fake"),
                        dict(STT_API_KEY="fake", DOUBAO_API_KEY="fake")]:
            with self.assertRaises(ValueError):
                s.validate(dict(s.DEFAULTS, **changes))

    @patch("setup.time.sleep")
    def test_import(self, sleep):
        cfg = dict(s.DEFAULTS, LLM_API_KEY="dummy-private-value")
        with patch.object(s, "adb", side_effect=[b"", b"", b"", b"OK", b""]) as adb:
            s.deploy("device", cfg)
            for call in adb.call_args_list:
                self.assertNotIn(cfg["LLM_API_KEY"], str(call.args))
                self.assertIn(s.PKG, call.args[-1])
            self.assertEqual(json.loads(adb.call_args_list[1].kwargs["data"]), cfg)

    @patch("setup.time.sleep")
    def test_cleanup_on_failure(self, sleep):
        with patch.object(s, "adb", side_effect=[b"", b"", b"", b"FAILED", b""]) as adb:
            with self.assertRaises(RuntimeError):
                s.deploy("device", s.DEFAULTS)
            self.assertIn("rm -f files/providers.tmp files/providers.import", adb.call_args.args[-1])

    def test_cloud_error(self):
        with patch.object(moonshot.request, "build_opener") as opener:
            opener.return_value.open.side_effect = OSError("dummy-private-value")
            self.assertEqual(moonshot.test_key("https://example.invalid", "model", "dummy-private-value"),
                             "Connection failed or timed out")

    def test_public_or_unknown_repo_cannot_reach_device(self):
        cfg = dict(s.DEFAULTS, GITHUB_TOKEN="dummy", GITHUB_OWNER="owner", GITHUB_REPO="notes")
        for payload in (b'{"private":false}', b'{}'):
            with patch.object(s.request, "build_opener") as opener, patch.object(s, "adb") as adb:
                opener.return_value.open.return_value.__enter__.return_value.read.return_value = payload
                with self.assertRaises(ValueError):
                    s.deploy("device", cfg)
                adb.assert_not_called()

    def test_mac_agent_can_prefill_private_destination_without_keys(self):
        with patch("sys.argv", ["setup.py", "configure", "--repo", "owner/notes", "--branch", "trunk"]), \
             patch.object(s, "select", return_value="device"), patch.object(s, "wizard") as wizard:
            s.main()
            wizard.assert_called_once_with("device", "owner/notes", "trunk", None)

    def test_chinese_configuration(self):
        with patch("sys.argv", ["setup.py", "configure", "--language", "zh-CN"]), \
             patch.object(s, "select", return_value="device"), patch.object(s, "wizard") as wizard:
            s.main()
            wizard.assert_called_once_with("device", None, None, "zh-CN")

    def test_language_is_separate_from_credentials(self):
        with patch.object(s, "adb") as adb:
            s.request_language("device", "zh-CN")
            self.assertIn("files/language.import", adb.call_args.args[-1])
            self.assertEqual(adb.call_args.kwargs, {"target": "device", "data": b"zh-CN"})
            with self.assertRaises(ValueError):
                s.request_language("device", "invalid")
            adb.assert_called_once()

    def test_offline(self):
        with patch.object(s.request, "build_opener") as opener:
            self.assertEqual(list(s.checks(s.DEFAULTS)), [])
            opener.return_value.open.assert_not_called()


if __name__ == "__main__":
    unittest.main()
