"""Loss of isolation must fail before a WinUI process or Windows API call."""
from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

ENG = Path(__file__).resolve().parents[1]
PROBE = ENG / "local-player-probe"
LOADER = importlib.util.spec_from_file_location("fileway_local_player_probe", PROBE / "Run-LocalPlayerProbe.py")
assert LOADER and LOADER.loader
launcher = importlib.util.module_from_spec(LOADER)
LOADER.loader.exec_module(launcher)


class LocalProbeContracts(unittest.TestCase):
    def test_foreground_harness_dismisses_parkable_hwnd_but_releases_at_teardown(self):
        script = (ENG / "Test-PlayerSmoke.ps1").read_text(encoding="utf-8")
        dismissal = script.split("Send-Key $settings 'esc'", 1)[1].split('Complete-Step "settings-cycle-', 1)[0]
        self.assertIn("::IsWindowVisible($settings)", dismissal)
        self.assertIn("(Get-Surface 'settings') -eq [IntPtr]::Zero", dismissal)
        self.assertNotIn("::IsWindow($settings)", dismissal)
        teardown = script.split("$script:stage = 'close'", 1)[1].split("Complete-Step 'close'", 1)[0]
        self.assertIn("$script:seenSettingsWindows", teardown)
        self.assertIn("::IsWindow($_)", teardown)
        self.assertIn("::ProcessId($_)", teardown)

    def test_hook_only_exists_in_copy_and_does_not_enable_host_start(self):
        build = (PROBE / "Build-LocalPlayerProbe.ps1").read_text(encoding="utf-8")
        product = (ENG.parent / "src/Fileway.App/App.xaml.cs").read_text(encoding="utf-8")
        self.assertIn("ProductStartDisabled", build)
        self.assertIn("SuppressProbeSystemMedia", build)
        self.assertNotIn("SuppressProbeSystemMedia", product)
        self.assertIn("finally {", build)
        self.assertIn("[IO.File]::WriteAllBytes($path,$backups[$path])", build)
        source = (PROBE / "LocalPlayerProbe.cs").read_text(encoding="utf-8")
        self.assertIn("new ProbeLeaseRejection()", source)
        self.assertIn("OpenInputDesktop", source)

    def test_production_entrypoint_or_smtc_flag_blocks_before_desktop_or_copy(self):
        for flag in ("productionEntrypointDisabled", "systemMediaDisabled"):
            with self.subTest(flag=flag), tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                (root / "build-receipt.json").write_text(json.dumps(self.receipt(**{flag: False})), encoding="utf-8")
                with mock.patch.object(launcher.sys, "platform", "win32"), \
                     mock.patch.object(launcher, "sha", return_value="test-hash"), \
                     mock.patch.object(launcher.tempfile, "mkdtemp") as mkdir, \
                     self.assertRaisesRegex(RuntimeError, "isolated build receipt"):
                    launcher.launch(root, root / "fixture.avi")
                mkdir.assert_not_called()

    def test_payload_hash_changed_blocks_before_desktop_or_copy(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "build-receipt.json").write_text(json.dumps(self.receipt(dll="some-other-hash")), encoding="utf-8")
            with mock.patch.object(launcher.sys, "platform", "win32"), \
                 mock.patch.object(launcher, "sha", return_value="test-hash"), \
                 mock.patch.object(launcher.tempfile, "mkdtemp") as mkdir, \
                 self.assertRaisesRegex(RuntimeError, "isolated build receipt"):
                launcher.launch(root, root / "fixture.avi")
            mkdir.assert_not_called()

    def test_arbitrary_avi_hash_blocks_before_desktop_or_copy(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            avi = root / "fixture.avi"
            (root / "build-receipt.json").write_text(json.dumps(self.receipt()), encoding="utf-8")
            with mock.patch.object(launcher.sys, "platform", "win32"), \
                 mock.patch.object(launcher, "sha", side_effect=lambda path: "arbitrary" if path == avi else "test-hash"), \
                 mock.patch.object(launcher.tempfile, "mkdtemp") as mkdir, \
                 self.assertRaisesRegex(RuntimeError, "deterministic Fileway synthetic AVI"):
                launcher.launch(root, avi)
            mkdir.assert_not_called()

    @staticmethod
    def receipt(**kwargs):
        return {"schemaVersion": 1, "exe": "test-hash", "dll": "test-hash", "mpv": "test-hash",
                "source": "test-hash", "productionEntrypointDisabled": True, "systemMediaDisabled": True, **kwargs}


if __name__ == "__main__":
    unittest.main()
