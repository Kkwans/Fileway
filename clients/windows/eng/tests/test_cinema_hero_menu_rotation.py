"""Protect the featured slide's native popup anchor independently of focus."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
PRESENTATION = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
FEATURED = PRESENTATION.split("private void ShowFeatured", 1)[1].split("private bool IsKeyboardInside", 1)[0]
DISCOVERY = (VIEWS / "CinemaWindow.Discovery.cs").read_text(encoding="utf-8-sig")


class HeroMenuRotation(unittest.TestCase):
    def test_reads_live_menu_on_current_slide(self):
        self.assertIn('hero ? HeroButton("dots-three", "更多操作")', DISCOVERY)
        self.assertIn("more.Flyout = menu;", DISCOVERY)
        self.assertIn("actions.Children.Add(more);", DISCOVERY)
        self.assertIn("bool IsHeroMenuOpen() => active?.Actions.Children.OfType<Button>()", FEATURED)
        self.assertIn("button.Flyout?.IsOpen == true", FEATURED)

    def test_timer_and_completion_use_the_same_pause_conditions(self):
        guard = FEATURED.split("bool CanAdvance() =>", 1)[1].split(";", 1)[0]
        for term in ("MotionEnabled", "!_hovered", "!IsKeyboardInside(box)", "!IsHeroMenuOpen()"):
            self.assertIn(term, guard)
        self.assertIn("&& CanAdvance()) _ = ShowAsync((current + 1) % count, automatic: true);", FEATURED)
        completion = FEATURED.split("await DecodeArtworkAsync(", 1)[1]
        self.assertLess(completion.index("automatic && !CanAdvance()"), completion.index("Present(index);"))

    def test_manual_swap_retains_focus_and_popup_anchor_guard(self):
        replacement = FEATURED.split("if (current != index)", 1)[1].split("ApplyBackdrop(frame);", 1)[0]
        self.assertLess(replacement.index("if (IsKeyboardInside(hero) || IsHeroMenuOpen()) return;"),
                        replacement.index("Present(index);"))
        self.assertIn("dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);", FEATURED)

    def test_menu_pause_does_not_change_rotation_preference_or_disarm_timer(self):
        finish = FEATURED.split("finally", 1)[1].split("box.PointerEntered", 1)[0]
        self.assertIn("if (_slideRequest == load)", finish)
        self.assertIn("if (!_closed && !token.IsCancellationRequested && _advance != null) _carousel.Start();", finish)
        self.assertIn("if (count > 1 && _preferences.Rotate)", FEATURED)


if __name__ == "__main__":
    unittest.main()
