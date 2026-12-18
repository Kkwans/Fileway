"""Frozen dependency and Windows CI contract, plus sterile PowerShell staging."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

WINDOWS = Path(__file__).resolve().parents[2]
ROOT = WINDOWS.parents[1]
HELPER = WINDOWS / "eng/Restore-CodePreview.ps1"
BUILD = WINDOWS / "eng/Build-Windows.ps1"
PAYLOAD = WINDOWS / "eng/EditorPayload.ps1"
IMPORTER = WINDOWS / "code-preview"
MANIFEST = json.loads((IMPORTER / "package.json").read_text(encoding="utf-8"))
LOCK = (IMPORTER / "pnpm-lock.yaml").read_text(encoding="utf-8")
EXPECTED_MODULES = frozenset(
    "ace theme-github_light_default theme-tomorrow_night mode-csharp mode-c_cpp mode-golang "
    "mode-json mode-javascript mode-typescript mode-python mode-java mode-kotlin mode-rust mode-sh "
    "mode-batchfile mode-powershell mode-sql mode-html mode-css mode-xml mode-yaml mode-toml mode-ini".split()
)
PWSH = shutil.which("pwsh")


class CodePreviewContractTests(unittest.TestCase):
    def test_same_locked_release_and_integrity_as_web(self):
        self.assertEqual(MANIFEST["dependencies"], {"ace-builds": "1.44.0"})
        self.assertEqual(MANIFEST["packageManager"], "pnpm@10.33.4")
        self.assertEqual(
            MANIFEST["packageManager"],
            json.loads((WINDOWS / "editor/package.json").read_text())["packageManager"],
        )
        version = MANIFEST["dependencies"]["ace-builds"]
        stanza = rf"^  ace-builds@{re.escape(version)}:\n    resolution: \{{integrity: (sha512-[^}}\n]+)\}}"
        web = (ROOT / "server/frontend/pnpm-lock.yaml").read_text(encoding="utf-8")
        self.assertEqual(re.findall(stanza, LOCK, re.M), re.findall(stanza, web, re.M))
        self.assertEqual(len(re.findall(stanza, LOCK, re.M)), 1)
        self.assertRegex(LOCK, rf"specifier: {re.escape(version)}\n        version: {re.escape(version)}")

    def test_clean_ci_runs_shared_restore_with_private_outputs(self):
        build = BUILD.read_text()
        helper = HELPER.read_text()
        self.assertNotIn("server/frontend/node_modules", build)
        self.assertLess(build.index("'Restore-CodePreview.ps1'"), build.index("& dotnet build"))
        self.assertIn("'--frozen-lockfile', '--prod', '--ignore-scripts'", helper)
        for flag in ("--ignore-workspace", "--verify-store-integrity"):
            self.assertIn(flag, helper)
        self.assertIn("'LICENSE'", helper)
        self.assertIn('$modules = Get-CodePreviewModules', helper)
        self.assertEqual(set(re.findall(r"'(ace|theme-[a-z_]+|mode-[a-z_]+)'", PAYLOAD.read_text())), EXPECTED_MODULES)
        workflows = []
        for path in (ROOT / ".github/workflows").glob("windows-*.yml"):
            source = path.read_text()
            if "run: ./eng/Build-Windows.ps1 " in source:
                workflows.append(path.name)
                self.assertLess(source.index("uses: actions/setup-node@"), source.index("run: ./eng/Build-Windows.ps1 "))
        self.assertEqual(len(workflows), 5)
        native = (ROOT / ".github/workflows/windows-native.yml").read_text()
        self.assertEqual(native.count("'clients/windows/code-preview/**'"), 2)


@unittest.skipUnless(sys.platform == "win32" and PWSH, "native PowerShell process test")
class CodePreviewStagingTests(unittest.TestCase):
    def setUp(self):
        self.parent = tempfile.TemporaryDirectory(prefix="fileway-code-preview-")
        self.addCleanup(self.parent.cleanup)
        self.root = Path(self.parent.name)
        bin_ = self.root / "bin"
        bin_.mkdir()
        fake = self.root / "fake_package.py"
        fake.write_text(
            """import json, os, pathlib, sys
args = sys.argv[1:]
assert args[0] == 'pnpm@10.33.4' and args[1] == '--dir'
assert {'install', '--frozen-lockfile', '--prod', '--ignore-scripts', '--ignore-workspace', '--verify-store-integrity', '--offline', '--store-dir'} <= set(args)
mode = os.environ['FILEWAY_TEST_CODE_PREVIEW_MODE']
if mode == 'no-cache':
    sys.exit(21)
work = pathlib.Path(args[2])
assert (work / 'pnpm-lock.yaml').is_file()
assert json.loads((work / 'package.json').read_text())['dependencies'] == {'ace-builds': '1.44.0'}
pkg = work / 'node_modules/ace-builds'
(pkg / 'src-noconflict').mkdir(parents=True)
version = '0.0.0' if mode == 'wrong-version' else '1.44.0'
(pkg / 'package.json').write_text(json.dumps({'name': 'ace-builds', 'version': version}))
(pkg / 'LICENSE').write_bytes(b'fake package license - test only')
modules = json.loads(os.environ['FILEWAY_TEST_CODE_PREVIEW_MODULES'])
for name in modules:
    if mode == 'missing-asset' and name == 'ace':
        continue
    (pkg / 'src-noconflict' / (name + '.js')).write_bytes(('fixture:' + name).encode())
""",
            encoding="utf-8",
        )
        (bin_ / "corepack.cmd").write_text(f'@"{sys.executable}" "{fake}" %*\n', encoding="utf-8")
        self.artifacts = self.root / "artifacts"
        self.preview = self.artifacts / "code-preview"
        self.env = {
            **os.environ,
            "PATH": str(bin_) + os.pathsep + os.environ["PATH"],
            "COREPACK_ENABLE_NETWORK": "0",
            "FILEWAY_TEST_CODE_PREVIEW_MODULES": json.dumps(sorted(EXPECTED_MODULES)),
        }

    def run_script(self, mode):
        return subprocess.run(
            [PWSH, "-NoProfile", "-File", str(HELPER), "-ArtifactsRoot", str(self.artifacts),
             "-Offline", "-StoreDirectory", str(self.root / "cache")],
            env={**self.env, "FILEWAY_TEST_CODE_PREVIEW_MODE": mode},
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=30,
        )

    def payload(self):
        return {
            p.name: hashlib.sha256(p.read_bytes()).digest()
            for p in (self.preview / "ace").iterdir()
        }

    def test_deterministic_success_and_complete_output_replacement(self):
        first = self.run_script("ok")
        self.assertEqual(first.returncode, 0, first.stderr)
        original = self.payload()
        self.assertEqual(set(original), {name + ".js" for name in EXPECTED_MODULES} | {"LICENSE"})
        (self.preview / "ace/mode-sql.js").write_bytes(b"old build fixture")
        second = self.run_script("ok")
        self.assertEqual(second.returncode, 0, second.stderr)
        self.assertEqual(self.payload(), original)
        self.assertEqual([item.name for item in self.preview.iterdir()], ["ace"])

    def test_no_cache_does_not_fall_back_to_previous_or_publish_partial(self):
        result = self.run_script("no-cache")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Could not restore locked Windows code preview (Ace 1.44.0)", result.stderr)
        self.assertEqual(list(self.preview.iterdir()), [])

        self.assertEqual(self.run_script("ok").returncode, 0)
        original = self.payload()
        for mode in ("no-cache", "wrong-version", "missing-asset"):
            with self.subTest(mode=mode):
                self.assertNotEqual(self.run_script(mode).returncode, 0)
                self.assertEqual(self.payload(), original)
                self.assertEqual([item.name for item in self.preview.iterdir()], ["ace"])

    def test_unowned_output_is_never_removed(self):
        root = self.preview / "ace"
        root.mkdir(parents=True)
        marker = root / "personal.txt"
        marker.write_text("do not remove")
        result = self.run_script("ok")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("files not owned by this build", result.stderr)
        self.assertEqual(marker.read_text(), "do not remove")
