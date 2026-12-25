"""Windows cinema drawing contracts. These checks do not launch the app or invent artwork."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
SCENE = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
PIXELS = (VIEWS / "CinemaWindow.Artwork.cs").read_text(encoding="utf-8-sig")
PALETTE = (VIEWS / "CinemaWindow.DetailPalette.cs").read_text(encoding="utf-8-sig")
HERO = (VIEWS / "CinemaWindow.Hero.cs").read_text(encoding="utf-8-sig")
DETAIL = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
SHELL = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
XAML = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
NAME = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"


def named(root, name):
    return next(node for node in root.iter() if node.get(NAME) == name)


class CinemaSceneContract(unittest.TestCase):
    def test_home_and_detail_extend_behind_both_navigation_and_caption(self):
        root = list(named(XAML, "Root"))
        scene = named(XAML, "Scene")
        self.assertIn(scene, root)
        self.assertLess(root.index(scene), root.index(named(XAML, "CaptionContent")))
        shell = next(block for block in root if named(XAML, "NavigationSurface") in list(block))
        self.assertLess(root.index(scene), root.index(shell))
        self.assertIsNone(scene.get("Margin"))
        self.assertIsNone(scene.get("Width"))
        self.assertEqual(scene.get("IsHitTestVisible"), "False")
        viewport = named(scene, "BackdropViewport")
        self.assertIsNone(viewport.get("Margin"))
        self.assertNotIn("BackdropViewport.Margin", SCENE)
        self.assertNotIn("BackdropViewport.Height", SCENE)
        for name in ("HomeBackdrop", "PreviousHomeBackdrop", "Backdrop", "PreviousBackdrop"):
            image = named(scene, name)
            self.assertEqual(image.get("Stretch"), "UniformToFill")
            self.assertIsNone(image.get("Margin"))
        self.assertIn("FrameBackdrop(PreviousHomeBackdrop, PreviousHomeFrame, PreviousHomeCrop, width, height)", SCENE)
        self.assertIn("FrameBackdrop(HomeBackdrop, HomeFrame, HomeCrop, width, height)", SCENE)
        self.assertIn("image.Source is BitmapSource { PixelWidth: > 0, PixelHeight: > 0 }", SCENE)
        self.assertNotIn("Surround", SCENE + PIXELS)
        self.assertNotIn("FeatherEdges", PIXELS)
        self.assertNotIn("ExtendEdges", PIXELS)
        self.assertNotIn("scene.MinHeight", DETAIL)

    def test_same_bounded_still_supplies_both_samples_without_player_access(self):
        self.assertEqual(SCENE.count("_service.OpenArtworkAsync("), 1)
        decode = SCENE.split("private async Task<DecodedArtwork?> DecodeArtworkAsync(", 1)[1]
        self.assertLess(decode.index("artwork.Scope != _scope"), decode.index("_service.OpenArtworkAsync("))
        self.assertNotIn("_service", PIXELS)
        self.assertNotIn("_player", PIXELS)
        self.assertIn("ReadAmbientAsync(decoder, token)", PIXELS)
        self.assertIn("await decoder.GetPixelDataAsync(", PIXELS)
        self.assertIn("Math.Max(decoder.PixelWidth, decoder.PixelHeight)", PIXELS)
        self.assertIn("decoder.PixelHeight * scale", PIXELS)
        self.assertIn("decoder.PixelWidth * scale", PIXELS)
        self.assertIn("ExifOrientationMode.RespectExifOrientation", PIXELS)
        self.assertIn("BitmapAlphaMode.Premultiplied", PIXELS)
        self.assertIn("sample.CreateBackdropAsync(dark: true)", PIXELS)
        self.assertIn("RequiredVeil(sample), sample)", PIXELS)
        self.assertLess(PIXELS.index("await decoder.GetPixelDataAsync("), PIXELS.rindex("token.ThrowIfCancellationRequested();"))
        self.assertIn("if (detail) ApplyDetailPalette(frame?.Sample);", SCENE)
        self.assertIn("ApplyDetailPalette(null);", SCENE)

    def test_detail_palette_uses_the_existing_sample_and_protects_neutral_art(self):
        self.assertNotIn("_service", PALETTE)
        self.assertNotIn("BitmapDecoder", PALETTE)
        self.assertIn("Color.FromArgb(255, gray, gray, gray)", PALETTE)
        self.assertIn("hue.Coverage > area *", PALETTE)
        self.assertIn("DetailCanvas(hero, .36)", PALETTE)
        self.assertIn("tone.HasValue ? DetailCanvas(hero, .64) : reading", PALETTE)
        self.assertIn("contrast ? _ui.UIElementColor(UIElementType.Window) : canvas", PALETTE)
        self.assertIn("MotionEnabled ? new Storyboard() : null", PALETTE)

    def test_scroll_fades_the_finished_scene_without_exposing_the_photo_edge(self):
        scene = named(XAML, "Scene")
        self.assertIs(list(scene)[-1], named(scene, "SceneFade"))
        self.assertEqual(scene.get("SizeChanged"), "SceneResized")
        self.assertNotIn("Scene.Opacity", SHELL)
        self.assertIn("SceneFade.Opacity = Math.Clamp(SceneOffset", SHELL)
        self.assertIn("Root.Background = SceneFade.Fill = brush;", PALETTE)
        self.assertIn("if (_detailScene) UpdateDetailShelf();", SHELL)
        self.assertIn("Scene.Height * DetailShelfStart", DETAIL)
        update = PALETTE.split("private void UpdateDetailShelf()", 1)[1].split("private void ApplyDetailPalette", 1)[0]
        self.assertIn("SceneOffset / Math.Max(1, Scene.Height)", update)
        self.assertIn("shelf.StartPoint", update)
        self.assertIn("shelf.EndPoint", update)
        self.assertNotIn("new LinearGradientBrush", update)

    def test_detail_shelf_settles_before_body_text(self):
        shelf = named(XAML, "DetailShelfShade")
        stops = [(float(stop.get("Offset")), int(stop.get("Color")[1:3], 16))
                 for stop in shelf.iter() if stop.tag.endswith("}GradientStop")]
        self.assertTrue(all(x < y and a <= b for (x, a), (y, b) in zip(stops, stops[1:])))
        self.assertIn((.44, 0), stops)
        self.assertTrue(any(x <= .78 and a >= 235 for x, a in stops))
        self.assertTrue(any(x <= .87 and a == 255 for x, a in stops))

    def test_animated_bright_frames_keep_reading_and_focus_protection(self):
        for route in ("Home", "Detail"):
            for shade in ("ReadingShade", "BrightReadingShade", "ChromeShade", "ShelfShade"):
                self.assertIsNotNone(named(XAML, route + shade))
            shelf = named(XAML, route + "ShelfShade")
            stops = [node for node in shelf.iter() if node.tag.endswith("}GradientStop")]
            self.assertTrue(all(stop.get("Color").startswith("#FF") for stop in stops[-2:]))
        self.assertIn("Math.Max(_homeBackdropContrast, required)", SCENE)
        self.assertIn("DetailBrightReadingShade.Opacity = detail ? required : 0", SCENE)
        self.assertIn("previous.Source = current.Source;", SCENE)
        self.assertIn("Ambient.Source = frame?.Ambient;", SCENE)
        complete = SCENE.split("storyboard.Completed +=", 1)[1].split("storyboard.Begin()", 1)[0]
        self.assertLess(complete.index("_backdropTransition != storyboard"), complete.index("previous.Source = null;"))
        self.assertIn("if (immersive) HomeBrightReadingShade.Opacity = _homeBackdropContrast;", complete)
        self.assertIn("!_access.HighContrast && _ui.AnimationsEnabled && !PresentationPreferences.ReduceMotion", SCENE)
        self.assertIn("PopupMaterials.Changed += RefreshScenePolicy;", SHELL)
        self.assertIn("PopupMaterials.Changed -= RefreshScenePolicy;", SHELL)
        self.assertIn("if (!_cinemaContrast) _restoreScene?.Invoke();", SCENE)

    def test_sidebar_has_no_divider_or_one_sided_selection_accent(self):
        surface = named(XAML, "NavigationSurface")
        self.assertIsNone(surface.get("BorderBrush"))
        self.assertIsNone(surface.get("BorderThickness"))
        self.assertIn("NavigationSurface.Background = immersive || detail || highContrast ? CinemaTransparent : CinemaNavSurface;", SCENE)
        self.assertIn("CinemaNavSelectedSurface = new(Color.FromArgb(59, 125, 148, 174))", SCENE)
        self.assertIn("CinemaNavSelectedStroke = new(Color.FromArgb(45, 153, 177, 201))", SCENE)
        self.assertIn("button.BorderThickness = selected ? new Thickness(contrast ? 2 : 1) : new Thickness(0);", SHELL)
        self.assertIn('AutomationProperties.SetItemStatus(button, selected ? "当前位置" : "");', SHELL)

    def test_ctrl_k_stays_authorized_without_a_root_wide_tooltip(self):
        shortcut = SHELL.split("var searchKey = new KeyboardAccelerator", 1)[1].split("_chrome.ExitRequested", 1)[0]
        self.assertIn("VirtualKey.K, Modifiers = VirtualKeyModifiers.Control", shortcut)
        self.assertLess(shortcut.index("if (!SearchIsAuthorized) return;"), shortcut.index("Search.Focus(FocusState.Keyboard);"))
        self.assertLess(shortcut.index("Root.KeyboardAcceleratorPlacementMode = KeyboardAcceleratorPlacementMode.Hidden;"),
                        shortcut.index("Root.KeyboardAccelerators.Add(searchKey);"))
        hint = named(XAML, "SearchKey")
        self.assertEqual(hint.get("IsHitTestVisible"), "False")
        self.assertEqual([node.get("Text") for node in hint if node.get("Text")], ["Ctrl K"])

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
