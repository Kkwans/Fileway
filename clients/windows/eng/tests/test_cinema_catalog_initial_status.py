"""Source contracts for the scoped first-page progress status, not native pixels."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
PRESENTATION = (APP / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
SHELL = (APP / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
CATALOG = PRESENTATION.split("private async Task ShowCatalogAsync(", 1)[1]
LOAD = CATALOG.split("async Task LoadPageAsync(string? next)", 1)[1]


class CinemaCatalogInitialStatus(unittest.TestCase):
    def test_works_first_page_replaces_only_global_visual(self):
        self.assertLess(CATALOG.index("await AppendSubjectsAsync(route, token);"), CATALOG.index("if (firstPageStatus && !read.IsCompleted)"))
        self.assertIn("bool firstPageStatus = next == null && cachedCatalog is null && OwnsInitialStatus();", LOAD)
        self.assertEqual(CATALOG.count("Busy.Visibility ="), 1)
        self.assertNotIn("Busy.IsActive =", CATALOG)
        self.assertLess(LOAD.index("Busy.Visibility ="), LOAD.index("await Task.WhenAny(read, delay)"))
        self.assertIn("Busy.Visibility = warmCache ? Visibility.Collapsed : Visibility.Visible;", SHELL)
        self.assertIn("Busy.IsActive = !warmCache;", SHELL)

    def test_read_and_reveal_share_bounded_ownership(self):
        self.assertIn("const int initialStatusDelayMilliseconds = 250;", CATALOG)
        self.assertIn("CreateLinkedTokenSource(token)", LOAD)
        self.assertIn("if (firstPageStatus && !read.IsCompleted)", LOAD)
        self.assertIn("if (await Task.WhenAny(read, delay) == read) delayCancellation.Cancel();", LOAD)
        self.assertIn("else if (!read.IsCompleted && OwnsInitialStatus())", LOAD)
        self.assertIn("var page = await read;", LOAD)
        self.assertEqual(LOAD.count("ReadCatalogPageAsync("), 2)
        for term in ("ReferenceEquals(route, _page)", "scope == _scope", "Sections.Children.Contains(state)", "CanVisit(route)"):
            self.assertIn(term, CATALOG.split("bool OwnsInitialStatus()", 1)[1].split("async Task LoadPageAsync", 1)[0])

    def test_pending_status_is_one_static_polite_node_in_the_existing_body_slot(self):
        self.assertIn('Label("正在读取影视内容…", 19, true, lines: 2)', LOAD)
        self.assertIn('SetAutomationId(pending, "CinemaCatalogInitialStatus")', LOAD)
        self.assertEqual(LOAD.count("SetLiveSetting(pending, AutomationLiveSetting.Polite)"), 1)
        self.assertNotIn("RaiseAutomationEvent", LOAD)
        self.assertIn("state.Children.Add(pending);", LOAD)
        self.assertIn("Margin = new Thickness(0, 24, 0, 0), Visibility = Visibility.Collapsed", CATALOG)

    def test_outcomes_and_pagination_keep_existing_paths(self):
        for term in ('more.Content = "正在加载…";', 'more.Content = "加载更多";',
                     'ShowState("暂未加载到作品", "此目录还有内容可继续读取。");',
                     'ShowState("这里还没有作品",', 'ShowState("暂时无法读取影视内容",',
                     'header.Count.Visibility = grid.Visibility;'):
            self.assertIn(term, LOAD)


if __name__ == "__main__":
    unittest.main()
