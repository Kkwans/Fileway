"""Source and routing contracts for paged person/collection search."""
from pathlib import Path
import unittest

VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"


class CinemaSubjectSearchEmptyStateContract(unittest.TestCase):
    def setUp(self):
        discovery = (VIEWS / "CinemaWindow.Discovery.cs").read_text(encoding="utf-8")
        start = discovery.index("private async Task AppendSubjectsAsync(")
        self.method = discovery[start:discovery.index("\n    }", start)]

    def test_empty_notice_is_local_reusable_and_not_attached_with_results(self):
        self.assertIn("hasResults |= list.Children.Count != 0", self.method)
        self.assertIn("if (emptyState != null) emptyState.Visibility = Visibility.Collapsed", self.method)
        self.assertEqual(self.method.count("PlaceAboveFooter(emptyState)"), 1)
        self.assertIn('Label(next != null ? "暂未加载到匹配项" : "未找到匹配项"', self.method)
        self.assertNotIn("ShowMessage(", self.method)

    def test_keeps_manual_paging_and_authorization_checks(self):
        self.assertEqual(self.method.count("ReadCatalogPageAsync(route"), 2)
        self.assertEqual(self.method.count("if (!MayShowPage(requestedCursor)) return;"), 2)
        self.assertIn("token.ThrowIfCancellationRequested()", self.method)
        self.assertIn("if (loading || !OwnsPage(requestedCursor) || !CanVisit(route)) return;", self.method)
        self.assertIn("if (route.RequiresSearch && !CanVisit(route)) ShowSearchRecovery()", self.method)
        self.assertIn("if (currentCursor is { } next) _ = LoadPageAsync(next)", self.method)
        self.assertIn("catch (Exception error) when (requestedCursor != null)", self.method)
        self.assertNotIn("AppendSubjectsAsync(route,", self.method)

    def test_one_footer_is_kept_live_between_pages_and_retries(self):
        self.assertEqual(self.method.count("var more = new Button"), 1)
        self.assertEqual(self.method.count("Sections.Children.Add(more)"), 1)
        self.assertIn("if (currentCursor == null && requestedCursor != null)\n                    Sections.Children.Remove(more);", self.method)
        self.assertIn("Sections.Children.Insert(index, element);", self.method)
        self.assertIn("PlaceAboveFooter(list)", self.method)
        self.assertIn('AutomationProperties.SetName(more, "加载更多")', self.method)
        self.assertIn('AutomationProperties.SetAutomationId(more, "CinemaSubjectLoadMore")', self.method)
        self.assertIn('AutomationProperties.SetItemStatus(more, "正在加载")', self.method)
        self.assertNotIn("more.IsEnabled", self.method)
        self.assertIn("if (currentCursor == null && requestedCursor != null && more.FocusState == FocusState.Keyboard &&", self.method)
        self.assertIn("ReferenceEquals(FocusManager.GetFocusedElement(Root.XamlRoot), more)", self.method)
        self.assertEqual(self.method.count(".Focus("), 1)
        self.assertLess(self.method.index("target.Focus(FocusState.Keyboard)"), self.method.index("Sections.Children.Remove(more)"))

    def test_late_or_detached_footer_cannot_commit_results(self):
        self.assertIn("ReferenceEquals(route, _page) && scope == _scope", self.method)
        self.assertIn("requestedCursor == null || Sections.Children.IndexOf(more) >= 0", self.method)
        self.assertIn("if (requestedCursor != null && OwnsPage(requestedCursor))", self.method)


if __name__ == "__main__":
    unittest.main()
