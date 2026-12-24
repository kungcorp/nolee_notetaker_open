#!/usr/bin/env python3
"""nolee-memory - retrieval over the private Notetaker Open vault.

Two-stage recall by design:
  1. `find` narrows by date / time-of-day / person / keyword, returning titles+summaries.
  2. `show` pulls the full transcript for the few sessions that actually matter.

Stdlib only. Reads a local clone of the vault, auto-pulling when stale.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from datetime import date, datetime, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CONFIG = ROOT / "vault.json"
settings = json.loads(CONFIG.read_text(encoding="utf-8")) if CONFIG.is_file() else {}
REPO = os.environ.get("NOTETAKER_OPEN_REPO", settings.get("repo",""))
if REPO and not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9-]*/[a-zA-Z0-9_][a-zA-Z0-9_.-]*",REPO):
    sys.exit("Expected a GitHub owner/repository name.")
VAULT = Path(os.environ.get("NOTETAKER_OPEN_VAULT", Path.home()/".nolee-notetaker-open"/REPO))
STAMP = VAULT / ".git" / "notetaker-last-sync"
SYNC_MAX_AGE = 600  # seconds; commands only hit the network if the clone is older than this
SHOW_MAX = 5        # transcripts `show` will print before demanding a narrower id

TOD = {
    "morning": ("05:00", "12:00"),
    "afternoon": ("12:00", "18:00"),
    "evening": ("18:00", "23:00"),
    "night": ("23:00", "05:00"),
    "lunch": ("11:00", "14:00"),
    "dinner": ("17:30", "21:30"),
    "day": ("05:00", "23:00"),
}

# Must stay in step with SessionFolders.kt in Nolee_Notetaker. "ambient" is audio the watch
# merely overheard - TV, ads, music, other people's conversations - and is excluded from results
# unless asked for. "inbox" means the classifier failed and the session needs a look.
FOLDERS = ("work", "personal", "ambient", "inbox")
DEFAULT_FOLDERS = ("work", "personal", "inbox")

# Diarization labels the wearer inconsistently ("Possible Owner", "Owner", ...).
# Substring-matched, case-insensitively, against speaker labels and frontmatter participants.
# It is the diarizer's guess, so --mine is a precision filter, not ground truth.
OWNER = [w.strip().lower() for w in os.environ.get(
    "NOTETAKER_OPEN_OWNER", settings.get("owner","Owner")).split(",") if w.strip()]

FM_RE = re.compile(r"\A---\s*\n(.*?)\n---\s*\n", re.S)
SPEAKER_RE = re.compile(r"^\[[^\]]*\]\s+([^:\n]{1,60}):", re.M)
STEM_RE = re.compile(r"^(\d{4}-\d{2}-\d{2})T(\d{2})-(\d{2})-(\d{2})(?:-([0-9a-z]{2,8}))?$")

DASH = "—"
MID = "·"
NDASH = "–"


# ---------------------------------------------------------------- vault sync

def _run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", **kw)


def sync(force: bool = False, quiet: bool = True) -> None:
    """Clone the vault if missing, else fast-forward. Warn on stale reads. Fail an explicit sync if refresh fails."""
    if not REPO:
        sys.exit("Set NOTETAKER_OPEN_REPO to the private owner/repository first.")
    if not (VAULT / ".git").exists():
        visibility = _run(["gh","repo","view",REPO,"--json","isPrivate","--jq",".isPrivate"])
        if visibility.returncode or visibility.stdout.strip() != "true":
            sys.exit("Cannot confirm a private vault. Check gh auth and repository access.")
        VAULT.parent.mkdir(parents=True, exist_ok=True)
        r = _run(["gh", "repo", "clone", REPO, str(VAULT)])
        if r.returncode:
            sys.exit("nolee-memory: cannot clone %s\n%s" % (REPO, r.stderr.strip()))
        STAMP.write_text(str(datetime.now().timestamp()), encoding="utf-8")
        return

    remote = _run(["git","-C",str(VAULT),"remote","get-url","origin"]).stdout.strip()
    name = remote.removesuffix(".git").lower()
    if name not in ("https://github.com/"+REPO.lower(), "git@github.com:"+REPO.lower(), "ssh://git@github.com/"+REPO.lower()):
        sys.exit("Vault origin mismatch. Refusing to read or update this checkout.")
    if not force:
        try:
            age = datetime.now().timestamp() - float(STAMP.read_text(encoding="utf-8"))
            if age < SYNC_MAX_AGE:
                return
        except (OSError, ValueError):
            pass

    r = _run(["git", "-C", str(VAULT), "pull", "--ff-only", "--quiet"])
    if r.returncode:
        print("Sync failed. Results may be stale.", file=sys.stderr)
        if force:
            sys.exit(1)
    else:
        STAMP.write_text(str(datetime.now().timestamp()), encoding="utf-8")


# ------------------------------------------------------------- date parsing

def parse_day(s: str) -> date:
    s = s.strip().lower()
    today = date.today()
    if s in ("today", "now"):
        return today
    if s == "yesterday":
        return today - timedelta(days=1)
    # -3d / 3d / "3 days ago" / 2w all mean "N units back". The bare forms exist
    # because argparse eats a leading dash as an option flag.
    m = re.fullmatch(r"-?(\d+)\s*([dw])(?:\s*ago)?", s) or \
        re.fullmatch(r"-?(\d+)\s*(d)ays?\s*ago", s) or \
        re.fullmatch(r"-?(\d+)\s*(w)eeks?\s*ago", s)
    if m:
        n = int(m.group(1)) * (7 if m.group(2) == "w" else 1)
        return today - timedelta(days=n)
    for fmt in ("%Y-%m-%d", "%Y/%m/%d", "%m-%d", "%m/%d"):
        try:
            d = datetime.strptime(s, fmt).date()
            return d if "%Y" in fmt else d.replace(year=today.year)
        except ValueError:
            continue
    raise argparse.ArgumentTypeError(
        "unparseable date: %r (use YYYY-MM-DD, today, yesterday, -3d)" % s)


def parse_clock(s: str) -> int:
    """'14:30' -> minutes since midnight."""
    m = re.fullmatch(r"(\d{1,2}):?(\d{2})?", s.strip())
    if not m:
        raise argparse.ArgumentTypeError("unparseable time: %r (use HH:MM)" % s)
    return int(m.group(1)) * 60 + int(m.group(2) or 0)


# ------------------------------------------------------------ session model

def _frontmatter(text: str) -> dict:
    m = FM_RE.match(text)
    if not m:
        return {}
    fm = {}
    for line in m.group(1).splitlines():
        if ":" not in line:
            continue
        k, _, v = line.partition(":")
        fm[k.strip()] = v.strip()
    return fm


def _participants(fm: dict) -> list:
    """The vault writes participants as [\\"A\\", \\"B\\"] - escaped, not valid YAML."""
    raw = fm.get("participants", "").replace("\\", "")
    return [p.strip() for p in re.findall(r'"([^"]+)"', raw) if p.strip()]


def _sections(body: str) -> dict:
    out = {"title": "", "summary": "", "key points": "", "action items": "", "transcript": ""}
    tm = re.search(r"^#\s+(.+)$", body, re.M)
    if tm:
        out["title"] = tm.group(1).strip()
    parts = re.split(r"^##\s+(.+?)\s*$", body, flags=re.M)
    for name, chunk in zip(parts[1::2], parts[2::2]):
        out[name.strip().lower()] = chunk.strip()
    return out


class Session(object):
    __slots__ = ("id", "path", "day", "minute", "dt", "end", "text", "fm", "participants", "folder",
                 "device", "ambient", "title", "summary", "key_points", "action_items", "transcript")

    def __init__(self, path: Path):
        self.path = path
        self.id = path.stem
        m = STEM_RE.match(self.id)
        if not m:
            raise ValueError(self.id)
        self.day = date.fromisoformat(m.group(1))
        hh, mm, ss = int(m.group(2)), int(m.group(3)), int(m.group(4))
        self.minute = hh * 60 + mm
        self.dt = datetime.combine(self.day, datetime.min.time()).replace(
            hour=hh, minute=mm, second=ss)
        self.text = path.read_text(encoding="utf-8", errors="replace")
        self.fm = _frontmatter(self.text)
        self.participants = _participants(self.fm)
        filed = self.fm.get("folder", "").strip().strip('"').lower()
        parent = path.parent.name
        self.folder = filed if filed in FOLDERS else (parent if parent in FOLDERS else "inbox")
        # Which watch recorded this. Frontmatter carries a readable label; the id suffix is the
        # bare device code, and older sessions predate both.
        self.device = (self.fm.get("device", "").strip().strip('"')
                       or m.group(5) or "")
        # What an ambient session actually was: music / television / advertising / other people.
        # A list, not a folder - one car journey is several at once.
        self.ambient = [k.strip().lower() for k in
                        self.fm.get("ambient", "").strip().strip('"').split(",") if k.strip()]
        s = _sections(FM_RE.sub("", self.text, count=1))
        self.title = s["title"]
        self.summary = s["summary"]
        self.key_points = s["key points"]
        self.action_items = s["action items"]
        self.transcript = s["transcript"]
        self.end = self.dt + timedelta(seconds=1)
        try:
            end = datetime.fromisoformat(self.fm.get("ended_at", "").strip('"')).replace(tzinfo=None)
            if end > self.dt:
                self.end = end
        except ValueError:
            stamps = re.findall(r"(?m)^\[(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)\]", self.transcript)
            if stamps:
                try:
                    self.end = max(self.end, datetime.fromisoformat(stamps[-1]) + timedelta(seconds=1))
                except ValueError:
                    pass

    @property
    def speakers(self) -> list:
        seen, out = set(), []
        for name in SPEAKER_RE.findall(self.transcript):
            n = name.strip()
            if n not in seen:
                seen.add(n)
                out.append(n)
        return out

    def scope_text(self, scope: str) -> str:
        """What -q searches. Never the frontmatter: `device: "Nolee Devkit Ultra"` would make
        every session match "nolee". Participants stay searchable - a name is a fair thing to
        grep for when --who comes up empty."""
        written = (self.title, self.summary, self.key_points, self.action_items)
        if scope == "summary":
            return "\n".join(written)
        if scope == "transcript":
            return self.transcript
        return "\n".join(written + (self.transcript, " ".join(self.participants)))

    def to_json(self, detail: str) -> dict:
        d = {
            "id": self.id,
            "folder": self.folder,
            "device": self.device,
            "ambient": self.ambient,
            "when": self.dt.isoformat(sep=" "),
            "ended_at": self.end.isoformat(sep=" "),
            "weekday": self.dt.strftime("%a"),
            "title": self.title,
            "participants": self.participants,
            "n_open_action_items": len(re.findall(r"^- \[ \]", self.action_items, re.M)),
        }
        if detail in ("summary", "full"):
            d["summary"] = self.summary
            d["key_points"] = self.key_points
            d["action_items"] = self.action_items
        if detail == "full":
            d["speakers"] = self.speakers
            d["transcript"] = self.transcript
        return d


def load_sessions() -> list:
    if not REPO and not os.environ.get("NOTETAKER_OPEN_VAULT"):
        sys.exit("No Open vault configured.")
    d = VAULT / "sessions"
    if not d.is_dir():
        # A freshly reset vault legitimately has no sessions/ yet - that is not a setup error.
        if (VAULT / ".git").exists():
            print("The vault is synced but holds no sessions yet.")
            raise SystemExit(0)
        sys.exit("nolee-memory: no vault at %s - run `nolee_memory.py sync` first" % VAULT)
    out = []
    for p in sorted(d.rglob("*.md")):
        try:
            out.append(Session(p))
        except (ValueError, OSError):
            continue
    return out


# ---------------------------------------------------------------- filtering

def in_tod(minute: int, lo: int, hi: int) -> bool:
    return lo <= minute < hi if lo <= hi else (minute >= lo or minute < hi)


def compile_terms(raw, as_regex: bool) -> list:
    """-q holds literal text unless --regex is given; a bad pattern must not traceback."""
    out = []
    for term in raw or []:
        if not term:
            continue
        try:
            out.append(re.compile(term if as_regex else re.escape(term), re.I))
        except re.error as exc:
            sys.exit("nolee-memory: bad --regex pattern %r (%s). Drop --regex to match it "
                     "literally." % (term, exc))
    return out


def build_filter(a):
    lo = hi = None
    if a.tod:
        s, e = TOD[a.tod]
        lo, hi = parse_clock(s), parse_clock(e)
    if a.after is not None:
        lo = a.after
    if a.before is not None:
        hi = a.before
    terms = compile_terms(a.q, getattr(a, "regex", False))
    who = [w.lower() for w in (a.who or [])]
    return lo, hi, terms, who


def wanted_folders(a) -> tuple:
    if a.folder:
        return tuple(a.folder)
    if a.ambient:          # asking about overheard audio means you want the ambient folder
        return ("ambient",)
    return FOLDERS if a.all_folders else DEFAULT_FOLDERS


def overlaps(start, end, since, until, lo, hi):
    """Half-open local time windows. Overnight windows start on the requested day."""
    lo = 0 if lo is None else lo
    hi = 1440 if hi is None else hi
    first = start.date()
    if hi < lo:
        first -= timedelta(days=1)
        hi += 1440
    if since:
        first = max(first, since)
    last = min(end.date(), until) if until else end.date()
    if first > last or lo == hi:
        return False
    midnight = datetime.combine(first, datetime.min.time())
    if midnight + timedelta(minutes=hi) <= start:
        midnight += timedelta(days=1)
    return midnight.date() <= last and midnight + timedelta(minutes=lo) < end


def matches(s: Session, a, lo, hi, terms, who, fuzzy: bool = False) -> bool:
    if s.folder not in wanted_folders(a):
        return False
    if not overlaps(s.dt, s.end, a.since, a.until, lo, hi):
        return False
    if who or a.mine:
        hay = " ".join(s.participants + s.speakers).lower()
        if who and not any(w in hay for w in who):
            return False
        if a.mine and not any(w in hay for w in OWNER):
            return False
    if terms:
        if fuzzy:
            if not fuzzy_hits(s, a.q or [], a.scope):
                return False
        else:
            hay = s.scope_text(a.scope)
            hit = [t for t in terms if t.search(hay)]
            if (len(hit) != len(terms)) if a.all_terms else (not hit):
                return False
    if a.device and not any(d.lower() in s.device.lower() for d in a.device):
        return False
    if a.ambient and not any(k in s.ambient for k in (x.lower() for x in a.ambient)):
        return False
    if a.has_todos and not re.search(r"^- \[ \]", s.action_items, re.M):
        return False
    return True


def relevance(s: Session, terms) -> int:
    """How well a session answers the query, so --limit drops weak matches, not old ones.

    Scored per distinct term by the most specific place it appears: a title hit is worth more
    than a passing mention in speech. Without this, one junk term in a bilingual OR query
    floods the result set and buries the session that matched the distinctive one.
    """
    score = 0
    for term in terms:
        if term.search(s.title):
            score += 3
        elif term.search(s.summary) or term.search(s.key_points) or term.search(s.action_items):
            score += 2
        elif term.search(s.transcript):
            score += 1
    return score


def context_lines(s: Session, terms, n: int) -> list:
    if not terms or n <= 0:
        return []
    out = []
    for line in s.scope_text("all").splitlines():
        if any(t.search(line) for t in terms):
            out.append(line.strip())
            if len(out) >= n:
                break
    return out



# ------------------------------------------------------------ fuzzy fallback

TOKEN_RE = re.compile(r"[0-9A-Za-zÀ-ɏ]+|[一-鿿]")
FUZZY_MIN_LEN = 5   # below this, near-misses are overwhelmingly other real words


def _budget(term: str) -> int:
    """Edits a term may absorb, measured against the real corpus rather than guessed.

    Short terms have dense neighbourhoods: at two edits "nolee" reaches "note" (27 uses),
    "notes" (25) and "none", which would flood every result. Long terms have sparse ones -
    nothing in 491 sessions sits within two edits of "cyberport" except itself. So the budget
    is 1 up to eight characters and 2 beyond, not a fixed ratio.
    """
    if len(term) < FUZZY_MIN_LEN:
        return 0
    return 1 if len(term) <= 8 else 2


def _within(a: str, b: str, budget: int) -> bool:
    """Bounded Levenshtein: bail as soon as the row minimum exceeds the budget."""
    if abs(len(a) - len(b)) > budget:
        return False
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        if min(cur) > budget:
            return False
        prev = cur
    return prev[-1] <= budget


def _latin(tok: str) -> bool:
    return tok[0] < "一"


def _candidates(text: str) -> set:
    """Words, plus adjacent pairs glued together. The pairs matter more than the words: the
    commonest failure is a name split across a space - "Nolee" heard as "no lie". Pairs are
    only glued within one script, since Han text tokenises per character and gluing across
    the boundary manufactures tens of thousands of junk candidates."""
    words = TOKEN_RE.findall(text.lower())
    out = set(words)
    out.update(a + b for a, b in zip(words, words[1:]) if _latin(a) == _latin(b))
    return out


def fuzzy_hits(s: Session, raw_terms: list, scope: str) -> list:
    """Which spellings in this session are near-misses of the query. Returned, not just tested,
    so the caller can show what it actually matched on - a silent fuzzy hit is unauditable."""
    found = []
    pool = None
    for term in raw_terms:
        key = term.lower().replace(" ", "")
        if len(key) < FUZZY_MIN_LEN:
            continue
        if pool is None:
            pool = _candidates(s.scope_text(scope))
        budget = _budget(key)
        for cand in pool:
            if cand != key and _within(key, cand, budget):
                found.append((term, cand))
                break
    return found


# ------------------------------------------------------------------- output

def emit_find(hits: list, a, terms, total: int = None, fuzzy: bool = False) -> None:
    if a.format == "json":
        print(json.dumps([s.to_json(a.detail) for s in hits], ensure_ascii=False, indent=2))
        return
    if a.format == "ids":
        print("\n".join(s.id for s in hits))
        return
    if not hits:
        print("No sessions matched, exactly or approximately. Widen the date range, drop --who, "
              "or try the other language.")
        return
    if fuzzy:
        print("No exact match; these are near-spellings, which transcription errors often are.\n"
              "Each entry shows what it actually matched - check it before trusting it.\n")

    if total is not None and total > len(hits):
        print("showing %d of %d matches, %s\n"
              % (len(hits), total, "strongest first" if terms else "most recent first"))
    else:
        print("%d session(s)\n" % len(hits))
    for s in hits:
        who = ", ".join(s.participants) or DASH
        dev = ("  %s %s" % (MID, s.device)) if s.device else ""
        if s.ambient:
            dev = ("  %s %s" % (MID, "/".join(s.ambient))) + dev
        print("### %s  %s  %s  %s  [%s]%s" % (s.id, MID, s.dt.strftime("%a %d %b, %H:%M"),
                                              MID, s.folder, dev))
        print("**%s**" % (s.title or "(untitled)"))
        print("people: %s" % who)
        if a.detail != "titles":
            if s.summary:
                print("\n%s" % s.summary)
            if a.detail == "full":
                if s.key_points:
                    print("\n**Key points**\n%s" % s.key_points)
                if s.action_items.strip():
                    print("\n**Action items**\n%s" % s.action_items)
        for term, got in (fuzzy_hits(s, a.q or [], a.scope) if fuzzy else []):
            print("  ~ %r matched %r" % (term, got))
        for line in context_lines(s, terms, a.context):
            print("  > %s" % line)
        print()


# ------------------------------------------------------------------ commands

def cmd_find(a) -> None:
    if not a.no_sync:
        sync()
    if a.since and a.until and a.since > a.until:
        sys.exit("nolee-memory: --from %s is after --to %s" % (a.since, a.until))
    lo, hi, terms, who = build_filter(a)
    sessions = load_sessions()
    hits = [s for s in sessions if matches(s, a, lo, hi, terms, who)]
    # Transcription mangles names, so an exact miss is often a spelling miss rather than a real
    # absence. Only ever a fallback: it cannot cost precision when precision already found nothing.
    fuzzy = False
    if not hits and terms and not a.no_fuzzy:
        hits = [s for s in sessions if matches(s, a, lo, hi, terms, who, fuzzy=True)]
        fuzzy = bool(hits)
    total = len(hits)
    if terms:
        hits.sort(key=lambda s: (relevance(s, terms), s.dt), reverse=True)
    else:
        hits.sort(key=lambda s: s.dt, reverse=not a.chrono)
    if a.limit:
        hits = hits[: a.limit]
    hits.sort(key=lambda s: s.dt)
    emit_find(hits, a, terms, total, fuzzy)


def cmd_show(a) -> None:
    if not a.no_sync:
        sync()
    sessions = load_sessions()
    picked, seen = [], set()
    for want in a.ids:
        found = [s for s in sessions if s.id.startswith(want)]
        if not found:
            print("nolee-memory: no session id starting with %r" % want, file=sys.stderr)
        for s in found:
            if s.id not in seen:
                seen.add(s.id)
                picked.append(s)
    picked.sort(key=lambda s: s.dt)
    if len(picked) > SHOW_MAX and not a.force:
        print("%d sessions match that prefix - showing them all would be enormous. Narrow the "
              "id, pass specific ids, or re-run with --force.\n" % len(picked))
        for s in picked[:60]:
            print("  %s  %s  [%s]  %s" % (s.id, s.dt.strftime("%a %d %b %H:%M"), s.folder,
                                          (s.title or "(untitled)")[:60]))
        if len(picked) > 60:
            print("  ... and %d more" % (len(picked) - 60))
        return
    if a.format == "json":
        print(json.dumps([s.to_json("full") for s in picked], ensure_ascii=False, indent=2))
        return
    for s in picked:
        print(s.text.strip())
        print("\n" + "-" * 60 + "\n")


def cmd_todos(a) -> None:
    if not a.no_sync:
        sync()
    a.has_todos = False
    a.scope = "summary"
    lo, hi, terms, who = build_filter(a)
    rows = []
    for s in load_sessions():
        if not matches(s, a, lo, hi, terms, who):
            continue
        for state, item in re.findall(r"^- \[([ x])\] (.+)$", s.action_items, re.M):
            if state == "x" and not a.include_done:
                continue
            rows.append({"done": state == "x", "item": item.strip(), "session": s.id,
                         "folder": s.folder,
                         "when": s.dt.strftime("%a %d %b %H:%M"), "title": s.title})
    if a.format == "json":
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return
    if not rows:
        print("No action items in that range.")
        return
    print("%d action item(s)\n" % len(rows))
    for r in rows:
        print("- [%s] %s" % ("x" if r["done"] else " ", r["item"]))
        print("      (%s %s %s %s %s)" % (r["when"], MID, r["folder"], MID, r["session"]))


def cmd_days(a) -> None:
    if not a.no_sync:
        sync()
    by_day = {}
    for s in load_sessions():
        if a.since and s.day < a.since:
            continue
        if a.until and s.day > a.until:
            continue
        by_day.setdefault(s.day, []).append(s)
    rows = []
    for d in sorted(by_day):
        ss = sorted(by_day[d], key=lambda x: x.dt)
        todos = sum(len(re.findall(r"^- \[ \]", x.action_items, re.M)) for x in ss)
        counts = {f: sum(1 for x in ss if x.folder == f) for f in FOLDERS}
        rows.append({"day": d.isoformat(), "weekday": d.strftime("%a"), "sessions": len(ss),
                     "first": ss[0].dt.strftime("%H:%M"), "last": ss[-1].dt.strftime("%H:%M"),
                     "open_action_items": todos, "by_folder": counts})
    if a.format == "json":
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return
    print("%-12s %-4s %5s  %-13s %5s %5s %5s %5s  %s"
          % ("day", "", "sess", "span", "work", "pers", "amb", "inbox", "todos"))
    for r in rows:
        span = "%s%s%s" % (r["first"], NDASH, r["last"])
        c = r["by_folder"]
        print("%-12s %-4s %5d  %-13s %5d %5d %5d %5d  %d"
              % (r["day"], r["weekday"], r["sessions"], span, c["work"], c["personal"],
                 c["ambient"], c["inbox"], r["open_action_items"]))
    today = date.today()
    print("\nToday is %s (%s)." % (today.isoformat(), today.strftime("%a")))


def cmd_sync(a) -> None:
    sync(force=True, quiet=False)
    r = _run(["git", "-C", str(VAULT), "log", "-1", "--format=%cd (%h)", "--date=iso"])
    n = len(list((VAULT / "sessions").rglob("*.md")))
    print("vault: %s\nsessions: %d\nlast commit: %s" % (VAULT, n, r.stdout.strip() or "unknown"))


# --------------------------------------------------------------------- entry

def add_scope_args(p, with_query=True):
    p.add_argument("--from", dest="since", type=parse_day, metavar="DAY",
                   help="inclusive start day (YYYY-MM-DD, today, yesterday, -3d)")
    p.add_argument("--to", dest="until", type=parse_day, metavar="DAY", help="inclusive end day")
    p.add_argument("--on", type=parse_day, metavar="DAY", help="single day (sets --from and --to)")
    p.add_argument("--tod", choices=sorted(TOD), help="time-of-day window")
    p.add_argument("--after", type=parse_clock, metavar="HH:MM", help="time-of-day lower bound")
    p.add_argument("--before", type=parse_clock, metavar="HH:MM", help="time-of-day upper bound")
    p.add_argument("--who", action="append", metavar="NAME",
                   help="named participant or speaker label (repeatable, OR)")
    p.add_argument("--folder", action="append", choices=FOLDERS, metavar="NAME",
                   help="restrict to work/personal/ambient/inbox (repeatable). Default: "
                        "work, personal and inbox - ambient is left out.")
    p.add_argument("--all-folders", action="store_true",
                   help="include ambient too (overheard TV, ads, other people)")
    p.add_argument("--ambient", action="append", metavar="KIND",
                   help="only overheard audio of this kind: music, podcast, television, film, radio, "
                        "advertising, announcement, \"other people\". Implies --folder ambient.")
    p.add_argument("--device", action="append", metavar="NAME",
                   help="only sessions recorded by this watch (matches the device label or its "
                        "id suffix; repeatable)")
    p.add_argument("--mine", action="store_true",
                   help="only sessions the wearer was diarized into - cuts bystander "
                        "and TV audio, but drops sessions where he went unlabelled")
    if with_query:
        p.add_argument("-q", action="append", metavar="TERM",
                       help="case-insensitive regex (repeatable; OR by default). "
                            "Pass both languages for bilingual recall.")
        p.add_argument("--all-terms", action="store_true", help="require every -q term (AND)")
        p.add_argument("--no-fuzzy", action="store_true",
                       help="do not fall back to near-spellings when -q finds nothing")
        p.add_argument("--regex", action="store_true",
                       help="treat -q as regular expressions instead of literal text")
        p.add_argument("--scope", choices=("summary", "transcript", "all"), default="all",
                       help="where -q searches (default: all)")
    p.add_argument("--no-sync", action="store_true", help="skip the git pull; use the clone as-is")


def main(argv=None) -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")

    ap = argparse.ArgumentParser(prog="nolee-memory", description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    f = sub.add_parser("find", help="narrow sessions by time/person/keyword (stage 1)")
    add_scope_args(f)
    f.add_argument("--detail", choices=("titles", "summary", "full"), default="summary")
    f.add_argument("--context", type=int, default=0, metavar="N",
                   help="also print up to N lines that matched -q")
    f.add_argument("--has-todos", action="store_true", help="only sessions with open action items")
    f.add_argument("--limit", type=int, default=40,
                   help="cap results, keeping the most recent (default 40)")
    f.add_argument("--chrono", action="store_true", help="when capping, keep the oldest instead")
    f.add_argument("--format", choices=("md", "json", "ids"), default="md")
    f.set_defaults(func=cmd_find)

    s = sub.add_parser("show", help="print full sessions, transcript included (stage 2)")
    s.add_argument("ids", nargs="+", help="session id or unique prefix, e.g. 2026-08-19T20-14")
    s.add_argument("--format", choices=("md", "json"), default="md")
    s.add_argument("--no-sync", action="store_true")
    s.add_argument("--force", action="store_true",
                   help="print every match even beyond the %d-session guard" % SHOW_MAX)
    s.set_defaults(func=cmd_show)

    t = sub.add_parser("todos", help="collect action items across a range")
    add_scope_args(t)
    t.add_argument("--include-done", action="store_true", help="also list completed items")
    t.add_argument("--format", choices=("md", "json"), default="md")
    t.set_defaults(func=cmd_todos)

    d = sub.add_parser("days", help="which days have recordings, and how much")
    d.add_argument("--from", dest="since", type=parse_day, metavar="DAY")
    d.add_argument("--to", dest="until", type=parse_day, metavar="DAY")
    d.add_argument("--format", choices=("md", "json"), default="md")
    d.add_argument("--no-sync", action="store_true")
    d.set_defaults(func=cmd_days)

    y = sub.add_parser("sync", help="force-refresh the local vault clone")
    y.set_defaults(func=cmd_sync)

    a = ap.parse_args(argv)
    for attr, default in (("q", None), ("all_terms", False), ("scope", "all"),
                          ("has_todos", False), ("who", None), ("tod", None), ("mine", False),
                          ("folder", None), ("all_folders", False), ("regex", False), ("force", False), ("device", None), ("no_fuzzy", False), ("ambient", None),
                          ("after", None), ("before", None), ("since", None),
                          ("until", None), ("on", None), ("no_sync", False)):
        if not hasattr(a, attr):
            setattr(a, attr, default)
    if a.on:
        a.since = a.until = a.on
    a.func(a)


if __name__ == "__main__":
    if sys.stdout and hasattr(sys.stdout,"reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    main()
