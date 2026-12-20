"""Source contracts for artwork-centering; no GUI, media, or server."""
from pathlib import Path
import unittest


BASE = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
SOURCE = (BASE / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")


def section(start, end):
    a = SOURCE.index(start)
    return SOURCE[a:SOURCE.index(end, a + len(start))]


class ContinueArtworkShortcutContract(unittest.TestCase):
    def test_only_continue_rail_or_continue_gallery_opt_in(self):
        tile = section("    private FrameworkElement Tile(", "    private static void BindContinueArtworkShortcut(")
        self.assertIn("bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;", tile)
        self.assertIn("if (continuing && (homeRail || continueGallery)) BindContinueArtworkShortcut(region, visual, play, token);", tile)
        self.assertEqual(SOURCE.count("BindContinueArtworkShortcut("), 2)

    def test_native_actions_stay_direct_siblings(self):
        tile = section("    private FrameworkElement Tile(", "    private static void BindContinueArtworkShortcut(")
        self.assertIn("var region = new Grid();\n            region.Children.Add(button);", tile)
        self.assertIn("region.Children.Add(play);", tile)
        self.assertLess(tile.index("region.Children.Add(button);"), tile.index("region.Children.Add(play);"))
        self.assertIn("else button.Click += (_, _) => Go(new(Card: card));", tile)
        self.assertIn("() => _ = PlayCardAsync(card, token), \"play\", true", tile)
        self.assertIn("if (homeRail || (continueGallery && continuing)) BindHomeRailShortcut(region, button, play, token);", tile)
        self.assertIn("Grid wrapper => wrapper.Children.OfType<Button>().FirstOrDefault()", SOURCE)
        self.assertIn("visual.Children.Add(fill);", tile)
        self.assertIn("visual.Children.Add(progress);", tile)

    def test_render_only_uses_untranslated_arranged_slot_and_actual_artwork(self):
        bind = section("    private static void BindContinueArtworkShortcut(", "    private static void BindHomeRailShortcut(")
        self.assertIn("play.RenderTransform = shift;", bind)
        self.assertIn("artwork.TransformToVisual(region).TransformPoint(", bind)
        self.assertIn("y = center.Y - (play.ActualOffset.Y + play.ActualHeight / 2);", bind)
        self.assertIn("Math.Abs(y - shift.Y) >= .25", bind)
        self.assertIn("artwork.ActualHeight >= play.ActualHeight + 8", bind)
        self.assertIn("artwork.ActualWidth >= play.ActualWidth + 8", bind)
        self.assertNotRegex(bind, r"\.Focus\(|\.Measure\(|\.Arrange\(|\.(Margin|Height|Width|Visibility|Opacity|IsHitTestVisible|IsTabStop)\s*=(?!=)")
        self.assertNotIn("play.TransformToVisual", bind)

    def test_layout_observer_lasts_only_for_visible_attached_shortcut(self):
        bind = section("    private static void BindContinueArtworkShortcut(", "    private static void BindHomeRailShortcut(")
        self.assertEqual(bind.count("region.LayoutUpdated += Align;"), 1)
        self.assertEqual(bind.count("region.LayoutUpdated -= Align;"), 1)
        self.assertIn("if (observing == enabled) return;", bind)
        self.assertIn("void UpdateWatch() => Observe(region.IsLoaded && !token.IsCancellationRequested &&\n            play.Visibility == Visibility.Visible);", bind)
        self.assertIn("Observe(false);\n                return;", bind)
        self.assertIn("play.RegisterPropertyChangedCallback(UIElement.VisibilityProperty", bind)
        self.assertRegex(bind, r"region\.Unloaded[\s\S]*Observe\(false\);[\s\S]*UnregisterPropertyChangedCallback")


if __name__ == "__main__":
    unittest.main()
