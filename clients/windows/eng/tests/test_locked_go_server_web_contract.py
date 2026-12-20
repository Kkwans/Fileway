"""Run the bundled Web build's real PowerShell control flow with fake tools."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "Build-GoServer.ps1"
PWSH = shutil.which("pwsh")
PIN = "pnpm@10.33.4+sha512." + "a" * 128
COMMIT = "a" * 40


@unittest.skipUnless(sys.platform == "win32" and PWSH, "native PowerShell command fixture")
class LockedGoServerWebBuildTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="fileway-locked-web-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.eng = self.root / "clients/windows/eng"
        self.eng.mkdir(parents=True)
        self.script = self.eng / SCRIPT.name
        shutil.copyfile(SCRIPT, self.script)
        (self.eng / "Use-WindowsEnvironment.ps1").write_text(
            "param([string]$ToolsRoot,[string]$ArtifactsRoot,[string]$NuGetPackagesRoot)\n"
            "$env:FilewayArtifactsRoot = $ArtifactsRoot\n", encoding="utf-8",
        )
        self.frontend = self.root / "server/frontend"
        self.frontend.mkdir(parents=True)
        (self.frontend / "package.json").write_text(json.dumps({"packageManager": PIN}), encoding="utf-8")
        (self.frontend / "pnpm-lock.yaml").write_text("lockfileVersion: '9.0'\n", encoding="utf-8")
        self.dist = self.root / "server/backend/frontend/dist"
        self.dist.mkdir(parents=True)
        self.index = self.dist / "index.html"
        self.index.write_text("old independently prepared fixture", encoding="utf-8")
        self.artifacts = self.root / "artifacts"
        self.log = self.root / "tool-order.log"
        bindir = self.root / "bin"
        bindir.mkdir()
        fake = self.root / "fake.py"
        fake.write_text(
            """import json, os, pathlib, sys
tool, *args = sys.argv[1:]
root = pathlib.Path(os.environ['FILEWAY_FAKE_ROOT'])
assert pathlib.Path.cwd().resolve().is_relative_to(root.resolve())
with (root / 'tool-order.log').open('a', encoding='utf-8') as trace:
    trace.write(json.dumps([tool, *args]) + '\\n')
if tool == 'git':
    assert args[:2] == ['-C', str(root)]
    if args[2:4] == ['rev-parse', '--verify']: print('a' * 40)
elif tool in ('corepack', 'pnpm'):
    if tool == 'corepack':
        assert args.pop(0) == os.environ['FILEWAY_FAKE_PIN']
    assert pathlib.Path.cwd().resolve() == (root / 'server/frontend').resolve()
    if args[:1] == ['install']:
        assert '--frozen-lockfile' in args
        if os.environ['FILEWAY_FAKE_MODE'] == 'missing-dependency': sys.exit(27)
    else:
        assert args == ['exec', 'vite', 'build']
        if os.environ['FILEWAY_FAKE_MODE'] == 'vite-failed': sys.exit(28)
elif tool == 'node':
    assert args == [str(root / 'server/scripts/embed-web.mjs')]
    (root / 'server/backend/frontend/dist/index.html').write_text('new synthetic asset', encoding='utf-8')
elif tool == 'go':
    if args == ['version']:
        print('go version fixture')
    else:
        assert args[0] == 'build'
        path = pathlib.Path(args[args.index('-o') + 1])
        assert path.resolve().is_relative_to((root / 'artifacts').resolve())
        path.write_bytes(b'not a real binary')
else:
    raise AssertionError(tool)
""",
            encoding="utf-8",
        )
        for tool in ("corepack", "pnpm", "node", "go", "git"):
            (bindir / (tool + ".cmd")).write_text(
                f'@"{sys.executable}" "{fake}" {tool} %*\n', encoding="utf-8",
            )
        # Restrict PowerShell command lookup to canaries. No genuine package, embed or Go tool runs.
        self.env = {
            **os.environ, "PATH": str(bindir), "COREPACK_ENABLE_NETWORK": "0",
            "FILEWAY_FAKE_ROOT": str(self.root), "FILEWAY_FAKE_PIN": PIN,
        }

    def run_build(self, *flags, mode="success"):
        return subprocess.run(
            [PWSH, "-NoProfile", "-File", str(self.script), "-ServerVersion", "0.0.fixture",
             "-ToolsRoot", str(self.root / "unused-tools"), "-ArtifactsRoot", str(self.artifacts), *flags],
            cwd=self.root, env={**self.env, "FILEWAY_FAKE_MODE": mode}, capture_output=True,
            text=True, encoding="utf-8", errors="replace", timeout=30,
        )

    def commands(self):
        return [json.loads(line) for line in self.log.read_text(encoding="utf-8").splitlines()]

    def test_partial_cache_cannot_skip_failed_frozen_restore_or_use_stale_dist(self):
        (self.frontend / "node_modules").mkdir()
        result = self.run_build(mode="missing-dependency")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Could not restore locked Web dependencies", result.stderr)
        self.assertEqual([c[0] for c in self.commands()], ["git", "corepack"])
        self.assertEqual(self.commands()[1], ["corepack", PIN, "install", "--frozen-lockfile", "--verify-store-integrity"])
        self.assertEqual(self.index.read_text(encoding="utf-8"), "old independently prepared fixture")
        self.assertFalse(self.artifacts.exists())

    def test_fresh_or_present_modules_require_pinned_restore_before_consumer(self):
        for folder_present in (False, True):
            with self.subTest(folder_present=folder_present):
                if folder_present:
                    (self.frontend / "node_modules").mkdir()
                if self.log.exists():
                    self.log.unlink()
                result = self.run_build()
                self.assertEqual(result.returncode, 0, result.stderr)
                commands = self.commands()
                self.assertEqual([c[0] for c in commands], ["git", "corepack", "corepack", "node", "go", "git", "go"])
                self.assertEqual(commands[1], ["corepack", PIN, "install", "--frozen-lockfile", "--verify-store-integrity"])
                self.assertEqual(commands[2], ["corepack", PIN, "exec", "vite", "build"])
                report = json.loads((self.artifacts / "server/Debug/server-build.json").read_text(encoding="utf-8-sig"))
                self.assertEqual(report["buildCommit"], COMMIT)
                self.assertEqual(report["sha256"], hashlib.sha256(b"not a real binary").hexdigest())

    def test_deliberate_skip_preserves_existing_index_requirement(self):
        result = self.run_build("-SkipWebBuild", mode="missing-dependency")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual([c[0] for c in self.commands()], ["git", "go", "git", "go"])
        self.log.unlink()
        self.index.unlink()
        result = self.run_build("-SkipWebBuild")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("The server would ship without a Web UI", result.stderr)
        self.assertEqual([c[0] for c in self.commands()], ["git"])

    def test_vite_failure_does_not_embed_old_output_or_proceed_to_go(self):
        result = self.run_build(mode="vite-failed")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Web UI build failed", result.stderr)
        self.assertEqual([c[0] for c in self.commands()], ["git", "corepack", "corepack"])
        self.assertEqual(self.index.read_text(encoding="utf-8"), "old independently prepared fixture")
        self.assertFalse(self.artifacts.exists())

    def test_missing_manifest_pin_never_falls_back_to_loose_pnpm(self):
        for descriptor in ({}, {"packageManager": "pnpm@latest"}, {"packageManager": [PIN]},
                           {"packageManager": PIN + "\n"}):
            with self.subTest(descriptor=descriptor):
                if self.log.exists():
                    self.log.unlink()
                (self.frontend / "package.json").write_text(json.dumps(descriptor), encoding="utf-8")
                result = self.run_build()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("does not pin pnpm", result.stderr)
                self.assertEqual([c[0] for c in self.commands()], ["git"])


if __name__ == "__main__":
    unittest.main()
