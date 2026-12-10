"""Fails when the code, the docs, the website or GitHub say something other than facts.json.

python3 e2e/drift.py [--site DIR] [--live]
--site DIR  override the website directory (defaults to ./site when present)
--live      also what github.com shows now
"""
import importlib.util
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
FACTS = json.loads((ROOT / "e2e/facts.json").read_text())
CLI_DOCS = ROOT / "blade-cli/src/main/resources/dev/bladejava/cli/docs"
TEXT = {".md", ".mdx", ".java", ".xml", ".yml", ".yaml", ".json", ".sh", ".ps1", ".cmd", ".ts", ".tsx", ".mjs", ".cjs", ".js", ".py", ".html", ".txt", ".astro", ""}
REL_MD_LINK = re.compile(r"\]\(([\w-]+)\.md(?:#[^)\s]+)?\)")
found = {}


def wrong(what, where):
    found.setdefault(what, []).append(where)


def read(files, base):
    for file in files:
        if file.suffix not in TEXT or file.name in ("facts.json", "package-lock.json") or not file.is_file():
            continue
        text = file.read_text(errors="replace")
        name = str(file.relative_to(base))
        for pattern, instead in FACTS["gone"].items():
            for hit in re.finditer(pattern, text):
                wrong(f"{hit[0]}: {instead}", f"{name}:{text.count(chr(10), 0, hit.start()) + 1}")
        for hit in re.finditer(r"github\.com/([\w-]+/blade)\b(?!-)", text):
            if hit[1] != FACTS["repo"]:
                wrong(f"github.com/{hit[1]}: it is {FACTS['repo']}", f"{name}:{text.count(chr(10), 0, hit.start()) + 1}")


def check_links(docs_dir, base, valid_names):
    for file in sorted(docs_dir.glob("*.md")):
        text = file.read_text(errors="replace")
        rel = str(file.relative_to(base))
        for hit in REL_MD_LINK.finditer(text):
            target = hit.group(1) + ".md"
            if target not in valid_names:
                line = text.count("\n", 0, hit.start()) + 1
                wrong(f"broken relative doc link to {target}", f"{rel}:{line}")


def load_module(path, mod_name):
    spec = importlib.util.spec_from_file_location(mod_name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def same(what, is_now, should_be):
    if is_now != should_be:
        wrong(f"{what} is {is_now!r}, should be {should_be!r}", "github.com")


def github(path):
    answer = subprocess.run(["gh", "api", path], capture_output=True, text=True, timeout=30)
    if answer.returncode:
        wrong(f"cannot read {path}: {answer.stderr.strip()}", "github.com")
        return None
    return json.loads(answer.stdout)


tracked = subprocess.run(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=ROOT, capture_output=True, text=True, check=True).stdout
read([ROOT / name for name in set(tracked.split("\0")) if name], ROOT)

en_files = {file.name for file in CLI_DOCS.glob("*.md")}
if not en_files:
    sys.exit(f"No CLI docs found in {CLI_DOCS}")
check_links(CLI_DOCS, ROOT, en_files)

site = None
if "--site" in sys.argv:
    site = pathlib.Path(sys.argv[sys.argv.index("--site") + 1]).resolve()
elif (ROOT / "site").is_dir():
    site = (ROOT / "site").resolve()

if site is not None:
    if not site.is_dir():
        sys.exit(f"Site directory does not exist: {site}")
    # If site is outside ROOT, scan its files explicitly (in-repo site/ is already scanned via git ls-files above).
    try:
        site.relative_to(ROOT)
        in_repo = True
    except ValueError:
        in_repo = False
    if not in_repo:
        site_files = [
            site / "make.py",
            site / "docs/blume.config.ts",
            *(site / "src").rglob("*"),
            *(site / "docs/pages").rglob("*.md"),
            *(site / "docs/components").rglob("*"),
        ]
        if (site / "docs/public").is_dir():
            site_files.extend((site / "docs/public").rglob("*"))
        read(site_files, site)

    # 1. Single English source of truth: no duplicate site/docs/pages/en/*.md
    dup_en_dir = site / "docs/pages/en"
    if dup_en_dir.is_dir():
        for dup in sorted(dup_en_dir.glob("*.md")):
            wrong("duplicate English doc under site/docs/pages/en (CLI docs is the single source of truth)", str(dup.relative_to(site)))

    # 2. 100% filename parity between CLI EN docs and site ZH docs
    zh_dir = site / "docs/pages/zh"
    if not zh_dir.is_dir():
        wrong("missing site/docs/pages/zh directory", str(zh_dir))
    else:
        zh_files = {file.name for file in zh_dir.glob("*.md")}
        for missing in sorted(en_files - zh_files):
            wrong("missing Chinese translation in site/docs/pages/zh", missing)
        for extra in sorted(zh_files - en_files):
            wrong("extra Chinese doc not in CLI docs", extra)
        check_links(zh_dir, ROOT if in_repo else site, zh_files)

    # 3. docmap.py slugs 100% match CLI docs stems (both TABS and PARTS)
    docmap_path = site / "src/docmap.py"
    if docmap_path.is_file():
        docmap = load_module(docmap_path, "blade_site_docmap")
        en_stems = {name[:-3] for name in en_files}
        for attr in ("TABS", "PARTS"):
            entries = getattr(docmap, attr, [])
            seen = []
            for entry in entries:
                groups = entry[4] if attr == "TABS" else entry[3]
                for _, _, slugs in groups:
                    seen.extend(slugs.split())
            seen_set = set(seen)
            if len(seen) != len(seen_set):
                for s in sorted(seen_set):
                    if seen.count(s) > 1:
                        wrong(f"duplicate slug in docmap.py {attr}", s)
            for dangling in sorted(seen_set - en_stems):
                wrong(f"dangling slug in docmap.py {attr} (no matching CLI doc)", dangling)
            for unlisted in sorted(en_stems - seen_set):
                wrong(f"CLI doc missing from docmap.py {attr}", unlisted)

    # 4. stack.py slugs must all exist in CLI docs
    stack_path = site / "src/stack.py"
    if stack_path.is_file():
        stack_mod = load_module(stack_path, "blade_site_stack")
        en_stems = {name[:-3] for name in en_files}
        for _, items in getattr(stack_mod, "STACK", []):
            for slug, *_ in items:
                if slug not in en_stems:
                    wrong("dangling slug in site/src/stack.py", slug)

    # 5. No start.md references in site sources (merged into /llms.txt)
    if (site / "src/start.md").exists():
        wrong("site/src/start.md should be deleted (merged into /llms.txt)", "site/src/start.md")
    for file in [site / "make.py", *(site / "src").rglob("*"), *(site / "docs/components").rglob("*")]:
        if file.is_file() and file.suffix in TEXT:
            text = file.read_text(errors="replace")
            for hit in re.finditer(r"start\.md", text):
                line = text.count("\n", 0, hit.start()) + 1
                wrong("start.md is merged into /llms.txt", f"{file.relative_to(ROOT if in_repo else site)}:{line}")

    # 6. site/release.json version must match pom.xml when released=true, and installers must exist
    rel_path = site / "release.json"
    if rel_path.is_file():
        rel = json.loads(rel_path.read_text())
        pom_ver = re.search(r"<version>(.*)</version>", (ROOT / "pom.xml").read_text())
        if rel.get("released"):
            if pom_ver and rel.get("version") != pom_ver.group(1):
                wrong(f"site/release.json version is {rel.get('version')!r}, pom.xml is {pom_ver.group(1)!r}", "site/release.json")
            for inst in ("install.sh", "install.ps1"):
                if not (site / "src" / inst).is_file():
                    wrong(f"released=true requires site/src/{inst}", f"site/src/{inst}")

if "--live" in sys.argv:
    want = FACTS["github"]
    if repo := github("repos/" + FACTS["repo"]):
        same("repository", repo["full_name"], FACTS["repo"])
        same("description", repo["description"], want["description"])
        same("homepage", repo["homepage"], FACTS["site"])
        same("topics", sorted(repo["topics"]), sorted(want["topics"]))
        same("default branch", repo["default_branch"], want["default_branch"])
    if org := github("orgs/" + FACTS["repo"].split("/")[0]):
        same("organization name", org["name"], want["org_name"])
        same("organization description", org["description"], want["org_description"])
        same("organization website", org["blog"], FACTS["site"])

for what, places in sorted(found.items(), key=lambda item: -len(item[1])):
    print(f"{len(places):4}  {what}\n      {', '.join(places[:6])}{' ...' if len(places) > 6 else ''}")
print("No drift" if not found else f"{sum(map(len, found.values()))} places differ from facts.json")
sys.exit(bool(found))
