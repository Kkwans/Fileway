"""Contracts for preserving the mounted Cinema Home navigation control."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
SHELL = (APP / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
NAV = SHELL.split("private void ShowNavigation(", 1)[1].split("private void SelectNavigation(", 1)[0]
HOME = SHELL.split("private async Task HomeAsync(", 1)[1].split("private void ShowHomeEmptyState(", 1)[0]


class CinemaHomeNavigationIdentity(unittest.TestCase):
    def test_only_exact_existing_first_home_control_is_eligible(self):
        self.assertIn("private Button? _homeNavigationButton;", SHELL)
        self.assertIn("ReferenceEquals(Navigation.Children[0], mountedHome)", NAV)
        self.assertIn("Navigation.Children.Count > 0", NAV)
        self.assertIn("i > 0; i--", NAV)
        self.assertIn("Navigation.Children.RemoveAt(i);", NAV)
        self.assertIn("else Navigation.Children.Clear();", NAV)

    def test_kept_home_updates_selection_without_moving_focus(self):
        self.assertIn("SelectNavigation(homeButton, _page);", NAV)
        self.assertIn('else _homeNavigationButton = Add("首页", new(), "home");', NAV)
        self.assertNotIn(".Focus(", NAV)
        self.assertNotIn("BringIntoView", NAV)
        self.assertNotIn("ChangeView(", NAV)

    def test_rebuild_still_updates_dynamic_and_permission_gated_items(self):
        self.assertIn("Utilities.Children.Clear();", NAV)
        self.assertIn("if (CanDownload)", NAV)
        self.assertIn("if (CanManageLibraries)", NAV)
        self.assertIn('Add(library.Name, new(Library: library), "folder")', NAV)
        self.assertIn('Hint(button, $"打开媒体库「{library.Name}」")', NAV)
        scope = NAV.split("if (capabilities.StructureKind)", 1)[1].split("UpdateSearchLabel(", 1)[0]
        self.assertIn('Add("全部电影", new(Filter: new CinemaQuery(home.Scope, StructureKind: "movie"))', scope)
        self.assertIn('Add("全部电视剧", new(Filter: new CinemaQuery(home.Scope, StructureKind: "series"))', scope)
        self.assertNotIn("library.Name ==", NAV)

    def test_source_clears_reference_and_only_current_home_may_build(self):
        changed = SHELL.split("private void SourceChanged(", 1)[1].split("private void Go(", 1)[0]
        self.assertLess(changed.index("_homeNavigationButton = null;"), changed.index("Navigation.Children.Clear();"))
        self.assertLess(changed.index("Navigation.Children.Clear();"), changed.index("_ = RenderAsync();"))
        current = "CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested)"
        self.assertIn(current, HOME)
        cold_home = HOME.split("// Until this Home response is confirmed", 1)[1].split("if (_scope.Source == CinemaSource.UGreen)", 1)[0]
        self.assertLess(cold_home.rindex(current), cold_home.index("ShowNavigation(home);"))
        self.assertLess(cold_home.index("if (home.Scope != requested)"), cold_home.index("ShowNavigation(home);"))
        self.assertEqual(SHELL.count("ShowNavigation(home);"), 1)


if __name__ == "__main__":
    unittest.main()
