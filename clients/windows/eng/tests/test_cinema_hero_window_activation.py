"""Inactive-window auto-rotation source rules and an inert interleaving model; no WinUI runtime."""
from dataclasses import dataclass
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
PRESENTATION = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
SHELL = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
FEATURED = PRESENTATION.split("private void ShowFeatured(", 1)[1].split("private bool IsKeyboardInside", 1)[0]


@dataclass
class RotationModel:
    # Only an inert model of guard timing; focus, activation and rendering
    # are inputs here, not observations of a Windows window.
    active: bool = False
    visible: bool = True
    minimized: bool = False
    enabled: bool = True
    focus_in_hero_box: bool = False
    motion: bool = True
    current: str | None = None
    pending: str | None = None

    def activate(self, state):
        self.active = state in ("CodeActivated", "PointerActivated")

    def permitted(self):
        return self.active and self.visible and not self.minimized and self.motion and not self.focus_in_hero_box

    def initial_or_manual(self, slide):
        self.current = slide

    def tick(self, target):
        if self.enabled and self.permitted():
            self.pending = target

    def finish_automatic(self):
        if self.pending is not None and self.permitted():
            self.current = self.pending
        self.pending = None

    def save_rotation_disabled(self):
        self.enabled = False
        self.pending = None  # Existing route-generation cancellation, not an activation behavior.


class HeroWindowActivationContract(unittest.TestCase):
    def test_activation_starts_false_and_is_synchronous_and_window_owned(self):
        self.assertIn("private bool _rotationWindowActive;", SHELL)
        ctor = SHELL.split("InitializeComponent();", 1)[1].split("private bool _closePrompt;", 1)[0]
        self.assertLess(ctor.index("Activated += OnCinemaActivated;"), ctor.index("Root.Loaded +="))
        handler = SHELL.split("private void OnCinemaActivated(", 1)[1].split("private void OnWindowChanged", 1)[0]
        self.assertIn("_rotationWindowActive = args.WindowActivationState != WindowActivationState.Deactivated;", handler)
        self.assertNotIn("DispatcherQueue", handler)
        self.assertNotIn("_carousel", handler)
        self.assertNotIn("_slideRequest", handler)
        dispose = SHELL.split("public void Dispose()", 1)[1].split("private void WindowLayoutChanged", 1)[0]
        self.assertIn("Activated -= OnCinemaActivated;", dispose)

    def test_tick_and_delayed_commit_use_same_activation_gate(self):
        guard = FEATURED.split("bool CanAdvance() =>", 1)[1].split(";", 1)[0]
        self.assertIn("_rotationWindowActive", guard)
        self.assertNotIn("GetForegroundWindow", FEATURED)
        for old in ("AppWindow.IsVisible", "OverlappedPresenterState.Minimized", "MotionEnabled", "!IsKeyboardInside(box)"):
            self.assertIn(old, guard)
        self.assertIn("&& CanAdvance()) _ = ShowAsync((current + 1) % count, automatic: true);", FEATURED)
        completion = FEATURED.split("await DecodeArtworkAsync(", 1)[1].split("finally", 1)[0]
        self.assertLess(completion.index("automatic && !CanAdvance()"), completion.index("Present(index);"))
        self.assertLess(completion.index("automatic && !CanAdvance()"), completion.index("ApplyBackdrop(frame);"))
        self.assertEqual(FEATURED.count("_rotationWindowActive"), 1)

    def test_initial_manual_and_saved_preference_stay_separate(self):
        self.assertIn("dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);", FEATURED)
        self.assertIn("_ = ShowAsync(0, automatic: false);", FEATURED)
        self.assertIn("if (count > 1 && _preferences.Rotate)", FEATURED)
        self.assertIn("Interval = TimeSpan.FromSeconds(10)", SHELL)
        saved = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
        saved = saved.split("private async void Settings_Click(", 1)[1]
        self.assertLess(saved.index("_preferences = saved with"), saved.index("await RenderAsync();"))
        self.assertIn("_current?.Cancel(); _current?.Dispose();", SHELL)
        self.assertIn("StopCarousel();", SHELL.split("private async Task RenderAsync(", 1)[1])


class InertRotationInterleavings(unittest.TestCase):
    def test_never_activated_initial_and_manual_remain_reachable(self):
        m = RotationModel()
        m.initial_or_manual("A")
        m.tick("B")
        self.assertIsNone(m.pending)
        self.assertEqual(m.current, "A")
        m.initial_or_manual("B")
        self.assertEqual(m.current, "B")

    def test_both_activated_states_allow_tick_when_new_pause_is_absent(self):
        for reason in ("CodeActivated", "PointerActivated"):
            m = RotationModel(current="A")
            m.activate(reason)
            m.tick("B")
            m.finish_automatic()
            self.assertEqual(m.current, "B")

    def test_visible_inactive_timer_does_not_admit_decode(self):
        m = RotationModel(current="A")
        m.activate("CodeActivated")
        m.activate("Deactivated")
        m.tick("B")
        self.assertIsNone(m.pending)
        self.assertEqual(m.current, "A")

    def test_decode_finishing_while_inactive_does_not_publish(self):
        m = RotationModel(current="A")
        m.activate("PointerActivated")
        m.tick("B")
        m.activate("Deactivated")
        self.assertEqual(m.pending, "B")  # Not a claim of background cancellation.
        m.finish_automatic()
        self.assertEqual(m.current, "A")

    def test_completed_after_reactivation_is_allowed_under_current_semantics(self):
        m = RotationModel(current="A")
        m.activate("CodeActivated")
        m.tick("B")
        m.activate("Deactivated")
        m.activate("PointerActivated")
        m.finish_automatic()
        self.assertEqual(m.current, "B")

    def test_restore_still_needs_activation_and_minimize_still_pauses(self):
        m = RotationModel(current="A")
        m.activate("CodeActivated")
        m.minimized = True
        m.tick("B")
        self.assertIsNone(m.pending)
        m.activate("Deactivated")
        m.minimized = False
        m.tick("B")
        self.assertIsNone(m.pending)
        m.activate("CodeActivated")
        m.tick("B")
        self.assertEqual(m.pending, "B")

    def test_existing_focus_motion_and_rotate_pause_remain(self):
        m = RotationModel(current="A", focus_in_hero_box=True)
        m.activate("CodeActivated")
        m.tick("B")
        self.assertIsNone(m.pending)
        m.focus_in_hero_box = False
        m.motion = False
        m.tick("B")
        self.assertIsNone(m.pending)
        m.motion = True
        m.tick("B")
        self.assertEqual(m.pending, "B")
        m.save_rotation_disabled()
        m.finish_automatic()
        m.tick("B")
        self.assertIsNone(m.pending)
        self.assertEqual(m.current, "A")


if __name__ == "__main__":
    unittest.main()
