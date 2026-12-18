"""Source scope and routing contracts for paged person/collection search."""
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
        self.assertEqual(self.method.count("Sections.Children.Add(emptyState)"), 1)
        self.assertIn('Label(next != null ? "暂未加载到匹配项" : "未找到匹配项"', self.method)
        self.assertIn("AppendSubjectsAsync(route, next, token, emptyState, hasResults)", self.method)
        self.assertNotIn("ShowMessage(", self.method)

    def test_keeps_manual_paging_and_authorization_checks(self):
        self.assertEqual(self.method.count("ReadCatalogPageAsync(route"), 2)
        self.assertEqual(self.method.count("token.ThrowIfCancellationRequested()"), 2)
        self.assertIn("if (next != null)", self.method)
        self.assertIn("if (!more.IsEnabled || token.IsCancellationRequested || !CanVisit(route)) return", self.method)
        self.assertIn("if (!token.IsCancellationRequested) Sections.Children.Remove(more)", self.method)
        self.assertIn("if (route.RequiresSearch && !CanVisit(route)) ShowSearchRecovery()", self.method)
        self.assertIn("more.IsEnabled = true", self.method)


if __name__ == "__main__":
    unittest.main()
