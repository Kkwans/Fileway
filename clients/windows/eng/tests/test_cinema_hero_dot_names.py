"""Hero dot accessible names distinguish duplicate content without changing visual layout."""
from pathlib import Path
import unittest


VIEW = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views" / "CinemaWindow.Presentation.cs"


class FeaturedDotNameTests(unittest.TestCase):
    def test_duplicate_only_within_the_displayed_groups(self):
        source = VIEW.read_text(encoding="utf-8")
        helper = source.split("private static string? FeaturedDotDistinctName(", 1)[1].split("private void ShowFeatured(", 1)[0]
        dots = source.split("private void ShowFeatured(", 1)[1].split("void Present(int index)", 1)[0]
        self.assertIn("Math.Min(featured.Count, 5)", dots)
        self.assertIn("count > 1 && i < count", dots)
        self.assertIn("FeaturedDotDistinctName(featured, count, i)", dots)
        self.assertIn("string.IsNullOrWhiteSpace(title)", helper)
        self.assertIn("other < count", helper)
        self.assertIn("other != index", helper)
        self.assertIn("StringComparison.OrdinalIgnoreCase", helper)
        self.assertIn("var normalized = title.Trim();", helper)
        self.assertIn("featured[other].Title?.Trim()", helper)
        self.assertIn("第 {index + 1} 项", helper)
        self.assertNotIn(".Year", helper)

    def test_name_does_not_change_hint_click_or_published_item_status(self):
        source = VIEW.read_text(encoding="utf-8")
        show = source.split("private void ShowFeatured(", 1)[1].split("private bool IsKeyboardInside(", 1)[0]
        self.assertIn('Hint(dot, "切换到 " + featured[i].Title);', show)
        self.assertIn("AutomationProperties.SetName(dot, distinctName);", show)
        self.assertIn('AutomationProperties.SetItemStatus(button, i == index ? "当前推荐" : "");', show)
        self.assertIn("dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);", show)
        self.assertNotIn("ToolTipService.SetToolTip(dot", show)


if __name__ == "__main__":
    unittest.main()
