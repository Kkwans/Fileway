"""Verify movie CTA wiring and unchanged WinUI input semantics without a desktop."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


def between(text, first, after):
    at = text.index(first)
    return text[at:text.index(after, at + len(first))]


class CinemaMoviePrimaryAction(unittest.TestCase):
    def setUp(self):
        self.detail = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.actions = between(self.detail, "private async Task DetailAsync(", "private FrameworkElement ComposeDetailIntro(")

    def test_ready_and_resume_movies_follow_the_original_exact_routes(self):
        movie = between(self.actions, "if (detail.Seasons.Count == 0)", "await BuildSeasonSectionAsync")
        self.assertIn('if (card.ContinueVersion is { } resume)\n                playback.Children.Add(DetailAction("继续观看", () => _ = StartAsync(resume, false, token), icon: "play", primary: true));', movie)
        self.assertIn('else if (card.CanPlay)\n                playback.Children.Add(DetailAction("播放", () => _ = PlayCardAsync(card, token), icon: "play", primary: true));', movie)
        self.assertEqual(movie.count('icon: "play", primary: true'), 2)
        self.assertIn('if (card.CanPlay)\n                playback.Children.Add(DetailAction("选择片源", () => _ = PlayCardAsync(card, token, choose: true)));', movie)
        self.assertIn('if (CanDownload && detail.CanDownload)', movie)

    def test_reuses_existing_decorative_path_with_native_button_metrics(self):
        detail_action = between(self.detail, "private Button DetailAction(", "private sealed class DetailCoverPanel")
        self.assertIn('button = Command(text, action, icon, primary)', detail_action)
        self.assertIn('StyleDetailAction(button, primary);', detail_action)
        self.assertIn('icon == "play"', detail_action)
        self.assertIn("Width = 13, Height = 14, VerticalAlignment = VerticalAlignment.Center", detail_action)
        self.assertIn("new Thickness(0, 1, 0, 0), IsHitTestVisible = false", detail_action)
        self.assertIn("AutomationProperties.SetAccessibilityView(play, AccessibilityView.Raw)", detail_action)
        self.assertIn("content.Children[0] = play;", detail_action)
        self.assertIn("CinemaDetailPrimaryButtonStyle", detail_action)
        self.assertIn("button.MinHeight = 40;", detail_action)
        self.assertIn("button.MinWidth = 148;", detail_action)
        self.assertIn("Control.ForegroundProperty", detail_action)

    def test_button_click_label_and_source_permissions_remain_native(self):
        code = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8")
        command = between(code, "private static Button Command(", "private void SetSearchAuthorization(")
        self.assertIn("button.Click += (_, _) => action();", command)
        self.assertIn("AutomationProperties.SetName(button, text);", command)
        self.assertIn("ToolTipService.SetToolTip(button, text);", command)


if __name__ == "__main__":
    unittest.main()