"""Exercise the local wizard without touching devices, networks or real keys."""
import unittest
from urllib.parse import parse_qs, urlsplit
from unittest.mock import patch
import setup as s


class FormTests(unittest.TestCase):
    def setUp(self):
        try:
            import tkinter as tk
        except ImportError:
            self.skipTest("Tk unavailable")
        try:
            self.root = tk.Tk()
        except tk.TclError:
            self.skipTest("No graphical session")
        self.root.withdraw()
        self.addCleanup(self.root.destroy)

    def test_chinese_form_preserves_provider_values(self):
        form = s.SetupForm(self.root, language="zh-CN")
        self.assertEqual(form.config(), s.DEFAULTS)
        self.assertEqual(form.links["DOUBAO_API_KEY"].cget("text"), "创建密钥")
        self.assertEqual(form.links["GITHUB_TOKEN"].cget("text"), "创建令牌")
        self.assertEqual(form.labels["LLM_API_KEY"].cget("text"), "DeepSeek API 密钥")
        form.show_advanced()
        self.assertEqual(form.labels["DOUBAO_HOTWORD_ID"].cget("text"), "热词表 ID")
        form.values["LLM_BASE_URL"].set("https://example.org")
        self.assertEqual(form.labels["LLM_API_KEY"].cget("text"), "摘要服务 API 密钥")
        self.assertEqual(s.translator("zh-CN")("Encrypted settings imported."), "已导入加密配置。")

    def test_basic_and_advanced(self):
        form = s.SetupForm(self.root)
        self.root.update_idletasks()
        self.assertEqual(form.config(), s.DEFAULTS)
        self.assertEqual(set(form.entries), set(s.DEFAULTS))
        self.assertEqual(form.advanced.winfo_manager(), "")
        self.assertEqual(form.github.winfo_manager(), "")
        form.values["DOUBAO_API_KEY"].set("dummy")
        form.show_advanced()
        self.assertEqual(form.basic.winfo_manager(), "")
        self.assertEqual(form.advanced.winfo_manager(), "grid")
        form.values["DOUBAO_HOTWORD_ID"].set("table")
        form.show_basic()
        self.assertEqual(form.config()["DOUBAO_HOTWORD_ID"], "table")
        self.assertEqual(form.config()["DOUBAO_API_KEY"], "dummy")

    def test_private_sync(self):
        form = s.SetupForm(self.root, "owner/notes", "trunk")
        self.assertEqual(form.github.winfo_manager(), "pack")
        with self.assertRaises(ValueError):
            form.config()
        form.values["GITHUB_TOKEN"].set("dummy")
        self.assertEqual(form.config()["GITHUB_BRANCH"], "trunk")
        self.assertEqual(form.config()["GITHUB_REPO"], "notes")
        s.validate(form.config())
        form.sync.set(False)
        self.assertEqual(form.config(), s.DEFAULTS)
        self.assertEqual(form.github.winfo_manager(), "")
        form.sync.set(True)
        self.assertEqual(form.github.winfo_manager(), "pack")

    def test_change_provider(self):
        form = s.SetupForm(self.root)
        for name in ("LLM", "STT"):
            form.values[name + "_API_KEY"].set("dummy")
            form.values[name + "_BASE_URL"].set("https://example.org")
            self.assertEqual(form.config()[name + "_API_KEY"], "")
        self.assertEqual(form.links["LLM_API_KEY"].winfo_manager(), "")
        form.values["LLM_BASE_URL"].set(s.DEFAULTS["LLM_BASE_URL"])
        self.assertEqual(form.links["LLM_API_KEY"].winfo_manager(), "grid")

    @patch("webbrowser.open")
    def test_creation_links_and_masks(self, browser):
        form = s.SetupForm(self.root, "owner/notes")
        for name, url in s.KEY_LINKS.items():
            self.assertEqual(form.entries[name].cget("show"), "*")
            form.values[name].set("dummy")
            form.links[name].invoke()
            actual = browser.call_args.args[0]
            if name == "GITHUB_TOKEN":
                self.assertEqual(actual.split("?")[0], url)
                params = parse_qs(urlsplit(actual).query)
                self.assertEqual(set(params), {"target_name", "name", "description", "contents"})
                self.assertEqual(params["target_name"], ["owner"])
                self.assertEqual(params["contents"], ["write"])
                self.assertIn("owner/notes", params["description"][0])
                self.assertNotIn("dummy", actual)
            else:
                browser.assert_called_with(url)
            self.assertTrue(url.startswith("https://"))
            self.assertNotIn("dummy", url)

    @patch("webbrowser.open")
    def test_token_tracks_current_repo(self, browser):
        form = s.SetupForm(self.root)
        form.sync.set(True)
        button = form.links["GITHUB_TOKEN"]
        button.invoke()
        browser.assert_not_called()
        form.values["GITHUB_OWNER"].set("new-owner")
        form.values["GITHUB_REPO"].set("my.notes")
        form.values["GITHUB_TOKEN"].set("dummy")
        form.values["GITHUB_REPO"].set("x" * 90)
        self.assertEqual(form.values["GITHUB_TOKEN"].get(), "")
        button.invoke()
        params = parse_qs(urlsplit(browser.call_args.args[0]).query)
        self.assertEqual(params["target_name"], ["new-owner"])
        self.assertLessEqual(len(params["name"][0]), 40)
        self.assertIsNone(s.github_token_url("owner", "notes&administration=write"))
