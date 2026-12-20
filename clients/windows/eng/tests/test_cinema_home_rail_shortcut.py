"""Source contract for home-rail shortcut reveal, not a native input test."""
from pathlib import Path
import unittest


BASE = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


def source(name):
    return (BASE / f"CinemaWindow.{name}.cs").read_text(encoding="utf-8")


def section(text, start, end):
    a = text.index(start)
    return text[a:text.index(end, a + len(start))]


class HomeRailShortcutStateContract(unittest.TestCase):
    def setUp(self):
        self.presentation = source("Presentation")
        self.body = section(self.presentation, "private static void BindHomeRailShortcut(", "private static string EpisodeResumeText")

    def test_shared_card_shortcut_keeps_resume_semantics_separate_from_episode_play(self):
        self.assertIn("homeRail: true", section(source("xaml"), "private async Task HomeAsync(", "if (Sections.Children.Count == 0)"))
        green = section(source("Discovery"), "private async Task GreenSectionsAsync(", "private sealed record CatalogFacetLabels")
        self.assertEqual(green.count("homeRail: true"), 1)
        self.assertEqual(source("Discovery").count("homeRail: true"), 1)
        self.assertRegex(self.presentation, r"RailSection\([\s\S]+?bool homeRail = false\)")
        self.assertIn("Tile(card, landscape, token, homeRail: homeRail)", self.presentation)
        gallery = section(self.presentation, "private async Task ShowCatalogAsync(", "Arrange(ContentWidth);")
        self.assertIn('Tile(card, false, token, catalog: true,\n                    continueGallery: route.Row == "continue")',
                      gallery)
        self.assertNotIn("homeRail:", gallery)
        self.assertIn("Tile(episode, true, activeToken, activeQueue, resume)", source("Detail"))
        self.assertIn("BindHomeRailShortcut(region, button, play, token);", self.presentation)
        self.assertIn('queue == null && (card.ContinueVersion != null || card.CanPlay && card.Ref.Kind != "series")',
                      self.presentation)
        self.assertIn("bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;",
                      self.presentation)
        self.assertIn('if (card.ContinueVersion is { } resume)\n                playback.Children.Add(DetailAction("继续观看"',
                      source("Detail"))

    def test_focus_reads_live_target_and_mouse_kind_separately(self):
        self.assertIn("FocusManager.GetFocusedElement(root)", self.body)
        self.assertIn("ReferenceEquals(target, play) ||", self.body)
        self.assertIn("ReferenceEquals(target, details) && details.FocusState == FocusState.Keyboard", self.body)
        self.assertIn("bool show = mouseInside;", self.body)
        self.assertIn("!= Microsoft.UI.Input.PointerDeviceType.Mouse", self.body)
        self.assertIn("region.GotFocus += (_, _) => Refresh();", self.body)
        self.assertIn("region.LostFocus += (_, _) => Refresh();", self.body)
        self.assertNotRegex(self.body, r"\.Focus\(|Handled\s*=|TryEnqueue|Timer|AutomationProperties|IsTabStop")
        shared = section(self.presentation, "private bool IsKeyboardInside(", "private static void Hint")
        self.assertIn("FocusManager.GetFocusedElement(Root.XamlRoot)", shared)
        self.assertNotIn("FocusState.Keyboard", shared)

    def test_region_unmount_and_navigation_boundaries(self):
        self.assertIn("!region.IsLoaded", self.body)
        self.assertIn("token.IsCancellationRequested", self.body)
        self.assertRegex(self.body, r"region\.Unloaded[\s\S]*mouseInside = false;[\s\S]*play.Visibility = Visibility.Collapsed;")
        self.assertIn("region.PointerCanceled += (_, args) => ChangeMouse(args, false);", self.body)

    def test_actions_and_accessibility_remain_native_and_separate(self):
        tile = section(self.presentation, "private FrameworkElement Tile(", "private static void BindHomeRailShortcut(")
        self.assertIn("else button.Click += (_, _) => Go(new(Card: card));", tile)
        self.assertIn('play.Click += (_, _) => _ = PlayCardAsync(card, token);', tile)
        self.assertIn('var detailsName = (queue == null ? "查看详情 · "', tile)
        self.assertIn('AutomationProperties.SetName(button, detailsName);', tile)
        self.assertNotIn('Hint(button,', tile)
        self.assertIn('Hint(play, (card.ContinueVersion == null ? "播放 · " : "继续播放 · ")', tile)
        assert tile.index("region.Children.Add(button);") < tile.index("region.Children.Add(play);")


if __name__ == "__main__":
    unittest.main()
