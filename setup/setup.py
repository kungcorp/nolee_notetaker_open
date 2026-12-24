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


def deploy(device, cfg):
    validate(cfg)
    require_private(cfg)
    def shell(command, data=None):
        return adb("shell", "-T", command, data=data, target=device).strip()
    run = "run-as " + PKG + " "
    shell("am force-stop " + PKG)
    try:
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


def wizard(device, repo=None, branch=None):
    import tkinter as tk
    from tkinter import ttk, messagebox
    root = tk.Tk()
    root.title("Notetaker Open · " + device)
    ttk.Label(root, text="Optional providers · blank keys disable services. Applying replaces ALL settings.\n"
              "Stop recording first. Check the API destination before entering a dedicated key.", padding=12).pack()
    tabs = ttk.Notebook(root)
    tabs.pack(fill="both", expand=True, padx=10)
    defaults = DEFAULTS.copy()
    if repo:
        defaults["GITHUB_OWNER"], defaults["GITHUB_REPO"] = repo.split("/")
        defaults["GITHUB_BRANCH"] = branch or "main"
    fields = {}
    for name, prefixes in [("Speech", ("DOUBAO_", "STT_")), ("Summary", ("LLM_", "SUMMARY_")),
                           ("Private notes", ("GITHUB_", "LOCAL_")), ("Voice ID", ("TENCENT_",)), ("Talk", ("NOLEE_",))]:
        frame = ttk.Frame(tabs, padding=10)
        tabs.add(frame, text=name)
        for key, default in defaults.items():
            if not key.startswith(prefixes):
                continue
            row = len(fields)
            ttk.Label(frame, text=key).grid(row=row, column=0, sticky="w")
            secret = any(s in key for s in ("KEY", "SECRET", "TOKEN"))
            entry = ttk.Entry(frame, width=46, show="*" if secret else "")
            entry.insert(0, default)
            entry.grid(row=row, column=1, pady=4)
            fields[key] = entry

    def act(test):
        cfg = {k: v.get().strip() for k, v in fields.items()}
        try:
            if cfg["NOLEE_TALK_ENABLED"].lower() not in ("true", "false"):
                raise ValueError("Talk accepts true or false.")
            cfg["NOLEE_TALK_ENABLED"] = cfg["NOLEE_TALK_ENABLED"].lower() == "true"
            validate(cfg)
            if test:
                if messagebox.askyesno("Provider checks", "Send sample text, silence and/or a repository metadata request to configured services? Charges may apply."):
                    messagebox.showinfo("Results", "\n".join(checks(cfg)) or "Local only. No probes selected.")
            elif messagebox.askyesno("Replace configuration", "Restart Open and replace all provider settings? Future recordings and pending work can go to enabled providers."):
                deploy(device, cfg)
                messagebox.showinfo("Notetaker Open", "Encrypted settings imported.")
                root.destroy()
        except error.HTTPError as exc:
            messagebox.showerror("Provider check", "HTTP " + str(exc.code))
        except (ValueError, RuntimeError) as exc:
            messagebox.showerror("Setup", str(exc) if str(exc).startswith(("Complete ", "Use ", "Talk ", "Import ", "ADB ")) else "Check provider settings.")
        except Exception:
            messagebox.showerror("Setup", "Check USB, network and provider settings. Import status unknown.")
    ttk.Button(root, text="Test selected providers", command=lambda: act(True)).pack(side="left", padx=12, pady=14)
    ttk.Button(root, text="Apply and restart Open", command=lambda: act(False)).pack(side="right", padx=12)
    root.mainloop()


def main():
    global PKG
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["check", "install", "configure", "export"])
    parser.add_argument("--onboarding-test", action="store_true", help="Use only the isolated onboarding build")
    parser.add_argument("--serial")
    parser.add_argument("--repo", help="Prefill OWNER/REPO in the private notes tab")
    parser.add_argument("--branch", help="Default branch of the private notes repo")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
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
        print("Installed", PKG)
    elif args.command == "configure":
        wizard(device, args.repo, args.branch)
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
