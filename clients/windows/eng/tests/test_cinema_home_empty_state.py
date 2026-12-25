"""Source contracts for the Film Home empty state and its existing destinations."""
import re
import unittest
from pathlib import Path

VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"


def source(file):
    return (VIEWS / file).read_text(encoding="utf-8")


def method(text, signature):
    start = text.index(signature)
    finish = text.index("\n    }", start)
    return text[start:finish + 6]


class CinemaHomeEmptyStateContract(unittest.TestCase):
    def setUp(self):
        self.source = source("CinemaWindow.xaml.cs")
        self.home = method(self.source, "private async Task HomeAsync(")
        self.message = method(self.source, "private void ShowHomeEmptyState(")
        self.green = method(source("CinemaWindow.Discovery.cs"), "private async Task<IReadOnlyList<CinemaPageCache.HomeLibraryShelf>> GreenSectionsAsync(")

    def test_existing_content_or_failed_row_is_not_an_empty_home(self):
        self.assertIn("ShowFeatured(featured, token)", self.home)
        self.assertIn("Sections.Children.Add(RailSection(", self.home)
        self.assertIn("Sections.Children.Add(Command(", self.home)
        self.assertIn(
            "if (Sections.Children.Count == 0) ShowHomeEmptyState(home, token);",
            self.home)
        self.assertRegex(self.green, r"if \(home\.Libraries\.Count == 0\)\s*\{\s*ShowHomeEmptyState\(home, token\);\s*return \[\];")
        self.assertNotIn("ShowHomeEmptyState", method(self.source, "private async Task RenderAsync("))

    def test_only_existing_management_authorization_enables_internal_navigation(self):
        self.assertIn('home.State == "no_libraries" && CanManageLibraries', self.message)
        self.assertIn("if (IsCurrent() && CanManageLibraries) Go(new(Row: LibraryManagementRow));", self.message)
        self.assertIn("if (IsCurrent()) _ = RenderAsync();", self.message)
        self.assertIn("StateIsCurrent(home.Scope, _scope, _closed, token.IsCancellationRequested)", self.message)
        self.assertIn("if (!IsCurrent()) return;", self.message)
        self.assertIn('Add("媒体库管理", new(Row: LibraryManagementRow)', self.source)

    def test_restricted_has_no_retry_and_scanning_can_refresh(self):
        calls = re.findall(r'ShowMessage\("[^"]+", "[^"]+?"[^;]*\);', self.message)
        by_title = {call.split('"')[1]: call for call in calls}
        self.assertNotIn(", Refresh", by_title["暂无可浏览的作品"])
        self.assertNotIn(", Refresh", calls[0])
        self.assertIn("绿联云", calls[0])
        self.assertIn(", Refresh", by_title["正在扫描影视目录"])
        self.assertIn(", Refresh", by_title["绿联影视来源暂无媒体库"])
        self.assertIn('OpenManagement, "打开媒体库管理"', by_title["还没有媒体库"])


if __name__ == "__main__":
    unittest.main()
