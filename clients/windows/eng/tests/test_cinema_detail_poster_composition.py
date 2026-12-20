"""Source contracts for poster-only composition; no WinUI activation."""
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
P = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"


def between(code, begin, end):
    start = code.index(begin)
    return code[start:code.index(end, start + len(begin))]


class CinemaDetailCoverContract(unittest.TestCase):
    def setUp(self):
        self.detail = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.presentation = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")
        self.xaml = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        self.compose = between(self.detail, "private FrameworkElement ComposeDetailIntro(", "private StackPanel BuildDetailIntro(")

    def test_only_portrait_only_details_use_the_new_composition(self):
        self.assertIn("Sections.Children.Add(ComposeDetailIntro(card, intro, token))", self.detail)
        self.assertLess(self.compose.index("if (card.Backdrop is not null)"), self.compose.index("return intro;"))
        self.assertLess(self.compose.index("return intro;"), self.compose.index("if (card.Poster is null) return intro;"))
        self.assertEqual(self.compose.count("if (!_access.HighContrast) _restoreScene();"), 2)
        self.assertIn("_ = SetDetailBackdropAsync(card, token);", self.compose)
        self.assertIn("Stretch = Stretch.Uniform,", self.compose)
        backdrop = between(self.presentation, "private async Task SetDetailBackdropAsync(", "private static string Description(")
        self.assertIn("DecodeArtworkAsync(Backdrop, card.Backdrop, load.Token)", backdrop)
        self.assertIn("DecodeArtworkAsync(portrait, card.Poster, load.Token, portraitCover: true)", backdrop)
        self.assertNotIn("DecodeArtworkAsync(Backdrop, card.Poster", backdrop)
        for guard in ("_closed", "load.IsCancellationRequested", "_slideRequest != load", "!_detailScene",
                      "card.Ref.Scope != _scope", "_access.HighContrast"):
            self.assertLess(backdrop.index(guard), backdrop.index("if (portrait is null) ApplyBackdrop(frame);"))
        self.assertIn("portrait.Source = frame?.Image;", backdrop)
        self.assertIn("ApplyDetailPalette(frame?.Sample);", backdrop)
        self.assertEqual([n.get("Stretch") for n in self.xaml.iter(P + "Image") if n.get(X + "Name") == "Backdrop"], ["UniformToFill"])

    def test_asynchronous_artwork_never_drives_text_or_focus(self):
        self.assertIn("IsHitTestVisible = false,", self.compose)
        self.assertIn("AutomationProperties.SetAccessibilityView(artwork, AccessibilityView.Raw)", self.compose)
        self.assertIn("_ = SetDetailBackdropAsync(card, token, artwork);", self.compose)
        setter = between(self.presentation, "private async Task SetArtworkAsync(", "private static readonly SolidColorBrush ContinueRailFillBrush")
        self.assertIn("token.IsCancellationRequested || _closed || artwork.Scope != _scope", setter)
        self.assertIn('MarkReady(target, "CinemaArtworkReady");', setter)
        backdrop = between(self.presentation, "private async Task SetDetailBackdropAsync(", "private static string Description(")
        self.assertNotIn("MarkReady(portrait", backdrop)
        self.assertNotRegex(setter + backdrop, r"\b(Focus|ChangeView|BringIntoView|InvalidateMeasure)\(")
        panel = between(self.detail, "private sealed class DetailCoverPanel", "private static Windows.Foundation.Rect PlaceDetailCover")
        self.assertIn("_content.Measure(availableSize);", panel)
        self.assertIn("return _content.DesiredSize;", panel)
        self.assertIn("_content.Arrange(new Windows.Foundation.Rect(0, 0, finalSize.Width, finalSize.Height));", panel)
        self.assertNotIn("_cover.DesiredSize", panel)
        self.assertNotIn("_cover.Source", panel)

    def test_contrast_and_large_text_do_not_create_a_decorative_column(self):
        self.assertIn("() => !_access.HighContrast && _ui.TextScaleFactor <= 1.35", self.compose)
        dictionaries = self.xaml.find(f"./{P}Grid/{P}Grid.Resources/{P}ResourceDictionary/{P}ResourceDictionary.ThemeDictionaries")
        themes = list(dictionaries)
        values = {theme.get(X + "Key"): [n.text for n in theme if n.get(X + "Key") == "CinemaDetailCoverOpacity"] for theme in themes}
        self.assertEqual(values, {"Default": ["1"], "HighContrast": ["0"]})
        style, = [n for n in self.xaml.iter(P + "Style") if n.get(X + "Key") == "CinemaDetailCoverStyle"]
        self.assertEqual([(s.get("Property"), s.get("Value")) for s in style], [("Opacity", "{ThemeResource CinemaDetailCoverOpacity}")])
        self.assertIn("width < 760", self.detail)
        self.assertIn("!double.IsFinite(readingWidth) || !double.IsFinite(introHeight)", self.detail)


if __name__ == "__main__":
    unittest.main()
