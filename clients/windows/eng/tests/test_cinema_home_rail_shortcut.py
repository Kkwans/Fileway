"""Static contract for the explicit card playback menu and its lifetime."""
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
        self.body = section(self.presentation, "private void AttachCardPlaybackMenu(", "private static string? ContinueTileWatchTime(")

    def test_shared_card_shortcut_keeps_resume_semantics_separate_from_episode_play(self):
        self.assertIn("homeRail: true", section(source("xaml"), "private async Task HomeAsync(", "if (Sections.Children.Count == 0)"))
        green = section(source("Discovery"), "private async Task<IReadOnlyList<CinemaPageCache.HomeLibraryShelf>> GreenSectionsAsync(", "private sealed record CatalogFacetLabels")
        self.assertEqual(green.count("homeRail: true"), 1)
        self.assertEqual(source("Discovery").count("homeRail: true"), 1)
        self.assertRegex(self.presentation, r"RailSection\([\s\S]+?bool homeRail = false\)")
        self.assertIn("Tile(card, landscape, token, homeRail: homeRail)", self.presentation)
        gallery = section(self.presentation, "private async Task ShowCatalogAsync(", "Arrange(ContentWidth);")
        self.assertIn('Tile(card, false, token, catalog: true,\n                    continueGallery: route.Row == "continue")',
                      gallery)
        self.assertNotIn("homeRail:", gallery)
        self.assertIn("Tile(episode, true, activeToken, activeQueue, resume)", source("Detail"))
        self.assertIn("AttachCardPlaybackMenu(button, card, accessibleTitle, token);", self.presentation)
        self.assertIn('if (card.ContinueVersion != null || card.CanPlay && card.Ref.Kind != "series")',
                      self.presentation)
        self.assertIn("bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;",
                      self.presentation)
        self.assertIn('if (card.ContinueVersion is { } resume)\n                playback.Children.Add(DetailAction("继续观看"',
                      source("Detail"))

    def test_context_menu_owns_keyboard_activation_and_focus_return(self):
        self.assertIn("button.ContextFlyout = menu;", self.body)
        self.assertIn("menu.Items.Add(play);", self.body)
        self.assertNotRegex(self.body, r"\.Focus\(|\.ShowAt\(|KeyboardAccelerator|PointerEntered|\.GotFocus|Hint\(")
        self.assertNotIn("button.Flyout =", self.body)
        self.assertIn("if (_openCardMenu == null && IsCurrentCard(button, card, token)) Go(new(Card: card));", self.presentation)

    def test_retired_card_cannot_play(self):
        guard = section(self.presentation, "private bool IsCurrentCard(", "private void AttachCardPlaybackMenu(")
        for gate in ("!_closed", "!token.IsCancellationRequested", "_current?.Token == token",
                     "card.Ref.Scope == _scope", "CanVisit(_page)", "button.IsLoaded", "button.XamlRoot == Root.XamlRoot"):
            self.assertIn(gate, guard)
        self.assertIn("play.IsEnabled = IsCurrentCard(button, card, token);", self.body)
        self.assertIn("if (IsCurrentCard(button, card, token)) _ = PlayCardAsync(card, token);", self.body)

    def test_menu_pauses_rotation_until_closed_or_detached(self):
        self.assertIn("_openCardMenu == null", section(self.presentation, "bool CanAdvance() =>", "async Task ShowAsync("))
        self.assertIn("if (play.IsEnabled) _openCardMenu = menu;", self.body)
        self.assertIn("if (ReferenceEquals(_openCardMenu, menu)) _openCardMenu = null;", self.body)
        self.assertIn("if (!ReferenceEquals(_openCardMenu, menu)) return;", self.body)
        self.assertIn("menu.Hide();", self.body)
        self.assertIn("_openCardMenu?.Hide();", self.presentation)

    def test_native_menu_action_keeps_full_name_and_episode_semantics(self):
        self.assertIn("var play = new MenuFlyoutItem", self.body)
        self.assertIn('Text = card.ContinueVersion == null ? "播放" : "继续播放"', self.body)
        self.assertIn('AutomationProperties.SetName(play, play.Text + " · " + title);', self.body)
        self.assertIn('AutomationProperties.SetAutomationId(play, "CinemaCardPlay");', self.body)
        self.assertIn("if (queue != null) button.Click += (_, _) => _ = PlayCardAsync(card, token, queue: queue);", self.presentation)


if __name__ == "__main__":
    unittest.main()
