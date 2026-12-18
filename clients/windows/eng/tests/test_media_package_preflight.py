"""PowerShell package validation only: stop before any build, tools or archive."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest

PACKAGE = Path(__file__).resolve().parents[1] / "Package-Preview.ps1"
PWSH = shutil.which("pwsh")
GIT = shutil.which("git")
EDITOR_INPUTS = ("package.json", "pnpm-lock.yaml", "vite.config.js", "index.html", "editor.js", "editor.css")
MARKDOWN_FILES = {
    "index.html": b'inert entry refers to ./assets/index-v23.js and ./assets/index-v23.css',
    "assets/index-v23.js": b"inert generated script",
    "assets/index-v23.css": b"inert generated style",
    "assets/languages/parser-v23.js": b"inert lazy script",
    "MarkdownEditor-LICENSE.md": b"inert Markdown notice, not legal approval",
}
ENGINE = {
    "libmpv-2.dll": b"inert fixture mpv",
    "libstdc++-6.dll": b"inert fixture dependency",
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def inert_pe(machine=0x8664, magic=0x20B):
    data = bytearray(88 + 240)
    data[:2] = b"MZ"
    struct.pack_into("<I", data, 60, 64)
    struct.pack_into("<4sH14xHHH", data, 64, b"PE\0\0", machine, 240, 2, magic)
    return bytes(data)


@unittest.skipUnless(sys.platform == "win32" and PWSH and GIT, "native PowerShell and Git preflight")
class MediaPackagePreflightTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="fileway-media-preflight-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.publish = self.root / "publish"
        self.media = self.publish / "media"
        (self.media / "licenses/local").mkdir(parents=True)
        (self.media / "licenses/local/LICENSE.txt").write_text("inert license fixture")
        self.repo = self.root / "source"
        self.git_env = {**os.environ, "PATH": str(Path(GIT).parent), "GIT_CONFIG_NOSYSTEM": "1",
                        "GIT_CONFIG_GLOBAL": os.devnull, "GIT_TERMINAL_PROMPT": "0"}
        for name in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR"):
            self.git_env.pop(name, None)
        self.window_src = self.repo / "clients/windows"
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
                     "MainWindow.xbf", "Fileway.App.pri", "Assets/AppIcon.ico"):
            path = self.publish / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"inert fixture")
        for name in ("Test-LockedMediaPayload.ps1", "Test-GoPayloadProvenance.ps1", "EditorPayload.ps1"):
            helper = PACKAGE.with_name(name)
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
            "$repository = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))\n"
            + prefix + "Write-Output 'PRE_FLIGHT_OK'\n",
            encoding="utf-8",
        )

        self.editor_src = self.window_src / "editor"
        self.editor_src.mkdir()
        for name in EDITOR_INPUTS:
            (self.editor_src / name).write_bytes(name.encode())
        self.markdown = self.publish / "Assets/MarkdownEditor"
        self.snapshot = self.markdown / "editor-build.json"
        self.ace = self.publish / "Assets/CodePreview"
        for name in ("preview.html", "preview.css", "preview.js"):
            self.write_fixture(self.ace / name, b"inert local preview shell")
        # The production list is independently checked by the locked-restore contract.
        from test_code_preview_restore_contract import EXPECTED_MODULES
        for name in EXPECTED_MODULES:
            self.write_fixture(self.ace / "ace" / (name + ".js"), b"inert Ace asset")
        self.write_fixture(self.publish / "licenses/Ace-BSD-3-Clause.txt", b"inert Ace notice")
        self.write_editor_bundle()
        self.git("init", "-q")
        self.commit_fixture("Inert release fixture")

    @staticmethod
    def write_fixture(path, data):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def markdown_path(self, path):
        if path == "MarkdownEditor-LICENSE.md":
            return self.publish / "licenses" / path
        return self.markdown / path

    def write_editor_bundle(self):
        for name, data in MARKDOWN_FILES.items():
            self.write_fixture(self.markdown_path(name), data)
        fingerprint = "\n".join(f"{name}:{sha((self.editor_src / name).read_bytes())}" for name in EDITOR_INPUTS)
        self.editor_document = {
            "schema": "fileway-markdown-v1", "inputSha256": sha(fingerprint.encode()),
            "files": [{"path": name, "sha256": sha(data)} for name, data in MARKDOWN_FILES.items()],
        }
        self.snapshot.write_text(json.dumps(self.editor_document), encoding="utf-8")

    def editor_snapshot_producer(self, dist):
        command = (". $env:FW_EDITOR_HELPER; "
                   "Write-MarkdownEditorSnapshot -Dist $env:FW_EDITOR_DIST "
                   "-InputDigest (Get-MarkdownEditorInputDigest $env:FW_EDITOR_SOURCE)")
        return subprocess.run(
            [PWSH, "-NoProfile", "-Command", command], capture_output=True, timeout=20,
            text=True, encoding="utf-8", errors="replace", cwd=self.root,
            env={**self.git_env, "FW_EDITOR_HELPER": str(PACKAGE.with_name("EditorPayload.ps1")),
                 "FW_EDITOR_DIST": str(dist), "FW_EDITOR_SOURCE": str(self.editor_src)},
        )

    def git(self, *args):
        return subprocess.run(
            [GIT, "-C", str(self.repo), "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
             "-c", "commit.gpgsign=false", *args],
            check=True, capture_output=True, text=True, env=self.git_env,
        ).stdout

    def commit_fixture(self, title):
        self.git("add", ".")
        self.git("commit", "-q", "-m", title)
        self.commit = self.git("rev-parse", "HEAD").strip()
        self.write_go_pair("host")
        self.write_go_pair("server")

    def write_go_pair(self, kind, changes=None, *, omit=(), data=None):
        if data is None:
            data = inert_pe() + kind.encode()
        (self.publish / f"fileway-{kind}.exe").write_bytes(data)
        receipt = {"buildCommit": self.commit, "workingTreeDirty": False,
                   "architecture": "win-x64", "sha256": sha(data), f"{kind}Version": "1.2.3"}
        receipt.update(changes or {})
        for name in omit:
            receipt.pop(name)
        # Accept the BOM from supported PowerShell-generated manifests as well as plain UTF-8.
        (self.publish / f"{kind}-build.json").write_text(json.dumps(receipt), encoding="utf-8-sig" if kind == "server" else "utf-8")

    def write_lock(self):
        data = json.dumps(self.document, sort_keys=True).encode() + b"\n"
        self.lock.write_bytes(data)
        (self.media / "runtime-lock.json").write_bytes(data)

    def verify(self, public=False, preflight=None, extra_env=None, cwd=None, trailing_slash=False):
        return subprocess.run(
            [PWSH, "-NoProfile", "-Command",
             "& $env:FILEWAY_PREFLIGHT_SCRIPT $env:FILEWAY_PREFLIGHT_PUBLISH " + ("$true" if public else "$false")],
            capture_output=True, timeout=20, text=True, encoding="utf-8", errors="replace",
            cwd=cwd or self.root, env={**self.git_env, **(extra_env or {}),
                                "FILEWAY_PREFLIGHT_SCRIPT": str(preflight or self.preflight),
                                "FILEWAY_PREFLIGHT_PUBLISH": str(self.publish) + (os.sep if trailing_slash else "")},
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
                self.commit_fixture("Inert invalid lock fixture")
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
        self.commit_fixture("Media staging guard fixture")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("PRE_FLIGHT_OK", result.stdout)
        self.assertNotIn("STAGING_GUARD_OK", result.stdout)
        self.assertIn("Locked media input changed after preflight", result.stderr)
        self.assertFalse((self.root / "artifacts").exists())

    def test_each_binary_must_belong_to_checkout_not_merely_to_its_receipt(self):
        old_head = self.commit
        self.git("commit", "--allow-empty", "-q", "-m", "Current packager source")
        self.commit = self.git("rev-parse", "HEAD").strip()
        self.write_go_pair("host")
        self.blocked("Server build receipt commit does not match")
        self.write_go_pair("server")
        self.write_go_pair("host", {"buildCommit": old_head})
        self.blocked("Host build receipt commit does not match", public=True)
        self.write_go_pair("host")
        self.assertEqual(self.verify().returncode, 0)

    def test_each_go_binary_must_match_its_build_receipt(self):
        for kind in ("host", "server"):
            with self.subTest(kind=kind):
                (self.publish / f"fileway-{kind}.exe").write_bytes(inert_pe() + b"other")
                self.blocked(f"{kind.capitalize()} executable hash mismatch")
                self.write_go_pair(kind)

    def test_go_receipts_require_full_typed_fields(self):
        for name in ("buildCommit", "workingTreeDirty", "architecture", "sha256"):
            with self.subTest(missing=name):
                self.write_go_pair("server", omit=(name,))
                self.blocked("Server build receipt is invalid")
        for change in ({"workingTreeDirty": "false"}, {"sha256": "0" * 63},
                       {"architecture": "WIN-X64"}, {"buildCommit": self.commit[:8]}):
            with self.subTest(change=change):
                self.write_go_pair("server", change)
                self.blocked("Server build receipt is invalid")
        self.write_go_pair("server", {"workingTreeDirty": True})
        self.blocked("Server build receipt marks a dirty source")

    def test_go_receipts_reject_ambiguous_and_invalid_json(self):
        receipt = self.publish / "host-build.json"
        original = receipt.read_text(encoding="utf-8")
        cases = (b"{", b"[]", b'{"bad": "\xff"}', b"{" + b" " * 65536 + b"}",
                 original.replace('"buildCommit"', '"BuildCommit"').encode(),
                 (original[:-1] + ', "BuildCommit":"' + self.commit + '"}').encode())
        for payload in cases:
            with self.subTest(case=payload[:100]):
                receipt.write_bytes(payload)
                self.blocked("Host build receipt is invalid")

    def test_go_target_checks_executable_header_not_just_receipt(self):
        for data in (inert_pe(0xAA64), inert_pe(0x014C, 0x10B), inert_pe(magic=0x10B),
                     b"MZ", b"", inert_pe()[:60] + struct.pack("<I", 2**31) + inert_pe()[64:]):
            with self.subTest(data=data[:64]):
                self.write_go_pair("host", data=data)
                self.blocked("Host executable is not Windows x64")

    def test_package_checkout_must_be_clean(self):
        dirty = self.repo / "tracked-dirty-check.txt"
        dirty.write_text("tracked")
        self.commit_fixture("Tracked fixture")
        dirty.write_text("unstaged")
        self.blocked("Packaging checkout must be clean")
        self.git("restore", dirty.name)
        dirty.with_suffix(".new").write_text("untracked")
        self.blocked("Packaging checkout must be clean")

    def test_script_checkout_wins_over_outer_checkout_and_supports_linked_worktrees(self):
        linked = self.root / "linked"
        self.git("worktree", "add", "-q", "--detach", str(linked), self.commit)
        self.git("commit", "--allow-empty", "-q", "-m", "Different primary worktree revision")
        linked_script = linked / self.preflight.relative_to(self.repo)
        self.assertNotEqual(self.verify().returncode, 0)
        result = self.verify(preflight=linked_script, cwd=self.repo, trailing_slash=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        result = self.verify(preflight=linked_script, extra_env={"GIT_DIR": str(self.repo / ".git")})
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Clear Git repository overrides", result.stderr)

    def test_preflight_binds_verified_receipts_and_binaries_until_staging(self):
        script = PACKAGE.read_text(encoding="utf-8")
        start = script.index("        $before = (Get-FileHash")
        end = script.index("        Copy-Item", start)
        guard = script[start:end]
        assert "Copy-Item" not in guard and "New-Item" not in guard
        with self.preflight.open("a", encoding="utf-8") as ps:
            ps.write("""
$relative = $env:FW_CHANGED_BUILD_INPUT
$file = Get-Item -LiteralPath (Join-Path $publish $relative)
[IO.File]::WriteAllText($file.FullName, 'synthetic replacement after validation')
""")
            ps.write(guard + "Write-Output 'STAGING_GUARD_OK'\n")
        self.commit_fixture("Staging guard fixture")
        for filename in ("fileway-host.exe", "fileway-server.exe", "host-build.json", "server-build.json"):
            with self.subTest(filename=filename):
                result = self.verify(extra_env={"FW_CHANGED_BUILD_INPUT": filename})
                self.assertNotEqual(result.returncode, 0, result.stdout)
                self.assertIn("PRE_FLIGHT_OK", result.stdout)
                self.assertNotIn("STAGING_GUARD_OK", result.stdout)
                self.assertIn("Go build input changed after preflight", result.stderr)
                self.write_go_pair("host")
                self.write_go_pair("server")

    def test_editor_package_checks_producer_snapshot_without_running_frontend(self):
        dist = self.root / "dist"
        for name, data in MARKDOWN_FILES.items():
            self.write_fixture(dist / name, data)
        result = self.editor_snapshot_producer(dist)
        self.assertEqual(result.returncode, 0, result.stderr)
        generated = dist / "editor-build.json"
        produced = json.loads(generated.read_text(encoding="utf-8-sig"))
        self.assertEqual(produced["inputSha256"], self.editor_document["inputSha256"])
        self.assertEqual({entry["path"]: entry["sha256"] for entry in produced["files"]},
                         {name: sha(data) for name, data in MARKDOWN_FILES.items()})
        shutil.copyfile(generated, self.snapshot)
        self.assertEqual(self.verify().returncode, 0)
        generated.unlink()
        (dist / "MarkdownEditor-LICENSE.md").unlink()
        result = self.editor_snapshot_producer(dist)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertFalse(generated.exists())

    def test_editor_missing_entry_lazy_asset_receipt_and_notices(self):
        for path, message in (
            (self.markdown / "index.html", "Markdown editor publish input is missing"),
            (self.markdown / "assets/languages/parser-v23.js", "Markdown editor publish input is missing"),
            (self.snapshot, "Markdown editor build snapshot is missing"),
            (self.markdown_path("MarkdownEditor-LICENSE.md"), "Markdown editor publish input is missing"),
            (self.ace / "preview.html", "Code preview publish input is missing"),
            (self.ace / "ace/mode-csharp.js", "Code preview publish input is missing"),
            (self.ace / "ace/theme-tomorrow_night.js", "Code preview publish input is missing"),
            (self.publish / "licenses/Ace-BSD-3-Clause.txt", "Code preview publish input is missing"),
        ):
            with self.subTest(path=path.name):
                original = path.read_bytes()
                path.unlink()
                self.blocked(message)
                path.write_bytes(original)

    def test_editor_stale_mixed_or_unlisted_publish_payload_is_rejected(self):
        original = self.snapshot.read_bytes()
        altered = self.editor_document | {"inputSha256": "0" * 64}
        self.snapshot.write_text(json.dumps(altered), encoding="utf-8")
        self.blocked("Markdown editor build snapshot does not match")
        self.snapshot.write_bytes(original)
        changed = self.markdown / "assets/index-v23.css"
        changed.write_bytes(b"different successful build")
        self.blocked("Markdown editor asset hash mismatch")
        changed.write_bytes(MARKDOWN_FILES["assets/index-v23.css"])
        unwanted = self.markdown / "assets/obsolete-script.js"
        unwanted.write_bytes(b"inert stale output")
        self.blocked("Editor publish input contains unlisted assets")
        unwanted.unlink()
        wrong = self.ace / "ace/obsolete-mode.js"
        wrong.write_bytes(b"inert stale output")
        self.blocked("Editor publish input contains unlisted assets")
        wrong.unlink()
        zero = self.publish / "licenses/Ace-BSD-3-Clause.txt"
        zero.write_bytes(b"")
        self.blocked("Editor publish input contains an invalid, empty or duplicate asset")

    def test_editor_snapshot_rejects_escapes_case_aliases_and_bad_schema(self):
        for path in ("../outside.js", "/absolute.js", "C:/outside.js", "assets/../index.html",
                     "assets/out.js:stream", "assets\\out.js", "assets/NUL.js", "INDEX.HTML",
                     "assets/item%2fescape.js", "assets/folder./out.js"):
            with self.subTest(path=path):
                records = [*self.editor_document["files"], {"path": path, "sha256": "1" * 64}]
                self.snapshot.write_text(json.dumps(self.editor_document | {"files": records}), encoding="utf-8")
                self.blocked("invalid or duplicate asset entry")
        altered = dict(self.editor_document)
        del altered["files"]
        self.snapshot.write_text(json.dumps(altered), encoding="utf-8")
        self.blocked("Markdown editor build snapshot is invalid")

    def test_editor_build_order_has_clean_vite_output_and_no_implicit_assets(self):
        build = PACKAGE.with_name("Build-Windows.ps1").read_text(encoding="utf-8")
        checked = build.index("Assert-MarkdownOutputDirectory $editorDist")
        compiled = build.index("exec vite build --emptyOutDir")
        failed = build.index("Markdown editor bundle failed.")
        snapshot = build.index("Write-MarkdownEditorSnapshot -Dist")
        self.assertLess(checked, compiled)
        self.assertLess(compiled, failed)
        self.assertLess(failed, snapshot)
        self.assertLess(snapshot, build.index("& dotnet build"))
        self.assertIn("publicDir: false", (PACKAGE.parents[1] / "editor/vite.config.js").read_text(encoding="utf-8"))

    def test_editor_rejects_nested_directory_reparse_points(self):
        for tree in ("dist", "publish"):
            with self.subTest(tree=tree):
                dist = self.root / tree
                if tree == "dist":
                    for name, data in MARKDOWN_FILES.items():
                        self.write_fixture(dist / name, data)
                    link = dist / "assets/link"
                else:
                    link = self.markdown / "assets/link"
                target = self.root / "external-reserved"
                target.mkdir(exist_ok=True)
                preserved = target / "keep.txt"
                preserved.write_text("must not be touched")
                # NTFS junction creation needs no developer mode or real user files.
                command = r"New-Item -ItemType Junction -Path $env:FW_LINK -Target $env:FW_TARGET | Out-Null"
                make = subprocess.run(
                    [PWSH, "-NoProfile", "-Command", command], cwd=self.root,
                    env={**self.git_env, "FW_LINK": str(link), "FW_TARGET": str(target)},
                    capture_output=True, timeout=15,
                )
                self.assertEqual(make.returncode, 0, make.stderr)
                try:
                    if tree == "dist":
                        result = self.editor_snapshot_producer(dist)
                        self.assertNotEqual(result.returncode, 0, result.stdout)
                        self.assertIn("output must not contain reparse points", result.stderr)
                        self.assertFalse((dist / "editor-build.json").exists())
                    else:
                        self.blocked("Publish input must not contain reparse points")
                    self.assertEqual(preserved.read_text(), "must not be touched")
                finally:
                    # Remove only this verified fixture junction, not the target.
                    self.assertEqual(link.resolve(), target.resolve())
                    link.rmdir()

    def test_editor_input_staging_rejects_before_any_copy(self):
        work = self.root / "markdown-editor-work"
        work.mkdir()
        early = work / EDITOR_INPUTS[0]
        early.write_bytes(b"previous value must not be overwritten")
        late = work / EDITOR_INPUTS[-1]
        target = self.root / "other-fixture"
        target.mkdir()
        preserved = target / "keep.txt"
        preserved.write_text("must not be touched")
        env = {**self.git_env, "FW_EDITOR_HELPER": str(PACKAGE.with_name("EditorPayload.ps1")),
               "FW_EDITOR_SOURCE": str(self.editor_src), "FW_EDITOR_WORK": str(work),
               "FW_LINK": str(late), "FW_TARGET": str(target)}

        def run(command):
            return subprocess.run([PWSH, "-NoProfile", "-Command", command],
                                  capture_output=True, timeout=20, text=True, cwd=self.root,
                                  encoding="utf-8", errors="replace", env=env)

        link = run("New-Item -ItemType Junction -Path $env:FW_LINK -Target $env:FW_TARGET | Out-Null")
        self.assertEqual(link.returncode, 0, link.stderr)
        command = (". $env:FW_EDITOR_HELPER; Copy-MarkdownEditorInputs "
                   "-EditorSource $env:FW_EDITOR_SOURCE -WorkDirectory $env:FW_EDITOR_WORK")
        try:
            result = run(command)
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertIn("editor.css must be an ordinary file", result.stderr)
            self.assertEqual(early.read_bytes(), b"previous value must not be overwritten")
            self.assertEqual(preserved.read_text(), "must not be touched")
        finally:
            self.assertEqual(late.resolve(), target.resolve())
            late.rmdir()
        result = run(command)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual({item.name: item.read_bytes() for item in work.iterdir()},
                         {name: (self.editor_src / name).read_bytes() for name in EDITOR_INPUTS})

    def test_editor_digest_rechecked_before_copy(self):
        script = PACKAGE.read_text(encoding="utf-8")
        start = script.index("        $before = (Get-FileHash")
        end = script.index("        Copy-Item", start)
        guard = script[start:end]
        assert "Copy-Item" not in guard and "New-Item" not in guard
        with self.preflight.open("a", encoding="utf-8") as ps:
            ps.write(r"""
$relative = 'Assets\MarkdownEditor\assets\index-v23.js'
$file = Get-Item -LiteralPath (Join-Path $publish $relative)
[IO.File]::WriteAllText($file.FullName, 'synthetic replacement after validation')
""")
            ps.write(guard + "Write-Output 'STAGING_GUARD_OK'\n")
        self.commit_fixture("Editor staging guard fixture")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("PRE_FLIGHT_OK", result.stdout)
        self.assertIn("Editor publish input changed after preflight", result.stderr)
        self.assertNotIn("STAGING_GUARD_OK", result.stdout)
        self.assertFalse((self.root / "artifacts").exists())

    def test_wrong_architecture_rejected(self):
        self.document["architecture"] = "other"
        self.write_lock()
        self.commit_fixture("Inert wrong lock architecture fixture")
        self.blocked("Reviewed media lock is not UCRT64 x64")


if __name__ == "__main__":
    unittest.main()
