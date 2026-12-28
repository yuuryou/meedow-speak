#!/usr/bin/env python3
"""Unit tests for release record generation and CI signing fail-fast guards."""

import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
HELPER = ROOT / "scripts" / "prepare-release-record.py"
CI_PUBLISH = ROOT / "scripts" / "ci-publish-release"


class ReleaseRecordTest(unittest.TestCase):
    def test_updates_pending_section_idempotently_and_preserves_older_sections(self):
        sample = (
            "# Meedow Speak\n\n"
            "## Meedow Speak 0.2.8\n\n"
            "One arm64 APK, version code 22. Source is ready and awaiting offline release signing.\n\n"
            "- Feature one.\n\n"
            "## Meedow Speak 0.2.7\n\n"
            "One arm64 APK, version code 21. Source is ready and awaiting offline release signing.\n\n"
            "## Meedow Speak 0.2.6\n\n"
            "One signed arm64 APK, version code 20.\n\n"
            "[APK checksum](builds/v0.2.6.sha256)\n"
        )
        with tempfile.TemporaryDirectory() as td:
            readme = pathlib.Path(td) / "README.md"
            readme.write_text(sample, encoding="utf-8")

            subprocess.check_call(
                [sys.executable, str(HELPER), "update-readme", str(readme), "0.2.8", "22", "builds/v0.2.8.sha256"]
            )
            once = readme.read_text(encoding="utf-8")
            self.assertIn("One signed arm64 APK, version code 22.\n", once)
            self.assertIn("[APK checksum](builds/v0.2.8.sha256)\n\n## Meedow Speak 0.2.7", once)
            self.assertIn("One arm64 APK, version code 21. Source is ready and awaiting offline release signing.", once)
            self.assertIn("[APK checksum](builds/v0.2.6.sha256)", once)

            # Running a second time must not duplicate the checksum link.
            subprocess.check_call(
                [sys.executable, str(HELPER), "update-readme", str(readme), "0.2.8", "22", "builds/v0.2.8.sha256"]
            )
            self.assertEqual(once, readme.read_text(encoding="utf-8"))

            notes = subprocess.check_output(
                [sys.executable, str(HELPER), "extract-notes", str(readme), "0.2.8"], text=True
            )
            self.assertTrue(notes.startswith("## Meedow Speak 0.2.8\n"))
            self.assertIn("- Feature one.", notes)
            self.assertIn("[APK checksum](builds/v0.2.8.sha256)", notes)
            self.assertNotIn("0.2.7", notes)

    def test_inserts_section_when_missing_and_extracts_fallback(self):
        sample = "# Meedow Speak\n\n## Meedow Speak 0.2.6\n\nOld notes.\n"
        with tempfile.TemporaryDirectory() as td:
            readme = pathlib.Path(td) / "README.md"
            readme.write_text(sample, encoding="utf-8")

            fallback = subprocess.check_output(
                [sys.executable, str(HELPER), "extract-notes", str(readme), "0.2.9"], text=True
            )
            self.assertEqual(fallback, "## Meedow Speak 0.2.9\n\nSigned arm64 release.\n")

            subprocess.check_call(
                [sys.executable, str(HELPER), "update-readme", str(readme), "0.2.9", "23", "builds/v0.2.9.sha256"]
            )
            updated = readme.read_text(encoding="utf-8")
            self.assertIn("## Meedow Speak 0.2.9\n\nOne signed arm64 APK, version code 23.", updated)
            self.assertIn("[APK checksum](builds/v0.2.9.sha256)\n\n## Meedow Speak 0.2.6", updated)

    def test_ci_publish_fails_fast_without_secrets(self):
        with tempfile.TemporaryDirectory() as td:
            apk = pathlib.Path(td) / "unsigned.apk"
            apk.write_bytes(b"placeholder")
            env = {
                "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
                "UNSIGNED_APK": str(apk),
                "EXPECTED_UNSIGNED_SHA256": "0" * 64,
                "SOURCE_SHA": "aaf43cd6b43f45b832e9e7699c1efd4c437692c0",
            }
            proc = subprocess.run(
                [str(CI_PUBLISH)], env=env, capture_output=True, text=True
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("MEEDOW_KEYSTORE_B64", proc.stderr)


if __name__ == "__main__":
    unittest.main()
