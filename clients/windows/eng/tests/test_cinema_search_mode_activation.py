"""Source wiring checks for catalog search mode activation; not a native UI test."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
DISCOVERY = (VIEWS / "CinemaWindow.Discovery.cs").read_text(encoding="utf-8-sig")
SHELL = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
MODES = DISCOVERY.split("void Tab(SearchKind mode, string name)", 1)[1].split(
    "if (route.Kind != SearchKind.Works)", 1
)[0]


class CinemaSearchModeActivation(unittest.TestCase):
    def test_current_mode_exposes_status_without_disabling_its_button(self):
        self.assertIn("bool selected = mode == route.Kind;", MODES)
        self.assertIn("}, primary: selected);", MODES)
        self.assertIn('if (selected) AutomationProperties.SetItemStatus(option, "当前搜索类型");', MODES)
        self.assertNotIn("IsEnabled =", MODES)
        self.assertNotIn("IsTabStop =", MODES)

    def test_repeat_and_retired_events_do_not_go_but_real_switch_keeps_same_query(self):
        guard = "if (selected || _closed || token.IsCancellationRequested || !ReferenceEquals(route, _page)) return;"
        activation = "Go(route with { Kind = mode, Offset = 0 });"
        self.assertIn(guard, MODES)
        self.assertLess(MODES.index(guard), MODES.index(activation))
        self.assertEqual(MODES.count("Go("), 1)

    def test_modes_still_follow_source_capabilities_even_for_empty_results(self):
        self.assertIn('Tab(SearchKind.Works, "作品");', MODES)
        self.assertIn('if (caps.People) Tab(SearchKind.People, "人物");', MODES)
        self.assertIn('if (caps.Collections) Tab(SearchKind.Collections, "合集");', MODES)
        self.assertIn("header.Children.Add(tabs);", MODES)

    def test_explicit_refresh_retains_its_own_command_without_adding_history(self):
        refresh = SHELL.split("private void Refresh_Click(", 1)[1].split("private void SubmitSearch(", 1)[0]
        self.assertIn("_ = RenderAsync(preserveCurrentWhileRefreshing: true);", refresh)
        self.assertNotIn("Go(", refresh)
        self.assertNotIn("RememberVisit", refresh)


if __name__ == "__main__":
    unittest.main()
