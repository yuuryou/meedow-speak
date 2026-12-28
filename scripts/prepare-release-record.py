#!/usr/bin/env python3
"""Update README.md release status/checksum link and extract GitHub Release notes."""

import pathlib
import re
import sys


def find_section_bounds(text: str, version: str):
    header = f"## Meedow Speak {version}"
    pattern = re.compile(rf"^{re.escape(header)}\s*$", re.MULTILINE)
    match = pattern.search(text)
    if not match:
        return None
    start = match.start()
    next_header = re.search(r"^##\s+", text[match.end():], re.MULTILINE)
    end = match.end() + next_header.start() if next_header else len(text)
    return start, end


def update_readme(readme_path: str, version: str, version_code: str, checksum_relpath: str) -> None:
    path = pathlib.Path(readme_path)
    text = path.read_text(encoding="utf-8")
    link = f"[APK checksum]({checksum_relpath})"
    bounds = find_section_bounds(text, version)
    if bounds is None:
        section = (
            f"## Meedow Speak {version}\n\n"
            f"One signed arm64 APK, version code {version_code}.\n\n"
            f"{link}\n\n"
        )
        first_release = re.search(r"^## Meedow Speak\s+", text, re.MULTILINE)
        if first_release:
            updated = text[:first_release.start()] + section + text[first_release.start():]
        else:
            sep = "" if text.endswith("\n\n") else ("\n" if text.endswith("\n") else "\n\n")
            updated = text + sep + section
        path.write_text(updated, encoding="utf-8")
        return

    start, end = bounds
    section = text[start:end]
    pending_re = re.compile(
        rf"^One arm64 APK, version code {re.escape(version_code)}\. Source is ready and awaiting[^\n]*$",
        re.MULTILINE,
    )
    section = pending_re.sub(
        f"One signed arm64 APK, version code {version_code}.",
        section,
        count=1,
    )
    if link not in section:
        stripped = section.rstrip("\n")
        trailing = section[len(stripped):]
        if not trailing:
            trailing = "\n"
        elif trailing == "\n":
            trailing = "\n\n"
        section = f"{stripped}\n\n{link}{trailing}"

    updated = text[:start] + section + text[end:]
    path.write_text(updated, encoding="utf-8")


def extract_notes(readme_path: str, version: str) -> str:
    text = pathlib.Path(readme_path).read_text(encoding="utf-8")
    bounds = find_section_bounds(text, version)
    if bounds is None:
        return f"## Meedow Speak {version}\n\nSigned arm64 release.\n"
    start, end = bounds
    return text[start:end].strip() + "\n"


def main(argv: list[str]) -> int:
    if len(argv) == 6 and argv[1] == "update-readme":
        update_readme(argv[2], argv[3], argv[4], argv[5])
        return 0
    if len(argv) == 4 and argv[1] == "extract-notes":
        sys.stdout.write(extract_notes(argv[2], argv[3]))
        return 0
    sys.stderr.write(
        "Usage:\n"
        "  prepare-release-record.py update-readme <readme> <version> <version_code> <checksum_relpath>\n"
        "  prepare-release-record.py extract-notes <readme> <version>\n"
    )
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
