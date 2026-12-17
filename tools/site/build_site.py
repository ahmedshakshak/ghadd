#!/usr/bin/env python3
"""Build the GitHub Pages site into _site/.

Copies site/ and renders docs/store/privacy-policy.md to _site/privacy/index.html.
Fails if a placeholder is left, so a draft policy never goes live.
"""
import argparse
import html
import re
import shutil
import sys
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parents[2]
PLACEHOLDERS = ("<CONTACT EMAIL>", "<DATE>")
ARABIC_HEADING = re.compile(r"^## العربية\s*$", re.MULTILINE)
ENGLISH_HEADING = re.compile(r"^## English\s*$", re.MULTILINE)

PAGE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Privacy policy · Ghadd: Gaze Guard · سياسة الخصوصية</title>
<link rel="icon" href="../icon.png">
<link rel="stylesheet" href="../style.css">
</head>
<body>
<header class="hero">
  <img src="../icon.png" alt="" width="96" height="96">
  <h1>Ghadd: Gaze Guard</h1>
  <p>Privacy policy · سياسة الخصوصية</p>
  <p class="jump"><a href="#ar">العربية</a> · <a href="../">Home</a></p>
</header>
<main>
<section class="lang" id="en" lang="en">
{english}
</section>
<section class="lang" id="ar" dir="rtl" lang="ar">
{arabic}
</section>
</main>
<footer>
  <p><a href="https://github.com/ahmedshakshak/ghadd">github.com/ahmedshakshak/ghadd</a></p>
</footer>
</body>
</html>
"""


def split_policy(text: str) -> tuple[str, str]:
    text = re.sub(r"<!--.*?-->", "", text, flags=re.DOTALL)
    en = ENGLISH_HEADING.search(text)
    ar = ARABIC_HEADING.search(text)
    if not en or not ar or ar.start() < en.end():
        raise SystemExit("error: policy needs '## English' then '## العربية' headings")
    english = text[en.end() : ar.start()].strip()
    arabic = text[ar.end() :].strip()
    english = re.sub(r"\n---\s*$", "", english).strip()
    return english, arabic


def render(md_text: str) -> str:
    md = markdown.Markdown(extensions=[])
    return md.convert(md_text)


def check_placeholders(*texts: str) -> None:
    found = [p for p in PLACEHOLDERS if any(p in t or html.escape(p) in t for t in texts)]
    if found:
        raise SystemExit(f"error: placeholder left in the policy: {', '.join(found)}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--policy", type=Path, default=ROOT / "docs/store/privacy-policy.md")
    parser.add_argument("--site", type=Path, default=ROOT / "site")
    parser.add_argument("--out", type=Path, default=ROOT / "_site")
    args = parser.parse_args()

    source = args.policy.read_text(encoding="utf-8")
    check_placeholders(source)
    english, arabic = split_policy(source)
    page = PAGE.format(english=render(english), arabic=render(arabic))
    check_placeholders(page)

    if args.out.exists():
        shutil.rmtree(args.out)
    shutil.copytree(args.site, args.out)
    target = args.out / "privacy"
    target.mkdir(parents=True, exist_ok=True)
    (target / "index.html").write_text(page, encoding="utf-8")
    print(f"built {target / 'index.html'}")


if __name__ == "__main__":
    sys.exit(main())
