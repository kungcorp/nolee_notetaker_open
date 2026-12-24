"""Local debug deployment. No key files, command-line secrets or telemetry."""
import argparse
import base64
import io
import json
from pathlib import Path
import re
import subprocess
import tarfile
import time
from urllib import request, error, parse
import uuid
import wave

from setup_i18n import translator

ROOT = Path(__file__).resolve().parents[1]
PKG = "ai.nolee.notetaker.open.debug"
TEST_PKG = "ai.nolee.notetaker.open.onboarding.debug"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
DEFAULTS = dict(line.split("=", 1) for line in (ROOT / ".env.example").read_text().splitlines()
                if line and not line.startswith("#"))


def adb(*args, data=None, target=None, output=subprocess.PIPE):
    cmd = ["adb"] + (["-s", target] if target else []) + list(args)
    proc = subprocess.run(cmd, input=data, stdout=output, stderr=subprocess.PIPE, timeout=120)
    if proc.returncode:
        raise RuntimeError("ADB failed. Check USB authorization and the Open debug install.")
    return proc.stdout


def select(serial):
    devices = [row.split()[0] for row in adb("devices").decode().splitlines()
               if row.split()[1:] == ["device"]]
    if serial and serial in devices:
        return serial
    if serial or len(devices) != 1:
        raise RuntimeError("Connect one authorized device or specify --serial from adb devices.")
    return devices[0]


def validate(cfg):
    if not re.fullmatch(r"[0-9]{1,4}",cfg["LOCAL_RETENTION_DAYS"]):
        raise ValueError("Use 0 for unlimited retention or a number of days up to 9999.")
    for group in ("GITHUB_OWNER GITHUB_REPO GITHUB_TOKEN",
                  "TENCENT_SECRET_ID TENCENT_SECRET_KEY TENCENT_VOICEPRINT_GROUP"):
        fields = group.split()
        if any(cfg[f] for f in fields) and not all(cfg[f] for f in fields):
            raise ValueError("Complete or clear " + group)
    for field in ["GITHUB_OWNER", "GITHUB_REPO"]:
        if cfg[field] and not re.fullmatch(r"[\w-][\w.-]*", cfg[field], re.ASCII):
            raise ValueError("Use a plain GitHub owner and repository name.")
    if cfg["STT_API_KEY"]:
        speech = parse.urlsplit(cfg["STT_BASE_URL"])
        if cfg["DOUBAO_API_KEY"] or not cfg["STT_MODEL"] or speech.scheme != "https" or not speech.hostname or speech.username is not None or speech.query or speech.fragment:
            raise ValueError("Use one speech provider. Custom speech requires an HTTPS base and model.")
    if cfg["LLM_API_KEY"]:
        url = parse.urlsplit(cfg["LLM_BASE_URL"])
        if url.scheme != "https" or not url.hostname or url.username is not None or url.query or url.fragment or not cfg["LLM_MODEL"]:
            raise ValueError("Use an HTTPS API base without credentials or query, and a model ID.")


def require_private(cfg):
    if not cfg["GITHUB_TOKEN"]:
        return
    from moonshot import NoRedirect
    repo = cfg["GITHUB_OWNER"] + "/" + cfg["GITHUB_REPO"]
    req = request.Request("https://api.github.com/repos/" + repo,
                          headers={"Authorization": "Bearer " + cfg["GITHUB_TOKEN"]})
    with request.build_opener(NoRedirect).open(req, timeout=25) as res:
        if json.load(res).get("private") is not True:
            raise ValueError("Use a private GitHub repository for notes.")


def request_language(device, language):
    if language not in ("en", "zh-CN"):
        raise ValueError("Unsupported interface language")
    adb("shell", "-T", "run-as " + PKG + " sh -c 'umask 077 && mkdir -p files && "
        "cat > files/language.tmp && mv files/language.tmp files/language.import'",
        data=language.encode("ascii"), target=device)


def deploy(device, cfg, language=None):
    validate(cfg)
    require_private(cfg)
    def shell(command, data=None):
        return adb("shell", "-T", command, data=data, target=device).strip()
    run = "run-as " + PKG + " "
    shell("am force-stop " + PKG)
    try:
        if language:
            request_language(device, language)
        shell(run + "sh -c 'umask 077 && mkdir -p files && rm -f files/setup.status && "
              "cat > files/providers.tmp && mv files/providers.tmp files/providers.import'",
              json.dumps(cfg).encode())
        shell("am start -n " + PKG + "/ai.nolee.notetaker.MainActivity")
        for _ in range(25):
            time.sleep(.5)
            status = shell(run + "sh -c 'if test -f files/setup.status; then cat files/setup.status; fi'")
            if status == b"OK":
                return
            if status:
                break
        raise RuntimeError("Import unconfirmed. Check device unlock and Android Keystore.")
    finally:
        shell(run + "rm -f files/providers.tmp files/providers.import")


def export(device, dest):
    dest = dest.resolve()
    if dest.is_relative_to(ROOT) or dest.suffix != ".tar":
        raise ValueError("Choose a new .tar file outside this repository.")
    with dest.open("xb") as out:
        adb("shell", "run-as", PKG, "mkdir", "-p", "files/audio", "files/sessions", target=device)
        adb("exec-out", "run-as", PKG, "tar", "-cf", "-", "-C", "files", "audio", "sessions",
            target=device, output=out)
    with tarfile.open(dest) as archive:
        if not any(item.isfile() for item in archive):
            raise RuntimeError("No archived recordings or notes found.")


def checks(cfg):
    from moonshot import NoRedirect, test_key
    validate(cfg)
    opener = request.build_opener(NoRedirect)
    if cfg["LLM_API_KEY"]:
        yield test_key(cfg["LLM_BASE_URL"].rstrip("/"), cfg["LLM_MODEL"], cfg["LLM_API_KEY"],
                       cfg["LLM_REASONING_EFFORT"])
    if cfg["STT_API_KEY"]:
        yield "Custom STT requires a spoken device test"
    if cfg["DOUBAO_API_KEY"]:
        buf = io.BytesIO()
        with wave.open(buf, "wb") as wav:
            wav.setparams((1, 2, 16000, 0, "NONE", ""))
            wav.writeframes(bytes(32000))
        payload = {"user": {"uid": "setup"}, "audio": {"format": "wav",
                   "data": base64.b64encode(buf.getvalue()).decode()}, "request": {"model_name": "bigmodel"}}
        req = request.Request("https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash",
                              json.dumps(payload).encode(), {"Content-Type": "application/json",
                              "X-Api-Key": cfg["DOUBAO_API_KEY"], "X-Api-Resource-Id": cfg["DOUBAO_ASR_RESOURCE_ID"],
                              "X-Api-Request-Id": str(uuid.uuid4()), "X-Api-Sequence": "-1"})
        with opener.open(req, timeout=40) as res:
            code = res.headers.get("X-Api-Status-Code", "")
            yield "Doubao silence probe " + (code if code.isdecimal() else "unconfirmed")
    if cfg["GITHUB_TOKEN"]:
        require_private(cfg)
        yield "GitHub private repo found"


KEY_LINKS = {
    "DOUBAO_API_KEY": "https://console.volcengine.com/speech/new/setting/apikeys?projectName=default",
    "LLM_API_KEY": "https://platform.deepseek.com/api_keys",
    "GITHUB_TOKEN": "https://github.com/settings/personal-access-tokens/new",
    "TENCENT_SECRET_KEY": "https://console.cloud.tencent.com/cam/capi",
}

def valid_destination(owner, repo):
    return bool(re.fullmatch(r"[A-Za-z0-9-]+", owner)
                and re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]*", repo))


def github_token_url(owner, repo):
    """GitHub supports owner and permission templates, but repo selection stays in GitHub."""
    if not valid_destination(owner, repo):
        return None
    params = {
        "target_name": owner,
        "name": f"Nolee Notetaker {repo[:17]} {uuid.uuid4().hex[:6]}",
        "description": f"Sync private Markdown notes to {owner}/{repo} from Nolee Notetaker.",
        "contents": "write",
    }
    return KEY_LINKS["GITHUB_TOKEN"] + "?" + parse.urlencode(params)


ADVANCED = {
    "Speech": [
        ("DOUBAO_ASR_RESOURCE_ID", "Doubao resource ID"),
        ("DOUBAO_HOTWORD_ID", "Hotword ID"),
        ("STT_BASE_URL", "Custom speech URL"),
        ("STT_MODEL", "Speech model"),
        ("STT_API_KEY", "Speech API key"),
    ],
    "Summaries": [
        ("LLM_BASE_URL", "Provider URL"),
        ("LLM_MODEL", "Model"),
        ("LLM_REASONING_EFFORT", "Reasoning effort"),
        ("SUMMARY_PROMPT", "Summary prompt"),
    ],
    "Private notes": [
        ("GITHUB_OWNER", "GitHub owner"),
        ("GITHUB_REPO", "Repository"),
        ("GITHUB_BRANCH", "Branch"),
        ("LOCAL_RETENTION_DAYS", "Local retention (days)"),
    ],
    "Voice ID": [
        ("TENCENT_SECRET_ID", "Tencent secret ID"),
        ("TENCENT_SECRET_KEY", "Tencent secret key"),
        ("TENCENT_REGION", "Region"),
        ("TENCENT_VOICEPRINT_GROUP", "Voiceprint group"),
    ],
    "Talk": [("NOLEE_TALK_ENABLED", "Enable Nolee Talk")],
}


class SetupForm:
    def __init__(self, root, repo=None, branch=None, language=None):
        tr = translator(language)
        import tkinter as tk
        from tkinter import ttk
        import webbrowser

        self.values = v = {k: tk.StringVar(root, value=x) for k, x in DEFAULTS.items()}
        self.sync = tk.BooleanVar(root, value=bool(repo))
        if repo:
            owner, name = repo.split("/")
            v["GITHUB_OWNER"].set(owner)
            v["GITHUB_REPO"].set(name)
            v["GITHUB_BRANCH"].set(branch or "main")

        self.basic = basic = ttk.Frame(root, padding=16)
        self.advanced = advanced = ttk.Frame(root, padding=16)
        for page in (basic, advanced):
            page.grid(row=0, column=0, sticky="nsew")
        root.columnconfigure(0, weight=1)
        root.rowconfigure(0, weight=1)
        self.labels = {}
        self.entries = {}
        self.links = {}

        def open_link(key):
            url = KEY_LINKS[key]
            if key == "GITHUB_TOKEN":
                url = github_token_url(v["GITHUB_OWNER"].get().strip(), v["GITHUB_REPO"].get().strip())
            if url:
                webbrowser.open(url)

        def field(parent, row, key, label):
            parent.columnconfigure(1, weight=1)
            self.labels[key] = ttk.Label(parent, text=tr(label))
            self.labels[key].grid(row=row, column=0, sticky="w", padx=(0, 10))
            if key == "NOLEE_TALK_ENABLED":
                entry = ttk.Checkbutton(parent, variable=v[key], onvalue="true", offvalue="false")
            else:
                secret = any(word in key for word in ("KEY", "TOKEN", "SECRET"))
                entry = ttk.Entry(parent, textvariable=v[key], width=30, show="*" if secret else "")
            entry.grid(row=row, column=1, sticky="ew", pady=5)
            self.entries[key] = entry
            if key in KEY_LINKS:
                link = ttk.Button(parent, text=tr("Create token") if key == "GITHUB_TOKEN" else tr("Create key"),
                                  command=lambda: open_link(key))
                link.grid(row=row, column=2, padx=(8, 0))
                self.links[key] = link

        def hint(parent, text):
            ttk.Label(parent, text=tr(text), wraplength=495, justify="left").pack(anchor="w", pady=5)

        ai = ttk.LabelFrame(basic, text=tr("Transcription and summaries"), padding=10)
        ai.pack(fill="x")
        field(ai, 0, "DOUBAO_API_KEY", "Doubao API key")
        field(ai, 1, "LLM_API_KEY", "DeepSeek API key")
        destination = ttk.Label(ai, wraplength=465)
        destination.grid(row=2, column=0, columnspan=3, sticky="w", pady=(4, 0))

        self.github = github = ttk.LabelFrame(basic, text=tr("Private notes"), padding=10)
        sync_toggle = ttk.Checkbutton(basic, text=tr("Sync notes to a private GitHub repository"), variable=self.sync)
        sync_toggle.pack(anchor="w", pady=(14, 5))
        target = ttk.Label(github, wraplength=465)
        target.grid(row=0, column=0, columnspan=3, sticky="w")
        field(github, 1, "GITHUB_TOKEN", "GitHub token")
        instructions = ttk.Label(github, wraplength=465, justify="left")
        instructions.grid(row=2, column=0, columnspan=3, sticky="w")
        footer = ttk.Frame(basic)
        footer.pack(fill="x")
        ttk.Button(footer, text=tr("Advanced Settings"), command=self.show_advanced).pack(anchor="w", pady=6)
        hint(footer, "Stop recording before applying. This replaces all settings and may upload pending recordings.")

        ttk.Label(advanced, text=tr("Advanced Settings")).pack(anchor="w", pady=(0, 8))
        tabs = ttk.Notebook(advanced)
        tabs.pack(fill="both", expand=True)
        tips = {
            "Speech": "For custom speech, clear the Doubao key and fill in the custom URL, model and key.",
            "Summaries": "Enter the matching key on the main screen. Changing the provider URL clears the previous key.",
            "Private notes": "Use a private repository with an existing branch. Set retention to 0 to keep synced recordings indefinitely.",
            "Voice ID": "Use restricted Tencent credentials. Enroll speakers only with their consent.",
            "Talk": "Activate Nolee AI in Launcher before enabling Talk.",
        }
        for name, fields in ADVANCED.items():
            page = ttk.Frame(tabs, padding=10)
            tabs.add(page, text=tr(name))
            for i, (key, label) in enumerate(fields):
                field(page, i, key, label)
            ttk.Label(page, text=tr(tips[name]), wraplength=445).grid(row=len(fields), column=0, columnspan=3, sticky="w", pady=8)
        ttk.Button(advanced, text=tr("Back to setup"), command=self.show_basic).pack(anchor="w", pady=(10, 0))

        def refresh(*_):
            custom = v["LLM_BASE_URL"].get().strip().rstrip("/") != DEFAULTS["LLM_BASE_URL"]
            self.labels["LLM_API_KEY"].configure(
                text=tr("Summary API key") if custom else tr("DeepSeek API key"))
            link = self.links["LLM_API_KEY"]
            if custom:
                link.grid_remove()
            else:
                link.grid()
            speech = v["STT_BASE_URL"].get().strip() if v["STT_API_KEY"].get() else tr("Doubao")
            summary = v["LLM_BASE_URL"].get().strip() if custom else "DeepSeek"
            destination.configure(text=tr("{speech} transcribes audio. {summary} summarizes transcripts.").format(
                speech=speech, summary=summary))
            if self.sync.get():
                github.pack(fill="x", after=sync_toggle)
            else:
                github.pack_forget()
            owner, name, ref = (v["GITHUB_" + part].get().strip() for part in ("OWNER", "REPO", "BRANCH"))
            ready = valid_destination(owner, name)
            self.links["GITHUB_TOKEN"].state(["!disabled" if ready else "disabled"])
            target.configure(text=f"{owner}/{name}  /  {ref}" if ready else
                             tr("Choose your repository in Advanced Settings > Private notes."))
            instructions.configure(text=tr(
                'On GitHub, choose "Only select repositories" and select {owner}/{name}. '
                'Check Contents is Read and write, review expiration, then generate and paste the token here.'
            ).format(owner=owner, name=name) if ready else "")

        for key in ("GITHUB_OWNER", "GITHUB_REPO"):
            v[key].trace_add("write", lambda *_: v["GITHUB_TOKEN"].set(""))
        for name in ("LLM_BASE_URL", "STT_BASE_URL"):
            key = name.replace("BASE_URL", "API_KEY")
            v[name].trace_add("write", lambda *_, key=key: v[key].set(""))
        for var in (self.sync, v["GITHUB_OWNER"], v["GITHUB_REPO"], v["GITHUB_BRANCH"],
                    v["LLM_BASE_URL"], v["STT_BASE_URL"], v["STT_API_KEY"]):
            var.trace_add("write", refresh)
        refresh()
        self.show_basic()

    def show_basic(self):
        self.advanced.grid_remove()
        self.basic.grid()

    def show_advanced(self):
        self.basic.grid_remove()
        self.advanced.grid()

    def config(self):
        cfg = {k: var.get().strip() for k, var in self.values.items()}
        if not self.sync.get():
            for key in cfg:
                if key.startswith("GITHUB_"):
                    cfg[key] = DEFAULTS[key]
        elif not all(cfg[k] for k in ("GITHUB_OWNER", "GITHUB_REPO", "GITHUB_BRANCH", "GITHUB_TOKEN")):
            raise ValueError("Complete the GitHub token and repository in Private notes or turn off sync.")
        return cfg


def wizard(device, repo=None, branch=None, language=None):
    tr = translator(language)
    import tkinter as tk
    from tkinter import ttk, messagebox
    root = tk.Tk()
    root.title(tr("Nolee Notetaker"))
    root.minsize(550, 360)
    form = SetupForm(root, repo, branch, language)

    def act(test):
        try:
            cfg = form.config()
            if cfg["NOLEE_TALK_ENABLED"].lower() not in ("true", "false"):
                raise ValueError("Talk accepts true or false.")
            cfg["NOLEE_TALK_ENABLED"] = cfg["NOLEE_TALK_ENABLED"].lower() == "true"
            validate(cfg)
            if not test and not ((cfg["DOUBAO_API_KEY"] or cfg["STT_API_KEY"]) and cfg["LLM_API_KEY"]):
                if not messagebox.askyesno(tr("Incomplete AI setup"), tr("Transcription and summaries need both a speech key and a summary key. Continue with limited features?")):
                    return
            if test:
                if messagebox.askyesno(tr("Provider checks"), tr("Send sample text, silence and/or a repository metadata request to configured services? Charges may apply.")):
                    messagebox.showinfo(tr("Results"), "\n".join(map(tr, checks(cfg))) or tr("Local only. No probes selected."))
            elif messagebox.askyesno(tr("Replace configuration"), tr("Restart Notetaker and replace all provider settings? Future recordings and pending work can go to enabled providers.")):
                deploy(device, cfg, language)
                messagebox.showinfo(tr("Nolee Notetaker"), tr("Encrypted settings imported."))
                root.destroy()
        except error.HTTPError as exc:
            messagebox.showerror(tr("Provider check"), "HTTP " + str(exc.code))
        except (ValueError, RuntimeError) as exc:
            messagebox.showerror(tr("Setup"), tr(str(exc)) if str(exc).startswith(("Complete ", "Use ", "Talk ", "Import ", "ADB ")) else tr("Check provider settings."))
        except Exception:
            messagebox.showerror(tr("Setup"), tr("Check USB, network and provider settings. Import status unknown."))
    actions = ttk.Frame(form.basic)
    actions.pack(fill="x")
    ttk.Button(actions, text=tr("Test selected providers"), command=lambda: act(True)).pack(side="left", padx=12, pady=14)
    ttk.Button(actions, text=tr("Apply and restart"), command=lambda: act(False)).pack(side="right", padx=12)
    root.mainloop()


def main():
    global PKG
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["check", "install", "configure", "export"])
    parser.add_argument("--onboarding-test", action="store_true", help="Use only the isolated onboarding build")
    parser.add_argument("--language", choices=["en", "zh-CN"], help="Set the app and setup form language")
    parser.add_argument("--serial")
    parser.add_argument("--repo", help="Prefill OWNER/REPO for private sync")
    parser.add_argument("--branch", help="Default branch of the private notes repo")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    if args.language and args.command not in ("install", "configure"):
        parser.error("--language works with install or configure")
    if args.repo and (args.command != "configure" or not re.fullmatch(r"[\w-]+/[\w-][\w.-]*", args.repo, re.ASCII)):
        parser.error("Use configure --repo OWNER/REPO")
    if args.branch and not args.repo:
        parser.error("--branch requires --repo")
    if args.onboarding_test:
        PKG = TEST_PKG
    print("Target package", PKG)
    device = select(args.serial)
    print("Selected device", device)
    if args.command == "install":
        if not APK.is_file():
            raise RuntimeError("Build :app:assembleDebug first.")
        metadata = json.loads((APK.parent / "output-metadata.json").read_text(encoding="utf8"))
        if metadata.get("applicationId") != PKG:
            raise RuntimeError("Build and setup targets differ. Match -PonboardingTest with --onboarding-test, or omit both.")
        if b"Success" not in adb("install", "-r", str(APK), target=device):
            raise RuntimeError("Installation failed. Check the debug signature.")
        if args.language:
            request_language(device, args.language)
        print("Installed", PKG)
    elif args.command == "configure":
        wizard(device, args.repo, args.branch, args.language)
    elif args.command == "export":
        if not args.out:
            parser.error("Provide --out PATH.tar")
        export(device, args.out)
        print("Exported local archive.")


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError, subprocess.TimeoutExpired, tarfile.TarError) as exc:
        raise SystemExit(str(exc))
