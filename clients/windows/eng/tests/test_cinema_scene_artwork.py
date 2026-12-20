"""Windows cinema drawing contracts. These checks do not launch the app or invent artwork."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
SCENE = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
PIXELS = (VIEWS / "CinemaWindow.Artwork.cs").read_text(encoding="utf-8-sig")
HERO = (VIEWS / "CinemaWindow.Hero.cs").read_text(encoding="utf-8-sig")
DETAIL = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
SHELL = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
XAML = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
NAME = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"


def named(root, name):
    return next(node for node in root.iter() if node.get(NAME) == name)


class CinemaSceneContract(unittest.TestCase):
    def test_full_resolution_picture_and_window_tone_are_independent(self):
        scene = named(XAML, "Scene")
        ambient = named(XAML, "Atmosphere")
        self.assertNotIn(ambient, list(scene.iter()))
        for name in ("HomeBackdrop", "Backdrop", "PreviousHomeBackdrop", "PreviousBackdrop"):
            self.assertEqual(named(scene, name).get("Stretch"), "Uniform")
        for name in ("Ambient", "PreviousAmbient"):
            self.assertEqual(named(ambient, name).get("Stretch"), "Fill")
        self.assertNotIn("HomeBackdropTop", SCENE)
        self.assertNotIn("Canvas.SetTop", SCENE)
        self.assertIn("BackdropViewport.Height = stacked > 0 ? stacked : double.NaN;", SCENE)
        self.assertIn("LayoutScene(intro.MaxWidth);", DETAIL)
        self.assertIn("LayoutScene(content.Panel.MaxWidth);", SCENE)

    def test_same_bounded_still_supplies_both_samples_without_player_access(self):
        self.assertEqual(SCENE.count("_service.OpenArtworkAsync("), 1)
        self.assertNotIn("_service", PIXELS)
        self.assertNotIn("_player", PIXELS)
        self.assertIn("ReadAmbientAsync(decoder, token)", PIXELS)
        self.assertIn("await decoder.GetPixelDataAsync(", PIXELS)
        self.assertIn("Math.Max(decoder.PixelWidth, decoder.PixelHeight)", PIXELS)
        self.assertIn("decoder.PixelHeight * scale", PIXELS)
        self.assertIn("decoder.PixelWidth * scale", PIXELS)
        self.assertIn("ExifOrientationMode.RespectExifOrientation", PIXELS)
        self.assertIn("BitmapAlphaMode.Premultiplied", PIXELS)
        self.assertIn("sample.BuildBackdrop(dark: true)", PIXELS)
        self.assertIn("if (!portraitCover) FeatherEdges(", PIXELS)
        self.assertLess(PIXELS.index("await Task.Run("), PIXELS.index("FeatherEdges(pixels,"))
        self.assertIn("token.ThrowIfCancellationRequested();", PIXELS.split("private static void FeatherEdges", 1)[1])

    def test_transitions_retire_colour_and_both_sharp_frames_together(self):
        self.assertIn("PreviousAmbient.Source = Ambient.Source;", SCENE)
        self.assertIn("PreviousSurround.Source = Surround.Source;", SCENE)
        self.assertIn("Surround.Source = frame?.Surround;", SCENE)
        self.assertIn("Fade(PreviousSurround, false);", SCENE)
        self.assertIn("Fade(Surround, true);", SCENE)
        self.assertIn("Ambient.Source = frame?.Ambient;", SCENE)
        self.assertIn("Fade(previous, false);", SCENE)
        self.assertIn("Fade(current, true);", SCENE)
        self.assertIn("Fade(Ambient, true);", SCENE)
        complete = SCENE.split("storyboard.Completed +=", 1)[1].split("storyboard.Begin()", 1)[0]
        self.assertLess(complete.index("_backdropTransition != storyboard"),
                        complete.index("previous.Source = PreviousAmbient.Source = null;"))
        self.assertIn("!_access.HighContrast && _ui.AnimationsEnabled && !PresentationPreferences.ReduceMotion", SCENE)
        self.assertIn("PopupMaterials.Changed += RefreshScenePolicy;", SHELL)
        self.assertIn("PopupMaterials.Changed -= RefreshScenePolicy;", SHELL)
        self.assertIn("if (!_cinemaContrast) _restoreScene?.Invoke();", SCENE)

    def test_extension_does_not_scale_or_obscure_the_sharp_image(self):
        viewport = named(XAML, "BackdropViewport")
        underlay = next(child for child in viewport if child.get("RenderTransformOrigin"))
        self.assertIsNotNone(named(underlay, "SurroundTransform"))
        self.assertIsNotNone(named(underlay, "Surround"))
        for name in ("HomeBackdrop", "Backdrop", "PreviousHomeBackdrop", "PreviousBackdrop"):
            self.assertIn(named(XAML, name), list(viewport))
        root = list(named(XAML, "Root"))
        self.assertLess(root.index(named(XAML, "ReadingField")), root.index(named(XAML, "Scene")))
        self.assertIn("Math.Ceiling(left + readingWidth + 20)", SCENE)
        self.assertIn("new Thickness(photoStart, ChromeShade.Height,", SCENE)
        seam = PIXELS.split("private static void FeatherEdges(", 1)[1].split("private static ImageAmbientSample ExtendEdges(", 1)[0]
        self.assertIn("Math.Min(12, Math.Min(width, height) * .012)", seam)
        self.assertIn("var opacity = .90 + .10 * Math.Min(1,", seam)
        self.assertIn("Math.Ceiling(pixels[i + 3] * opacity)", seam)
        self.assertNotIn("opacity *=", seam)
        self.assertIn("gain *=", seam)

    def test_complete_text_stays_quiet_and_preserves_accessible_names(self):
        overflow = HERO.split("private static void HintOverflow(", 1)[1].split("private static void SetSynopsis", 1)[0]
        self.assertIn("AutomationProperties.SetName(label, fullText)", overflow)
        self.assertIn("if (label.IsTextTrimmed) ToolTipService.SetToolTip(label, fullText);", overflow)
        self.assertIn("else label.ClearValue(ToolTipService.ToolTipProperty)", overflow)
        self.assertIn("label.IsTextTrimmedChanged +=", overflow)
        for source in (HERO, DETAIL):
            self.assertIn("HintOverflow(title, card.Title);", source)
            self.assertIn("HintOverflow(overline, original);", source)
            self.assertNotIn("Hint(title, card.Title);", source)
        self.assertNotIn("ToolTipService.SetToolTip(target,", HERO)
        self.assertNotIn("ToolTipService.SetToolTip(label, info)", HERO)
        self.assertIn("AutomationProperties.SetName(target, target.Text)", HERO)

    def test_both_headings_use_text_measurement_and_real_word_boundaries(self):
        self.assertIn("FitSceneTitle(title, card.Title, text.MaxWidth, _ui.TextScaleFactor);", DETAIL)
        self.assertIn("FitSceneTitle(content.Title, content.OriginalTitle, content.Panel.MaxWidth", HERO)
        self.assertIn("measure.DesiredSize.Width", HERO)
        self.assertIn("StringInfo.ParseCombiningCharacters(text)", HERO)
        self.assertIn("char.IsAsciiLetterOrDigit(previous) && char.IsAsciiLetterOrDigit(next)", HERO)
        self.assertIn("Math.Abs(first - second)", HERO)
        self.assertIn("title.Text = result ?? text;", HERO)


if __name__ == "__main__":
    unittest.main()
