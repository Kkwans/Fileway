"""Playback-dependency admission only; the real build must stop at an inert boundary."""
from hashlib import sha256
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

WINDOWS = Path(__file__).resolve().parents[2]
PWSH = shutil.which("pwsh")
ENGINE = {"libmpv-2.dll": b"inert mpv bytes", "libstdc++-6.dll": b"inert dependency bytes"}
BOUNDARY = "TEST_ONLY: build environment boundary"
STAGES = ("Restore-CodePreview", "Build-GoHost", "Build-GoServer", "EditorPayload")

@unittest.skipUnless(sys.platform == "win32" and PWSH, "native PowerShell media preflight")
class BuildMediaPreflightTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="fileway-build-media-preflight-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.windows = self.root / "source" / "clients" / "windows"
        self.eng = self.windows / "eng"
        self.eng.mkdir(parents=True)
        self.build = self.eng / "Build-Windows.ps1"
        for name in (self.build.name, "Test-LockedMediaPayload.ps1"):
            shutil.copyfile(WINDOWS / "eng" / name, self.eng / name)
        self.marker = self.root / "reached-environment"
        (self.eng / "Use-WindowsEnvironment.ps1").write_text(
            "[IO.File]::WriteAllText($env:FWMEDIA_BOUNDARY_MARKER, 'reached')\n"
            f"throw '{BOUNDARY}'\n", encoding="utf-8",
        )
        for stage in STAGES:
            (self.eng / f"{stage}.ps1").write_text(f"throw 'Unexpected downstream stage: {stage}'\n", encoding="utf-8")
        self.reviewed = self.windows / "vendor" / "mpv" / "runtime-packages.lock.json"
        self.reviewed.parent.mkdir(parents=True)
        self.reviewed.write_text(json.dumps({
            "architecture": "ucrt64-x86_64",
            "runtimeFiles": [{"file": name, "sha256": sha256(data).hexdigest()} for name, data in ENGINE.items()],
        }), encoding="utf-8")
        self.artifacts = self.root / "not-created-artifacts"
        self.tools = self.root / "not-created-tools"
        self.runtime = self.root / "separate media input"
        self.environment = {**os.environ, "PATH": str(self.root), "FWMEDIA_BOUNDARY_MARKER": str(self.marker)}

    def write_runtime(self, runtime=None):
        runtime = runtime or self.runtime
        runtime.mkdir(parents=True)
        shutil.copyfile(self.reviewed, runtime / "runtime-lock.json")
        for name, payload in ENGINE.items():
            (runtime / name).write_bytes(payload)
        return runtime

    def run_build(self, *args):
        result = subprocess.run([
            PWSH, "-NoLogo", "-NoProfile", "-NonInteractive", "-File", str(self.build),
            "-ArtifactsRoot", str(self.artifacts), "-ToolsRoot", str(self.tools), *map(str, args),
        ], capture_output=True, cwd=self.root, env=self.environment,
           text=True, encoding="utf-8", errors="replace", timeout=15)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertNotIn("Unexpected downstream stage", result.stderr + result.stdout)
        self.assertFalse(self.tools.exists())
        return result.stderr + result.stdout

    def assert_preflight_failure(self, message, *, use_default=False, runtime=None):
        args = () if use_default else ("-MediaRuntimeRoot", runtime or self.runtime)
        text = self.run_build("-Configuration", "Release", "-Publish", *args)
        self.assertIn("Windows publish media preflight failed", text)
        diagnostic = " ".join(line.strip().removeprefix("|").strip() for line in text.splitlines())
        self.assertIn(message, diagnostic)
        self.assertIn("vendor/mpv/README.md", text)
        self.assertNotIn(BOUNDARY, text)
        self.assertFalse(self.marker.exists())
        self.assertFalse(self.artifacts.exists())

    def test_media_directory_is_required_before_environment(self):
        self.assert_preflight_failure("runtime directory is missing", use_default=True)

    def test_missing_lock_is_not_mistaken_for_missing_dlls(self):
        self.write_runtime()
        (self.runtime / "runtime-lock.json").unlink()
        self.assert_preflight_failure("bundled media runtime lock is missing")

    def test_wrong_lock_has_specific_diagnostic(self):
        self.write_runtime()
        (self.runtime / "runtime-lock.json").write_bytes(b"not the reviewed lock")
        self.assert_preflight_failure("Bundled media lock does not match")

    def test_transitive_dll_missing_despite_present_main_dll(self):
        self.write_runtime()
        (self.runtime / "libstdc++-6.dll").unlink()
        self.assert_preflight_failure("Missing (1): libstdc++-6.dll")

    def test_unexpected_top_level_dll_is_not_packable(self):
        self.write_runtime()
        (self.runtime / "unknown.dll").write_bytes(b"inert")
        self.assert_preflight_failure("Unexpected (1): unknown.dll")

    def test_dll_bytes_are_checked_with_the_packaging_gate(self):
        self.write_runtime()
        (self.runtime / "libstdc++-6.dll").write_bytes(b"not the reviewed DLL")
        self.assert_preflight_failure("Media runtime DLL hash mismatch: libstdc++-6.dll")

    def test_junction_ancestor_is_rejected_before_reading_media(self):
        target = self.root / "junction target"
        self.write_runtime(target / "x64")
        joint = self.root / "runtime junction"
        path_env = self.environment | {"FWMEDIA_TEST_LINK": str(joint), "FWMEDIA_TEST_TARGET": str(target)}
        result = subprocess.run([
            PWSH, "-NoLogo", "-NoProfile", "-NonInteractive", "-Command",
            "New-Item -ItemType Junction -Path $env:FWMEDIA_TEST_LINK -Target $env:FWMEDIA_TEST_TARGET",
        ], capture_output=True, cwd=self.root, env=path_env, timeout=15)
        if result.returncode != 0 or not joint.is_dir():
            self.skipTest("cannot create directory junction in this filesystem")
        self.addCleanup(joint.rmdir)
        self.assert_preflight_failure("must not traverse reparse points", runtime=joint / "x64")

    def test_nonlocal_guard_runs_before_filesystem_and_local_alias_is_rejected(self):
        base = self.runtime.parent / "scope"
        script = (self.eng / "Test-LockedMediaPayload.ps1").read_text(encoding="utf-8")
        self.assertLess(script.index("DriveType]::Network"), script.index("Get-Item -LiteralPath"))
        self.assert_preflight_failure("path must not use an alternate data stream", runtime=str(base) + ":ambiguous")

    def test_explicit_complete_inert_runtime_reaches_only_the_stub(self):
        self.write_runtime()
        output = self.run_build("-Publish", "-MediaRuntimeRoot", self.runtime)
        self.assertIn(BOUNDARY, output)
        self.assertTrue(self.marker.is_file())
        self.assertFalse(self.artifacts.exists())

    def test_default_runtime_path_reaches_only_the_stub(self):
        self.write_runtime(self.artifacts / "media-runtime" / "x64")
        output = self.run_build("-Publish")
        self.assertIn(BOUNDARY, output)
        self.assertTrue(self.marker.is_file())

    def test_debug_and_release_without_publish_do_not_probe_media(self):
        for config in ("Debug", "Release"):
            with self.subTest(config=config):
                output = self.run_build("-Configuration", config, "-MediaRuntimeRoot", self.runtime)
                self.assertIn(BOUNDARY, output)
                self.assertTrue(self.marker.is_file())
                self.assertFalse(self.artifacts.exists())
                self.marker.unlink()

    def test_source_to_publish_layout_contract(self):
        project = ET.parse(WINDOWS / "src" / "Fileway.App" / "Fileway.App.csproj")
        content = {node.get("Include"): node for node in project.findall(".//None")}
        for source, destination in (
            (r"$(FilewayMediaRuntimeRoot)\*.dll", r"media\%(Filename)%(Extension)"),
            (r"$(FilewayMediaRuntimeRoot)\runtime-lock.json", r"media\runtime-lock.json"),
        ):
            self.assertEqual(content[source].get("Link"), destination)
            self.assertEqual(content[source].get("CopyToPublishDirectory"), "PreserveNewest")


if __name__ == "__main__":
    unittest.main()
