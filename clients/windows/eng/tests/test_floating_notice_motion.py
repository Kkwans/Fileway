"""Toast routing, timing and chrome contracts. Models do not run WinUI."""
from dataclasses import dataclass
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
ROUTING = (APP / "MainPage.Presentation.cs").read_text(encoding="utf-8-sig")
SHOW = ROUTING.split("private bool ShowToast(", 1)[1].split("private void CompactNoticeLayoutUpdated", 1)[0]
DISMISS = (APP / "Controls/FloatingNotice.cs").read_text(encoding="utf-8-sig")
XAML = ET.parse(APP / "MainPage.xaml").getroot()
NS = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"


def fitted(width, height, slot, scale):
    """Inputs are already measured DIPs, not character count or rendered ink."""
    return scale <= 1.15 and width <= min(232, slot) - 84 and height <= 26


def route(severity="success", body=False, action=False, fits=True, layout=True, refined=True):
    routine = severity in {"info", "success"}
    compact = layout and (not refined or routine and not body and not action and fits)
    keep_open = refined and (not routine or body or action)
    return compact, routine and not keep_open if refined else compact or routine


@dataclass
class ToastModel:
    opened: bool = False
    armed: bool = False
    deadline: int = 0
    entrances: int = 0

    def show(self, now, *, timed, compact=False, os_motion=True, reduce_motion=False, contrast=False):
        if compact and not self.opened and os_motion and not reduce_motion and not contrast:
            self.entrances += 1
        self.opened = True
        self.armed = timed
        self.deadline = now + 5000 if timed else 0

    def tick(self, now, interacting=False):
        if not self.opened or not self.armed or now < self.deadline:
            return
        if interacting:
            self.deadline = now + 5000
            return
        self.opened = self.armed = False


class NotificationSourceContract(unittest.TestCase):
    def test_only_short_content_free_routine_notice_uses_title_strip(self):
        self.assertIn("routine && !message && !action && CompactNoticeTitleFits(bar)", SHOW)
        self.assertIn("!string.IsNullOrWhiteSpace(bar.Message)", SHOW)
        self.assertIn("HasNoticeContent(bar.ActionButton) || HasNoticeContent(bar.Content)", SHOW)
        self.assertIn("FrameworkElement { Visibility: Visibility.Collapsed }", SHOW)
        self.assertIn("destination = compact ? _compactNoticeLayer! : FeedbackLayout", SHOW)
        self.assertIn('Resources[refined ? "RefinedCompactNoticeTemplate" : "CompactNoticeTemplate"]', SHOW)
        self.assertIn("else bar.ClearValue(Control.TemplateProperty);", SHOW)
        self.assertIn("if (compact && !refined)", SHOW)
        self.assertLess(SHOW.index("if (compact && !refined)"), SHOW.index("bar.Title = bar.Message"))

    def test_only_three_explicit_primary_bars_opt_in_transfers_elsewhere_keep_defaults(self):
        self.assertIn("ReferenceEquals(bar, Notice) || ReferenceEquals(bar, ReceiptWarning) || ReferenceEquals(bar, LoginNotice)", SHOW)
        self.assertIn("refined && (!routine || message || action)", SHOW)
        self.assertIn("FloatingNotice.ShowRefined(bar, key, repeat, compact, keepOpen)", SHOW)
        self.assertIn("FloatingNotice.Show(bar, key, repeat, compact)", SHOW)
        self.assertIn("Timed => _refinedKeepOpen is { } keepOpen ? !keepOpen && Routine : Compact || Routine", DISMISS)
        self.assertIn("if (_refinedKeepOpen is null)", DISMISS)
        self.assertIn('Compact ? "FwStrokeStrongBrush" : "FwStrokeBrush"', DISMISS)
        self.assertIn("new CornerRadius(Compact ? 12 : 10)", DISMISS)

    def test_title_fit_measures_font_instead_of_counting_language_characters(self):
        self.assertIn("_browserTextSettings.TextScaleFactor > 1.15", SHOW)
        self.assertIn("FontFamily = bar.FontFamily", SHOW)
        self.assertIn("FontSize = 13", SHOW)
        self.assertIn("text.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity))", SHOW)
        self.assertIn("text.DesiredSize.Width <= titleRoom", SHOW)
        self.assertNotIn("bar.Title.Length", SHOW)

    def test_compact_chrome_preserves_native_action_parts_and_improves_close_target(self):
        for key in ("RefinedCompactNoticeTemplate", "CompactNoticeTemplate"):
            with self.subTest(template=key):
                template = next(item for item in XAML.iter(NS + "ControlTemplate") if item.get(X + "Key") == key)
                named = {item.get(X + "Name"): item for item in template.iter() if X + "Name" in item.attrib}
                close = named["CloseButton"]
                for prop in ("Width", "Height", "MinWidth", "MinHeight"):
                    self.assertEqual(close.get(prop), "32")
                self.assertEqual(close.get("Command"), "{TemplateBinding CloseButtonCommand}")
                self.assertEqual(close.get("Style"), "{StaticResource FwIconButtonStyle}")
                self.assertEqual(close.get("ToolTipService.ToolTip"), close.get("AutomationProperties.Name"))
                self.assertEqual(named["Title"].get("FontFamily"), "{TemplateBinding FontFamily}")
                self.assertEqual(named["Title"].get("FontSize"), "13")
                self.assertEqual(named["StandardIconArea"].get("Width"), "16")
                for state in ("CloseButtonVisible", "InfoBarCollapsed", "UserIconVisible", "NoticeContent"):
                    self.assertIn(state, named)
                for part in ("ActionButton", "Content"):
                    binding = "{TemplateBinding " + part + "}"
                    self.assertEqual(any(item.get("Content") == binding for item in template.iter()),
                                     key == "CompactNoticeTemplate")
                if key == "RefinedCompactNoticeTemplate":
                    # Preserve the measured title budget, including both 1 DIP strokes.
                    padding = list(map(int, named["NoticeContent"].get("Padding").split(",")))
                    margin = list(map(int, named["Title"].get("Margin").split(",")))
                    fixed = 2 + int(named["StandardIconArea"].get("Width")) + int(close.get("Width"))
                    self.assertLessEqual(fixed + sum(padding[::2]) + sum(margin[::2]), 84)

    def test_popup_tint_requires_a_connected_active_backdrop(self):
        surface = (APP / "Controls/SurfaceStyles.cs").read_text(encoding="utf-8-sig")
        self.assertIn("_backdrop is not { IsActive: true } || !ReferenceEquals(popup.SystemBackdrop, _backdrop)", surface)
        self.assertIn("presenter && popup is null", surface)
        disconnect = surface.split("private void DisconnectBackdrop()", 1)[1].split("private void Deactivate()", 1)[0]
        self.assertLess(disconnect.index("RestoreOpaqueSurface()"), disconnect.index("_hostPopup.SystemBackdrop = null"))
        materials = (APP / "Controls/PopupMaterials.cs").read_text(encoding="utf-8-sig")
        frost = materials.split("private static FwBlurBrush Frost", 1)[1]
        self.assertIn("FallbackColor = surface.Color", frost)

    def test_motion_is_new_compact_only_and_does_not_touch_position_or_timer(self):
        self.assertIn("var entering = refinedKeepOpen is not null && compact && !_bar.IsOpen;", DISMISS)
        self.assertIn("if (entering) StartEntrance();", DISMISS)
        start = DISMISS.split("private void StartEntrance()", 1)[1].split("private void StopEntrance()", 1)[0]
        for guard in ("PresentationPreferences.ReduceMotion", "AnimationsEnabled", "HighContrast", "IsInteracting"):
            self.assertIn(guard, start)
        self.assertIn('SetTargetProperty(fade, "Opacity")', start)
        self.assertIn('FindDescendant<Grid>(_bar, "NoticeContent")', start)
        self.assertIn("Storyboard.SetTarget(fade, content)", start)
        self.assertNotIn("Storyboard.SetTarget(fade, _bar)", start)
        self.assertIn("FillBehavior = FillBehavior.Stop", start)
        self.assertIn("TimeSpan.FromMilliseconds(150)", start)
        for unrelated in ("Canvas.", "Translation", "RestartTimer(", ".Focus("):
            self.assertNotIn(unrelated, start)

    def test_dismissal_callback_checks_active_monotonic_deadline_and_interaction(self):
        tick = DISMISS.split("private void TimerTick(", 1)[1].split("private bool HasFocus()", 1)[0]
        tick = tick[tick.index("if (!_bar.IsOpen || !_timerArmed"): ]
        self.assertIn("!_timerArmed", tick)
        self.assertLess(tick.index("GetElapsedTime(_dismissalStarted)"), tick.index("_bar.IsOpen = false;"))
        self.assertLess(tick.index("IsInteracting"), tick.index("_bar.IsOpen = false;"))
        self.assertIn("_timerArmed = false;", DISMISS)
        self.assertIn("_entrance == entrance", DISMISS)


class InertLayoutAndTimerModel(unittest.TestCase):
    def test_routine_no_message_fallback_to_timed_inline_for_long_titles(self):
        self.assertEqual(route(), (True, True))
        self.assertEqual(route(fits=False), (False, True))
        self.assertEqual(route(layout=False), (False, True))

    def test_expanded_warning_body_and_key_action_never_expire(self):
        for kwargs in ({"severity": "warning"}, {"severity": "error"}, {"body": True},
                       {"action": True}, {"action": True, "body": True}):
            self.assertEqual(route(**kwargs), (False, False))
        # Existing long warning and actionable success queues are deliberately
        # unchanged, including their prior compact timing.
        self.assertEqual(route(severity="warning", body=True, action=True, refined=False), (True, True))
        self.assertEqual(route(action=True, refined=False), (True, True))
        self.assertEqual(route(severity="warning", layout=False, refined=False), (False, False))

    def test_measured_not_east_asian_character_count_and_size_boundary(self):
        for width in (118, 137, 148):  # Illustrative measurements, not native text evidence.
            self.assertTrue(fitted(width, 20, 232, 1.0))
        self.assertFalse(fitted(148.01, 20, 232, 1.0))
        self.assertFalse(fitted(130, 20, 211, 1.0))
        self.assertFalse(fitted(52, 20, 232, 1.151))
        self.assertFalse(fitted(52, 26.1, 232, 1.0))

    def test_updates_do_not_reanimate_and_old_ticks_cannot_close_new(self):
        toast = ToastModel()
        toast.show(0, timed=True, compact=True)
        toast.show(4900, timed=True, compact=True)
        toast.tick(5000)
        self.assertTrue(toast.opened)
        self.assertEqual(toast.entrances, 1)
        toast.tick(9900)
        self.assertFalse(toast.opened)

    def test_retained_notice_and_hover_remain_visible(self):
        toast = ToastModel()
        toast.show(0, timed=True)
        toast.tick(5000, interacting=True)
        self.assertTrue(toast.opened)
        toast.show(5200, timed=False)
        toast.tick(60000)
        self.assertTrue(toast.opened)

    def test_motion_suppression_keeps_notice_visible(self):
        for option in ({"os_motion": False}, {"reduce_motion": True}, {"contrast": True}):
            toast = ToastModel()
            toast.show(0, timed=True, compact=True, **option)
            self.assertTrue(toast.opened)
            self.assertEqual(toast.entrances, 0)


if __name__ == "__main__":
    unittest.main()
