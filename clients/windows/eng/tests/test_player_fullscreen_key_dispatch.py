"""Source contract for the player F11 dispatch fence; no native input is sent."""
from pathlib import Path
import re
import unittest


APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"


def source(path):
    return (APP / path).read_text(encoding="utf-8")


class PlayerFullscreenKeyDispatchContract(unittest.TestCase):
    def setUp(self):
        self.hud = source("Controls/Playback/ScreenboxPlayerControls.xaml.cs")
        self.overlay = source("MediaSurfaces/PlayerOverlayWindow.cs")
        self.player = source("MediaSurfaces/PlayerWindow.cs")
        self.popup = source("MediaSurfaces/PlayerSettingsWindow.cs")

    def test_each_routed_f11_branch_consumes_repeat_without_toggling(self):
        for name, code, command in (
            ("hud root", self.hud, "ToggleFullscreenRequested?.Invoke"),
            ("hud fallback", self.overlay, "ToggleFullscreenRequested?.Invoke"),
            ("player root", self.player, "await RunCommandAsync"),
        ):
            with self.subTest(route=name):
                branches = re.findall(r"if \(args\.Key == VirtualKey\.F11\)\s*\{([^{}]+)\}", code)
                self.assertEqual(len(branches), 1)
                body = branches[0]
                self.assertEqual(body.count(command), 1)
                self.assertIn("args.Handled = true;", body)
                self.assertRegex(body, r"args\.Handled = true;\s*if \(args\.KeyStatus\.WasKeyDown\) return;")
                self.assertLess(body.index("if (args.KeyStatus.WasKeyDown) return;"), body.index(command))
        hud_branch = re.search(r"if \(args\.Key == VirtualKey\.F11\)\s*\{([^{}]+)\}", self.hud).group(1)
        self.assertLess(hud_branch.index("if (args.KeyStatus.WasKeyDown) return;"),
                        hud_branch.index("Record(PlaybackDiagnosticEvent.FullscreenInput)"))

    def test_native_window_dispatch_and_unrelated_inputs_keep_their_routes(self):
        # WM_KEYDOWN already fences repetition through the physical previous-key bit.
        self.assertIn('if ((lParam.ToInt64() & (1L << 30)) == 0) HandleNativeKey(key);', self.player)
        self.assertIn('case VirtualKey.F11: _ = RunCommandAsync(() => SetFullscreenAsync(!DesiredFullscreen,', self.player)
        self.assertIn("else if (args.Key == VirtualKey.F10)", self.overlay)
        self.assertIn("else if (args.Key == VirtualKey.Escape)", self.overlay)
        self.assertIn("if (_menuOpen) return;", self.hud)
        self.assertNotIn("VirtualKey.F11", self.popup)
        self.assertIn("if (args.Handled || args.Key != VirtualKey.Escape) return;", self.popup)

    def test_pointer_fullscreen_remains_independent_of_keyboard_repeat(self):
        handler = re.search(r"private void Fullscreen_Click\([^\n]+\)\s*\{([^{}]+)\}", self.hud).group(1)
        self.assertIn("Record(PlaybackDiagnosticEvent.FullscreenInput);", handler)
        self.assertIn("ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty);", handler)
        self.assertNotIn("WasKeyDown", handler)


if __name__ == "__main__":
    unittest.main()

