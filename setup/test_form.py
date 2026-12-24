"""Exercise the local wizard without touching devices, networks or real keys."""
import unittest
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
            browser.assert_called_with(url)
            self.assertTrue(url.startswith("https://"))
            self.assertNotIn("dummy", url)
