"""Protect the local keyboard handoff without rerouting pointer or playback actions."""
from pathlib import Path
import unittest


DETAIL = (Path(__file__).resolve().parents[2] / "src/Fileway.App/Views/CinemaWindow.Detail.cs").read_text(
    encoding="utf-8-sig"
)
PUBLISH = DETAIL.split("void PublishEpisodes(Button? retainedMore)", 1)[1].split(
    "void LoadMoreEpisodes(Button origin)", 1
)[0]
PAGING = DETAIL.split("void LoadMoreEpisodes(Button origin)", 1)[1].split("void SetDisclosure", 1)[0]


class EpisodePagingFocus(unittest.TestCase):
    def test_keyboard_publish_keeps_attached_episode_and_footer_instances(self):
        clear = PUBLISH.split("if (retainedMore is null)", 1)[1].split("compactCards = null;", 1)[0]
        self.assertIn("grid.Children.Clear()", clear)
        self.assertIn("content.Children.Remove(more)", clear)
        self.assertIn("episodes.Skip(grid.Children.Count).Take(shown - grid.Children.Count)", PUBLISH)
        self.assertIn("if (episodes.Count > shown && more is null)", PUBLISH)
        self.assertIn("PublishEpisodes(keyboard ? origin : null)", PAGING)
        self.assertLess(PUBLISH.index("content.Children.Add(nextPage)"), PUBLISH.index("Layout(width)"))

    def test_handoff_checks_actual_ownership_current_episode_and_target(self):
        self.assertIn("ReferenceEquals(FocusManager.GetFocusedElement(root), origin)", PAGING)
        self.assertIn("origin.FocusState == FocusState.Keyboard && OwnsFocus()", PAGING)
        self.assertIn("item is Control { IsEnabled: true, Visibility: Visibility.Visible, IsTabStop: true } target", PAGING)
        self.assertIn("ReferenceEquals(target.XamlRoot, root) && target.Focus(FocusState.Keyboard)", PAGING)
        self.assertGreaterEqual(PAGING.count("episodeToken.IsCancellationRequested"), 2)
        self.assertLess(PAGING.index("!ReferenceEquals(more, origin)"), PAGING.index("shown += previewCount"))
        for forbidden in ("DispatcherQueue", "StartBringIntoView", "PlayCardAsync", "ReadSeasonAsync", "await"):
            self.assertNotIn(forbidden, PAGING)

    def test_intermediate_keep_footer_and_terminal_fallback_runs_before_removal(self):
        steps = (
            "int index = firstNew;",
            "if (TryFocus(grid.Children[index])) return;",
            "if (shown < episodes.Count) return;",
            "int index = firstNew - 1;",
            "TryFocus(_preferences.Numbers ? numeric : graphic);",
            "if (shown >= episodes.Count && ReferenceEquals(more, origin))",
            "content.Children.Remove(origin);",
        )
        positions = [PAGING.index(step) for step in steps]
        self.assertEqual(positions, sorted(positions))
        self.assertEqual(PAGING.count("content.Children.Remove(origin);"), 1)

    def test_pointer_keeps_the_legacy_first_item_only_without_keyboard_fallback(self):
        self.assertIn("origin.FocusState == FocusState.Pointer && OwnsFocus()", PAGING)
        branch = PAGING.split("if (!keyboard)", 1)[1].split("bool TryFocus", 1)[0]
        self.assertIn("if (pointer && firstNew < grid.Children.Count", branch)
        self.assertIn("next.Focus(FocusState.Keyboard)", branch)
        self.assertNotIn("TryFocus", branch)


if __name__ == "__main__":
    unittest.main()
