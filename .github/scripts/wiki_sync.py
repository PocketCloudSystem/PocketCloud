#!/usr/bin/env python3
"""Copies docs/ into the GitHub wiki.

Usage: wiki_sync.py <docs dir> <wiki checkout>

docs/README.md becomes Home, docs/x-y.md becomes X-Y, docs/cluster/README.md becomes Cluster and docs/cluster/x.md
becomes Cluster-X. Links between docs pages are rewritten to wiki page names, images point to the raw files of the
`java` branch and other files to GitHub. _Sidebar.md is generated.

On the first run (no .java-docs file in the wiki) every existing page is renamed to PHP-<name> and kept as
"Legacy PHP". Later runs delete pages whose docs file was removed and leave unknown pages alone.
"""
import posixpath
import re
import sys
from pathlib import Path

REPO = "PocketCloudSystem/PocketCloud"
BRANCH = "java"
WIKI_URL = f"https://github.com/{REPO}/wiki/"
MARKER = ".java-docs"
UPPER = {"api": "API", "http": "HTTP"}
IMAGE = re.compile(r"\.(png|jpe?g|gif|svg|webp)$", re.I)
MD_LINK = re.compile(r"(!?\[[^\]]*\]\()([^)\s]+)(\))")
HTML_SRC = re.compile(r'((?:src|href)=")([^"]+)(")')

# docs path (relative to docs/, without README) -> sidebar section and title, in sidebar order
SIDEBAR = [
    ("PocketCloud", [("README.md", "Home"), ("getting-started.md", "Getting started"), ("commands.md", "Commands"),
                     ("web-panel.md", "Web panel"), ("http-api.md", "HTTP API")]),
    ("Cluster", [("cluster/README.md", "Overview of pages"), ("cluster/overview.md", "How it works"),
                 ("cluster/setup.md", "Setup"), ("cluster/configuration.md", "Configuration"),
                 ("cluster/templates.md", "Templates & replication"), ("cluster/scheduling.md", "Scheduling"),
                 ("cluster/failures.md", "Failures & recovery"), ("cluster/security.md", "Security"),
                 ("cluster/commands.md", "Commands"), ("cluster/http-api.md", "HTTP API"),
                 ("cluster/plugin-api.md", "Plugin API"), ("cluster/upgrading.md", "Upgrading"),
                 ("cluster/troubleshooting.md", "Troubleshooting"), ("cluster/limitations.md", "Known limitations")]),
]


def page_name(rel: str) -> str:
    parts = rel[:-3].split("/")
    if parts[-1] == "README":
        parts = parts[:-1]
    if not parts:
        return "Home"
    words = "-".join(parts).split("-")
    return "-".join(UPPER.get(w.lower(), w[:1].upper() + w[1:]) for w in words)


def rewrite_docs_links(text: str, rel: str, pages: dict) -> str:
    base = posixpath.dirname(rel)

    def target(url: str) -> str:
        if re.match(r"^[a-z][a-z0-9+.-]*:|^#|^/", url, re.I):
            return url
        path, _, anchor = url.partition("#")
        resolved = posixpath.normpath(posixpath.join(base, path))
        if resolved in pages:
            return pages[resolved] + (f"#{anchor}" if anchor else "")
        repo_path = posixpath.normpath(posixpath.join("docs", resolved))
        if IMAGE.search(path):
            return f"https://raw.githubusercontent.com/{REPO}/{BRANCH}/{repo_path}"
        return f"https://github.com/{REPO}/blob/{BRANCH}/{repo_path}" + (f"#{anchor}" if anchor else "")

    sub = lambda m: m.group(1) + target(m.group(2)) + m.group(3)
    return HTML_SRC.sub(sub, MD_LINK.sub(sub, text))


def rewrite_php_links(text: str, renamed: dict) -> str:
    def sub(m):
        url = m.group(2)
        name = url[len(WIKI_URL):] if url.startswith(WIKI_URL) else url
        name, _, anchor = name.partition("#")
        name = name.rstrip("/") or "Home"
        if name not in renamed:
            return m.group(0)
        return m.group(1) + renamed[name] + (f"#{anchor}" if anchor else "") + m.group(3)

    return MD_LINK.sub(sub, text)


def migrate_php(wiki: Path, managed: set):
    pages = [p for p in wiki.glob("*.md") if not p.name.startswith("_") and not p.stem.startswith("PHP-")]
    renamed = {p.stem: "PHP-" + p.stem for p in pages}
    note = ("> **Legacy:** this page is about the old PHP version of PocketCloud (branch "
            f"[`v4`](https://github.com/{REPO}/tree/v4)). The Java version is documented on [Home](Home).\n\n")
    for p in pages:
        text = note + rewrite_php_links(p.read_text(encoding="utf-8"), renamed)
        if p.stem == "Home" and (wiki / "_Sidebar.md").exists():
            old = rewrite_php_links((wiki / "_Sidebar.md").read_text(encoding="utf-8"), renamed)
            text += "\n\n---\n\n# Pages of the PHP version\n\n" + old.replace("## ", "### ") + "\n"
        (wiki / f"PHP-{p.name}").write_text(text, encoding="utf-8")
        if p.stem not in managed:
            p.unlink()
    return sorted(renamed.values())


def main(docs: Path, wiki: Path):
    files = sorted(str(p.relative_to(docs)).replace("\\", "/") for p in docs.rglob("*.md"))
    pages = {rel: page_name(rel) for rel in files}
    if len(set(pages.values())) != len(pages):
        sys.exit(f"Two docs files map to the same wiki page: {pages}")

    marker = wiki / MARKER
    if marker.exists():
        previous = set(marker.read_text(encoding="utf-8").split())
        for name in previous - set(pages.values()):
            (wiki / f"{name}.md").unlink(missing_ok=True)
    else:
        migrate_php(wiki, set(pages.values()))

    for rel, name in pages.items():
        text = rewrite_docs_links((docs / rel).read_text(encoding="utf-8"), rel, pages)
        header = f"<!-- Generated from docs/{rel} in the {BRANCH} branch. Edit it there, changes here are overwritten. -->\n"
        (wiki / f"{name}.md").write_text(header + text, encoding="utf-8")

    sidebar = []
    listed = set()
    for section, entries in SIDEBAR:
        sidebar.append(f"### {section}")
        for rel, title in entries:
            if rel in pages:
                sidebar.append(f"- [{title}]({pages[rel]})")
                listed.add(rel)
        sidebar.append("")
    rest = [rel for rel in files if rel not in listed]
    if rest:
        sidebar.append("### More")
        sidebar += [f"- [{pages[rel]}]({pages[rel]})" for rel in rest] + [""]
    if (wiki / "PHP-Home.md").exists():
        sidebar += ["### Legacy PHP", "- [PocketCloud for PocketMine-MP](PHP-Home)", ""]
    (wiki / "_Sidebar.md").write_text("\n".join(sidebar), encoding="utf-8")
    marker.write_text("\n".join(sorted(pages.values())) + "\n", encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(Path(sys.argv[1]), Path(sys.argv[2]))
