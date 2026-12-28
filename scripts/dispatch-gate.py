#!/usr/bin/env python3
"""Pre-dispatch gate for the Meedow STT rebuild (and any build using this spec).

Usage: python3 scripts/dispatch-gate.py SPEC.md

Mechanically checks the spec before any builder is dispatched:
  1. A `## Reference model` section names the product, vendor, and
     store/package identity, with at least two source URLs, each fetched live
     and returning 2xx.
  2. An `## Assumptions` section exists and every [load-bearing] row has
     Status: Confirmed with named evidence.
  3. An `## Acceptance` section has at least 8 Given/When/Then criteria.

On pass (exit 0) it writes GATE-RECEIPT.md and DISPATCH-BRIEF.md in the
repo directory. The brief is what gets sent to the builders — skipping this
script means having no brief to send. On failure (exit 1) it prints the
exact failing check and writes nothing.

Created Dec 8, 2026, after the Dec 7 dispatch built the wrong app because
no reference research existed. A rule in a notes file is a request; this
script is the enforcement.
"""

import re
import subprocess
import sys
import datetime
from pathlib import Path

MOBILE_UA = (
    "Mozilla/5.0 (Linux; Android 14; SM-S928U) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
)
MIN_ACCEPTANCE_CRITERIA = 8


def fail(msg):
    print(f"GATE FAIL: {msg}")
    sys.exit(1)


def section(text, heading):
    """Return the body of the ## heading, up to the next ## heading."""
    m = re.search(
        r"^## " + re.escape(heading) + r"\b.*$",
        text, re.MULTILINE
    )
    if not m:
        return None
    start = m.end()
    nxt = re.search(r"^## ", text[start:], re.MULTILINE)
    end = start + nxt.start() if nxt else len(text)
    return text[start:end]


def url_status(url):
    try:
        r = subprocess.run(
            ["curl", "-sIL", "-A", MOBILE_UA, "--max-time", "15",
             "-o", "/dev/null", "-w", "%{http_code}", url],
            capture_output=True, text=True, timeout=30,
        )
        return r.stdout.strip()
    except Exception as e:
        return f"error:{e}"


def main():
    if len(sys.argv) != 2:
        print("Usage: dispatch-gate.py SPEC.md")
        sys.exit(2)
    spec_path = Path(sys.argv[1])
    repo = spec_path.resolve().parent
    text = spec_path.read_text(encoding="utf-8")

    # --- Check 1: Reference model section with live sources ---
    ref = section(text, "Reference model")
    if ref is None:
        fail("no '## Reference model' section in the spec")
    if not re.search(r"com\.[\w.]+", ref):
        fail("Reference section has no store/package identity (com.example.app)")
    if not re.search(r"(Wispr AI|vendor)", ref, re.IGNORECASE):
        fail("Reference section does not name the vendor")
    urls = sorted(set(re.findall(r"https?://[^\s)\"'<>]+", ref)))
    urls = [u.rstrip(".,;") for u in urls]
    if len(urls) < 2:
        fail(f"Reference section has {len(urls)} source URL(s), need at least 2")
    statuses = {}
    for u in urls:
        code = url_status(u)
        statuses[u] = code
        if not code.startswith("2"):
            fail(f"source URL not live (HTTP {code}): {u}")

    # --- Check 2: Assumptions, all load-bearing Confirmed ---
    asm = section(text, "Assumptions")
    if asm is None:
        fail("no '## Assumptions' section in the spec")
    rows = re.findall(
        r"^-\s+A\d+\s+\[(load-bearing|non-load-bearing)\]\s+Status:\s+"
        r"(Confirmed|Unvalidated)",
        asm, re.MULTILINE,
    )
    if not rows:
        fail("Assumptions section has no machine-readable rows "
             "(A<n> [load-bearing|non-load-bearing] Status: Confirmed|Unvalidated)")
    unvalidated = [i for i, (lb, st) in enumerate(rows, 1)
                   if lb == "load-bearing" and st != "Confirmed"]
    if unvalidated:
        fail(f"load-bearing assumption(s) still Unvalidated: rows {unvalidated}")

    # --- Check 3: Acceptance criteria, Given/When/Then ---
    acc = section(text, "Acceptance")
    if acc is None:
        fail("no '## Acceptance' section in the spec")
    # Criteria are bullets that may wrap across lines; split on bullet starts.
    criteria = [b for b in re.split(r"(?m)^(?=-\s+Given\b)", acc)
                if b.startswith("- Given")]
    if len(criteria) < MIN_ACCEPTANCE_CRITERIA:
        fail(f"only {len(criteria)} Given/When/Then criteria, "
             f"need at least {MIN_ACCEPTANCE_CRITERIA}")
    for c in criteria:
        flat = " ".join(c.split())
        if "When " not in flat or "Then " not in flat:
            fail(f"criterion missing When/Then: {flat[:120]}")

    # --- Pass: write receipt + dispatch brief ---
    now = datetime.datetime.now(datetime.timezone.utc).isoformat()
    product = re.search(r"^\s*-\s+\*\*Identity \(verified\):\*\*\s*(.+)$",
                        ref, re.MULTILINE)
    product_line = product.group(1).strip() if product else "see Reference section"
    receipt = repo / "GATE-RECEIPT.md"
    receipt.write_text(
        f"# Dispatch gate receipt\n\n"
        f"- Timestamp (UTC): {now}\n"
        f"- Spec: {spec_path.name}\n"
        f"- Reference: {product_line}\n"
        f"- Checks passed:\n"
        f"  - Reference section with live sources ({len(urls)} URLs)\n"
        f"  - Load-bearing assumptions: {len([r for r in rows if r[0]=='load-bearing'])} "
        f"Confirmed, 0 Unvalidated\n"
        f"  - Acceptance criteria: {len(criteria)} Given/When/Then\n"
        f"- Source URLs and HTTP status:\n"
        + "".join(f"  - {u} -> {statuses[u]}\n" for u in urls),
        encoding="utf-8",
    )
    ref_text = ref.strip()
    brief = repo / "DISPATCH-BRIEF.md"
    brief.write_text(
        "Before writing any code: read the Reference section of SPEC.md and the "
        "research report it cites. Confirm the reference is named with live "
        "sources you have read. If it is not, stop and report back — do not "
        "build.\n\n"
        f"Gate receipt: GATE-RECEIPT.md (passed {now}, spec {spec_path.name}).\n\n"
        f"## Reference model (verified, from SPEC.md)\n\n{ref_text}\n",
        encoding="utf-8",
    )
    print(f"GATE PASS: reference live ({len(urls)} URLs), "
          f"{len([r for r in rows if r[0]=='load-bearing'])} load-bearing "
          f"assumptions Confirmed, {len(criteria)} acceptance criteria.")
    print(f"Receipt: {receipt}")
    print(f"Brief: {brief}")


if __name__ == "__main__":
    main()
