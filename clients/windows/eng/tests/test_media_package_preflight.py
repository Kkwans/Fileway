"""PowerShell package validation only: stop before any build, tools or archive."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

PACKAGE = Path(__file__).resolve().parents[1] / "Package-Preview.ps1"
PWSH = shutil.which("pwsh")
ENGINE = {
    "libmpv-2.dll": b"inert fixture mpv",
    "libstdc++-6.dll": b"inert fixture dependency",
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


@unittest.skipUnless(sys.platform == "win32" and PWSH, "native PowerShell preflight")
class MediaPackagePreflightTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="fileway-media-preflight-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.publish = self.root / "publish"
        self.media = self.publish / "media"
        (self.media / "licenses/local").mkdir(parents=True)
        (self.media / "licenses/local/LICENSE.txt").write_text("inert license fixture")
        self.window_src = self.root / "clients/windows"
        self.eng = self.window_src / "eng"
        self.eng.mkdir(parents=True)
        self.lock = self.window_src / "vendor/mpv/runtime-packages.lock.json"
        self.lock.parent.mkdir(parents=True)
        self.document = {
            "architecture": "ucrt64-x86_64",
            "runtimeFiles": [{"file": name, "sha256": sha(data)} for name, data in ENGINE.items()],
            "redistributionApproved": False, "sourceArchivesDownloaded": False,
        }
        self.write_lock()
        (self.media / "binary-provenance.json").write_text("{}")
        for name, data in ENGINE.items():
            (self.media / name).write_bytes(data)
        for name in ("Fileway.App.exe", "coreclr.dll", "Microsoft.UI.Xaml.dll", "App.xbf", "MainPage.xbf",
                     "MainWindow.xbf", "Fileway.App.pri", "Assets/AppIcon.ico", "fileway-host.exe",
                     "host-build.json", "fileway-server.exe", "server-build.json"):
            path = self.publish / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"inert fixture")
        helper = PACKAGE.with_name("Test-LockedMediaPayload.ps1")
        if helper.is_file():
            shutil.copyfile(helper, self.eng / helper.name)

        # Extract the real script's read-only validations. Deliberately never
        # execute the entrypoint nor any code after its first output write.
        script = PACKAGE.read_text(encoding="utf-8")
        marker = "foreach ($required in @('Fileway.App.exe'"
        start = script.index(marker)
        end = script.index("New-Item -ItemType Directory -Path $OutputDirectory", start)
        prefix = script[start:end]
        assert "New-Item" not in prefix and "Copy-Item" not in prefix and "curl.exe" not in prefix
        self.preflight = self.eng / "fixture-preflight.ps1"
        self.preflight.write_text(
            "param([string]$publish,[bool]$public = $false)\n"
            "$ErrorActionPreference = 'Stop'\nSet-StrictMode -Version Latest\n"
            + prefix + "Write-Output 'PRE_FLIGHT_OK'\n",
            encoding="utf-8",
        )

    def write_lock(self):
        data = json.dumps(self.document, sort_keys=True).encode() + b"\n"
        self.lock.write_bytes(data)
        (self.media / "runtime-lock.json").write_bytes(data)

    def verify(self, public=False):
        return subprocess.run(
            [PWSH, "-NoProfile", "-Command",
             "& $env:FILEWAY_PREFLIGHT_SCRIPT $env:FILEWAY_PREFLIGHT_PUBLISH " + ("$true" if public else "$false")],
            capture_output=True, timeout=20, text=True, encoding="utf-8", errors="replace",
            cwd=self.root, env={**os.environ, "PATH": "", "FILEWAY_PREFLIGHT_SCRIPT": str(self.preflight),
                                "FILEWAY_PREFLIGHT_PUBLISH": str(self.publish)},
        )

    def blocked(self, message, public=False):
        result = self.verify(public=public)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertNotIn("PRE_FLIGHT_OK", result.stdout)
        self.assertIn(message, result.stderr)

    def test_exact_payload_valid_without_asserting_license_approval(self):
        before = {p.relative_to(self.publish): sha(p.read_bytes()) for p in self.publish.rglob("*") if p.is_file()}
        result = self.verify()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("PRE_FLIGHT_OK", result.stdout)
        after = {p.relative_to(self.publish): sha(p.read_bytes()) for p in self.publish.rglob("*") if p.is_file()}
        self.assertEqual(before, after)
        self.assertFalse((self.root / "artifacts").exists())

    def test_forged_bundled_lock_and_binary_do_not_form_valid_pair(self):
        (self.media / "libmpv-2.dll").write_bytes(b"different bytes")
        forged = self.document | {"runtimeFiles": [
            {"file": "libmpv-2.dll", "sha256": sha(b"different bytes")}, self.document["runtimeFiles"][1]
        ]}
        (self.media / "runtime-lock.json").write_text(json.dumps(forged), encoding="utf-8")
        self.blocked("Bundled media lock does not match")

    def test_runtime_dll_bytes_are_checked_against_reviewed_lock(self):
        (self.media / "libmpv-2.dll").write_bytes(b"corruption")
        self.blocked("Media runtime DLL hash mismatch")

    def test_public_media_preflight_shares_hash_gate_without_redefining_g5(self):
        self.assertFalse(self.document["redistributionApproved"])
        self.assertEqual(self.verify(public=True).returncode, 0)
        (self.media / "libmpv-2.dll").write_bytes(b"modified")
        self.blocked("Media runtime DLL hash mismatch", public=True)

    def test_original_data_and_reserved_file_allowlists_still_apply(self):
        for name, message in (("file.sqlite", "contains data or signing material"),
                              ("product-language.txt", "contains reserved packaging or installation files")):
            with self.subTest(name=name):
                item = self.publish / name
                item.write_bytes(b"inert fixture")
                self.blocked(message)
                item.unlink()

    def test_missing_or_extra_or_nested_library_rejected(self):
        lib = self.media / "libstdc++-6.dll"
        lib.unlink()
        self.blocked("Media runtime DLL set does not match")
        lib.write_bytes(ENGINE[lib.name])
        extra = self.media / "arbitrary.dll"
        extra.write_bytes(b"dummy")
        self.blocked("Media runtime DLL set does not match")
        extra.unlink()
        nested = self.media / "licenses/local/arbitrary.dll"
        nested.write_bytes(b"dummy")
        self.blocked("Media runtime DLLs must be directly under media")

    def test_committed_inventory_rejects_aliases_and_non_leaf_names(self):
        cases = (
            {"file": "LIBMPV-2.DLL", "sha256": sha(ENGINE["libmpv-2.dll"])},
            {"file": "../outside.dll", "sha256": "0" * 64},
            {"file": "loop.dll", "sha256": "not-a-hash"},
            {"file": "NUL.dll", "sha256": "0" * 64},
        )
        for entry in cases:
            with self.subTest(entry=entry):
                original = self.document["runtimeFiles"]
                self.document["runtimeFiles"] = [*original, entry]
                self.write_lock()
                self.blocked("Reviewed media lock has an invalid or duplicate DLL entry")
                self.document["runtimeFiles"] = original

    def test_media_digest_still_must_match_just_before_copy(self):
        script = PACKAGE.read_text(encoding="utf-8")
        start = script.index("        $before = (Get-FileHash")
        end = script.index("        Copy-Item", start)
        guard = script[start:end]
        assert "Copy-Item" not in guard and "New-Item" not in guard
        with self.preflight.open("a", encoding="utf-8") as ps:
            ps.write("""
$relative = 'media\\libmpv-2.dll'
$file = Get-Item -LiteralPath (Join-Path $publish $relative)
[IO.File]::WriteAllText($file.FullName, 'synthetic replacement after validation')
""")
            ps.write(guard + "Write-Output 'STAGING_GUARD_OK'\n")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("PRE_FLIGHT_OK", result.stdout)
        self.assertNotIn("STAGING_GUARD_OK", result.stdout)
        self.assertIn("Locked media input changed after preflight", result.stderr)
        self.assertFalse((self.root / "artifacts").exists())

    def test_wrong_architecture_rejected(self):
        self.document["architecture"] = "other"
        self.write_lock()
        self.blocked("Reviewed media lock is not UCRT64 x64")


if __name__ == "__main__":
    unittest.main()
