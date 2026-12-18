"""Source fence for the Windows full-screen authority boundary; no native player."""
from pathlib import Path
import re
import unittest


APP = Path(__file__).resolve().parents[2] / "src"


def read(relative):
    return (APP / relative).read_text(encoding="utf-8")


def section(text, start, end):
    i = text.index(start)
    return text[i:text.index(end, i + len(start))]


def normalized(text):
    return re.sub(r"\s+", " ", text)


class PlayerFullscreenAuthorityContract(unittest.TestCase):
    def setUp(self):
        self.engine = read("Fileway.Playback/MpvPlaybackSession.cs")
        self.contract = read("Fileway.Playback/Contracts/PlaybackSurface.cs")
        self.window = read("Fileway.App/MediaSurfaces/PlayerWindow.cs")
        self.fullscreen = read("Fileway.App/MediaSurfaces/PlayerWindow.Fullscreen.cs")
        self.overlay = read("Fileway.App/MediaSurfaces/PlayerOverlayWindow.cs")
        self.controls = read("Fileway.App/Controls/Playback/ScreenboxPlayerControls.xaml.cs")

    def test_only_opted_in_host_ignores_renderer_window_commands(self):
        self.assertIn("interface IHostOwnedPlaybackFullscreen : IPlaybackWindowControl { }", self.contract)
        self.assertIn("PlayerWindow : Window, IPlaybackSurface, IHostOwnedPlaybackFullscreen", self.window)
        branch = section(self.engine, 'case "fullscreen" when', 'case "track-list"')
        self.assertIn("lock (_gate) { _nativeFullscreen = fullscreen;", normalized(branch))
        self.assertIn("_surface is not IHostOwnedPlaybackFullscreen && _hostFullscreen != fullscreen;", normalized(branch))
        self.assertIn("if (forwardFullscreen) _ = SetHostFullscreenAsync(fullscreen);", branch)
        forward = section(self.engine, "private async Task SetHostFullscreenAsync(", "private async Task ShowControlsAsync(")
        self.assertIn("await window.SetFullscreenAsync(fullscreen, CancellationToken.None)", forward)

    def test_owner_sends_next_desired_state_without_faking_native_acknowledgement(self):
        update = section(self.engine, "private void HostFullscreenChanged(", "private static async Task ObserveWindowCommandAsync(")
        self.assertIn("if (_closing) return;", update)
        self.assertIn("if (_surface is not IHostOwnedPlaybackFullscreen) { if (_nativeFullscreen == fullscreen) return; _nativeFullscreen = fullscreen; }", normalized(update))
        self.assertEqual(update.count("QueueAsync("), 1)
        self.assertIn('QueueAsync([["set", "fullscreen", fullscreen ? "yes" : "no"]]', update)

    def test_subtitles_overlay_and_presentation_remain_host_driven(self):
        self.assertIn("if (_disposed || _detached || _closing || fullscreen == DesiredFullscreen) return;", self.fullscreen)
        self.assertIn("_overlay.SetFullscreen(DesiredFullscreen); UpdateBoundsCore();", normalized(self.fullscreen))
        self.assertIn("FullscreenChanged?.Invoke(this, DesiredFullscreen);", self.fullscreen)
        self.assertIn("_controls.SetFullscreen(fullscreen);", self.overlay)
        style = section(self.controls, "public void SetFullscreen(", "public void NotifyActivity()")
        self.assertIn("_fullscreen = fullscreen;", style)
        self.assertIn("UpdateSubtitleSafeArea();", style)
        self.assertIn("await control.SetSubtitleFullscreenAsync(next.Fullscreen, _lifetime.Token);", self.controls)

    def test_production_embedded_mode_does_not_enable_new_engine_input(self):
        for flag in ('("config", "no")', '("scripts", "")', '("input-default-bindings", "no")',
                     '("input-builtin-bindings", "no")', '("input-vo-keyboard", "no")'):
            self.assertIn(flag, self.engine)
        self.assertNotIn('"input-ipc-server"', self.engine)


if __name__ == "__main__":
    unittest.main()
