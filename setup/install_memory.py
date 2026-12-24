"""Install a self-contained recall skill without changing existing agents or Git settings."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
NAME = "recalling-nolee-memory-open"


def install(repo, target, owner, sync):
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9-]*/[a-zA-Z0-9_][a-zA-Z0-9_.-]*",repo):
        raise ValueError("Use owner/repository.")
    dest = target.expanduser().resolve()/NAME
    dest.mkdir(parents=True, exist_ok=False)
    cli = dest/"nolee_memory.py"
    shutil.copyfile(ROOT/"memory-tools"/cli.name,cli)
    (dest/"vault.json").write_text(json.dumps(dict(repo=repo,owner=owner)),encoding="utf8")
    skill = (ROOT/"skills"/NAME/"SKILL.md").read_text(encoding="utf8")
    if sys.platform == "darwin":
        skill = skill.replace('python "__NOLEE_MEMORY_CLI__"', 'python3 "__NOLEE_MEMORY_CLI__"')
    (dest/"SKILL.md").write_text(skill.replace("__NOLEE_MEMORY_CLI__",cli.as_posix()),encoding="utf8")
    print("Installed", dest)
    if sync:
        subprocess.run([sys.executable,str(cli),"sync"],check=True)


if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("repo")
    p.add_argument("--owner",default="Owner",help="Comma-separated aliases for --mine")
    g=p.add_mutually_exclusive_group(required=True)
    g.add_argument("--agent",choices=["codex","claude"])
    g.add_argument("--skills-dir",type=Path,help="Custom skills directory")
    p.add_argument("--sync",action="store_true",help="Check private access and clone Markdown")
    args=p.parse_args()
    directory=args.skills_dir or Path.home()/(".agents" if args.agent=="codex" else ".claude")/"skills"
    try:
        install(args.repo,directory,args.owner,args.sync)
    except FileExistsError:
        sys.exit("Destination already exists. Select a separate skills directory.")
    except ValueError as exc:
        sys.exit(str(exc))
