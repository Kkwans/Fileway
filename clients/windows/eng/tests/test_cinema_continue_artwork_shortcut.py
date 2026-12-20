"""Static WinUI contracts for shared cinema cards, scrolling and paging."""
from pathlib import Path
import unittest


BASE = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
SOURCE = (BASE / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")
TILE = SOURCE.split("private FrameworkElement Tile(", 1)[1].split("private static void BindHomeRailShortcut(", 1)[0]
RAILS = (BASE / "CinemaWindow.Rails.cs").read_text(encoding="utf-8")
CREDITS = (BASE / "CinemaWindow.Detail.cs").read_text(encoding="utf-8").split(
    "private void BuildDetailCredits(", 1)[1].split("private async Task PlayCardAsync(", 1)[0]


class ContinueArtworkShortcutContract(unittest.TestCase):
    def test_only_play_target_has_a_hint_and_never_overlays_artwork(self):
        self.assertNotIn("Hint(button,", TILE)
        self.assertNotIn("ToolTipService.SetToolTip(", TILE)
        self.assertNotIn("HintTruncatedText(", TILE)
        self.assertNotIn("HintOverflow(", TILE)
        self.assertEqual(TILE.count("Hint("), 1)
        self.assertIn("AutomationProperties.SetName(button, detailsName);", TILE)
        self.assertIn("MinHeight = hasShortcut ? 36 : 0", TILE)
        self.assertIn("hasShortcut ? 36 : 1", TILE)
        self.assertIn("Width = 32, Height = 32", TILE)
        self.assertIn("HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom", TILE)
        self.assertNotIn("play.RenderTransform", TILE)
        self.assertNotIn("BindContinueArtworkShortcut", SOURCE)
        self.assertNotIn("visual.Children.Add(play)", TILE)
        self.assertIn("Hint(play,", TILE)

    def test_native_actions_stay_direct_siblings(self):
        self.assertLess(TILE.index("region.Children.Add(button);"), TILE.index("region.Children.Add(play);"))
        self.assertIn("else button.Click += (_, _) => Go(new(Card: card));", TILE)
        self.assertIn("play.Click += (_, _) => _ = PlayCardAsync(card, token);", TILE)
        self.assertIn("Grid wrapper => wrapper.Children.OfType<Button>().FirstOrDefault()", RAILS)
        self.assertIn("visual.Children.Add(fill);", TILE)
        self.assertIn("visual.Children.Add(progress);", TILE)

    def test_shared_rail_leaves_ordinary_wheel_unhandled_and_keeps_native_touch(self):
        self.assertIn("AttachCinemaRail(section, view, title, strip,", SOURCE)
        self.assertIn("AttachCinemaRail(cast, heading, heading.Text, people,", CREDITS)
        self.assertNotIn("HorizontalScrollMode = ScrollMode.Enabled", SOURCE + CREDITS)
        self.assertIn("HorizontalScrollBarVisibility = ScrollingScrollBarVisibility.Hidden", RAILS)
        self.assertIn("IgnoredInputKinds = ScrollingInputKinds.MouseWheel | ScrollingInputKinds.Keyboard", RAILS)
        wheel = RAILS.split("section.PointerWheelChanged +=", 1)[1].split("strip.KeyDown +=", 1)[0]
        ordinary = wheel.split("!pointer.IsHorizontalMouseWheel && (args.KeyModifiers & VirtualKeyModifiers.Shift) == 0)", 1)[1].split("int delta", 1)[0]
        self.assertIn("wheel = 0;", ordinary)
        self.assertIn("return;", ordinary)
        self.assertLess(wheel.index("int delta"), wheel.index("args.Handled = true;"))
        self.assertIn("pointer.IsHorizontalMouseWheel ? pointer.MouseWheelDelta : -pointer.MouseWheelDelta", wheel)
        self.assertNotIn("Scroll.ChangeView", wheel)

    def test_partial_wheel_ticks_expire_with_the_gesture(self):
        for event in ["PointerExited", "PointerCanceled", "Unloaded"]:
            self.assertIn(f"section.{event} += (_, _) => SetPointerInside(false);", RAILS)
        self.assertIn("if (!inside) wheel = 0;", RAILS)
        self.assertIn("now - lastWheelTick > 300", RAILS)
        self.assertIn("horizontalWheel != pointer.IsHorizontalMouseWheel", RAILS)
        self.assertIn("Math.Sign(wheel) != Math.Sign(delta)", RAILS)
        self.assertIn("wheel %= 120;", RAILS)

    def test_paging_controls_are_local_to_the_active_rail(self):
        self.assertIn("Opacity = 0, IsHitTestVisible = false", RAILS)
        self.assertIn("section.PointerEntered += (_, _) => SetPointerInside(true);", RAILS)
        self.assertIn("section.GotFocus += (_, _) => RefreshArrowVisibility();", RAILS)
        self.assertIn("section.LostFocus += (_, _) => RefreshArrowVisibility();", RAILS)
        self.assertIn("FocusState: FocusState.Keyboard", RAILS)
        self.assertIn("IsKeyboardInside(section)", RAILS)
        self.assertIn("last > 0 && (pointerInside || keyboard)", RAILS)
        self.assertIn("controls.Opacity = show ? 1 : 0;", RAILS)
        self.assertIn("controls.IsHitTestVisible = show;", RAILS)
        self.assertIn("controls.Visibility = last == 0 ? Visibility.Collapsed : Visibility.Visible;", RAILS)

    def test_whole_card_offsets_include_keyboard_resize_and_last_page(self):
        self.assertIn("Edge(i + 1) - Edge(i) - gap", RAILS)
        self.assertIn("last = Math.Max(0, items.Length - slots)", RAILS)
        self.assertIn("Math.Clamp(First() + amount, 0, last)", RAILS)
        self.assertIn("new ScrollSnapPoint(Edge(i), ScrollSnapPointsAlignment.Near)", RAILS)
        self.assertIn("args.SnapPointsMode = ScrollingSnapPointsMode.Default", RAILS)
        self.assertIn("Math.Clamp(anchor, focused - slots + 1, focused)", RAILS)
        self.assertIn("viewer.ExtentChanged +=", RAILS)
        self.assertIn("button.Focus(FocusState.Keyboard)", RAILS)
        self.assertIn("args.Direction != FocusNavigationDirection.Next", RAILS)
        self.assertIn("int i = first; i < Math.Min(items.Length, first + slots)", RAILS)
        self.assertIn("args.TrySetNewFocusedElement(button)", RAILS)
        self.assertIn("args.CorrelationId != operation", RAILS)

    def test_images_keep_aspect_and_missing_artwork_retains_a_fallback(self):
        for part in [TILE, CREDITS]:
            self.assertIn("Stretch = Stretch.Uniform }", part)
            self.assertNotIn("UniformToFill", part)
            self.assertIn("image.ImageOpened +=", part)
        self.assertIn("StringInfo.GetNextTextElement", CREDITS)
        self.assertIn("HintTruncatedText(role)", CREDITS)

    def test_preview_does_not_discard_distinct_observations_for_the_same_item(self):
        rail = SOURCE.split("private StackPanel RailSection(", 1)[1].split("private async Task ShowCatalogAsync(", 1)[0]
        self.assertIn("foreach (var card in cards.Take(12))", rail)
        self.assertNotIn("Distinct", rail)


if __name__ == "__main__":
    unittest.main()
