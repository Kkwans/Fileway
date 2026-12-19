"""Keep a text-only featured work from inheriting a different work's picture."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
SOURCE = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
FEATURED = SOURCE.split("private void ShowFeatured(", 1)[1].split("private bool IsKeyboardInside(", 1)[0]
PUBLISH = FEATURED.split("await DecodeArtworkAsync", 1)[1].split("finally", 1)[0]
RESET = SOURCE.split("private void ResetBackdropArtwork()", 1)[1].split("private double FeaturedSceneHeight", 1)[0]
PAINT = SOURCE.split("private void ApplyBackdrop(DecodedArtwork? frame, bool highContrast)", 1)[1].split("private async Task SetDetailBackdropAsync", 1)[0]


class HeroNullArtworkHandoff(unittest.TestCase):
    def test_retire_only_different_text_only_work_after_all_ownership_checks(self):
        steps = (
            "_slideRequest != load",
            "card.Ref.Scope != _scope",
            "automatic && !CanAdvance()",
            "if (current != index)",
            "if (IsKeyboardInside(hero) || IsHeroMenuOpen()) return;",
            "if (frame is null && featured[current].Ref != card.Ref)",
            "var outgoing = _backdropTransition;",
            "_backdropTransition = null;",
            "outgoing?.Stop();",
            "ResetBackdropArtwork();",
            "Present(index);",
            "ApplyBackdrop(frame);",
        )
        offsets = [PUBLISH.index(step) for step in steps]
        self.assertEqual(offsets, sorted(set(offsets)))

    def test_existing_transitions_are_still_guarded_and_no_route_changes(self):
        self.assertIn("PreviousHomeBackdrop.Source = HomeBackdrop.Source = Ambient.Source =", RESET)
        self.assertIn('AutomationProperties.SetAutomationId(HomeBackdrop, "")', RESET)
        self.assertNotIn("SynchronizeBackdropSurfaces", RESET)
        self.assertNotIn("Visibility", RESET)
        self.assertIn("previous.Source = current.Source;", PAINT)
        self.assertIn("current.Source = frame?.Image;", PAINT)
        self.assertIn("if (_backdropTransition != storyboard) return;", PAINT)
        self.assertIn("Duration = TimeSpan.FromMilliseconds(360)", PAINT)


if __name__ == "__main__":
    unittest.main()
