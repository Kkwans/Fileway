"""Loading indicator geometry and source contracts, not WinUI runtime evidence."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

CONTROLS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Controls"
UI = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"
CASES = [
    ("Recent/RecentAccessControl.xaml", "RecentRefreshButton", "RecentLoadingRing", "正在读取最近访问"),
    ("Transfers/TransferCenterControl.xaml", "RefreshButton", "HistoryLoadingRing", "正在加载传输记录"),
]


def shape(relative, refresh_name, ring_name):
    root = ET.parse(CONTROLS / relative).getroot()
    nodes = {v.get(X + "Name"): v for v in root.iter() if X + "Name" in v.attrib}
    refresh, ring = nodes[refresh_name], nodes[ring_name]
    parent = {child: owner for owner in root.iter() for child in owner}
    return refresh, ring, parent[refresh], parent[ring]


class FixedRefreshSlotContract(unittest.TestCase):
    def test_original_button_and_indicator_share_single_fixed_nonmoving_grid(self):
        for relative, refresh_name, ring_name, _ in CASES:
            with self.subTest(relative=relative):
                refresh, ring, host, ring_host = shape(relative, refresh_name, ring_name)
                self.assertIs(host, ring_host)
                self.assertEqual(host.tag, UI + "Grid")
                self.assertEqual([child.tag for child in host], [UI + "Button", UI + "ProgressRing"])
                for prop in ("Width", "Height"):
                    self.assertEqual(host.get(prop), "36")
                    self.assertEqual(refresh.get(prop), "36")
                    self.assertEqual(ring.get(prop), "16")
                self.assertEqual(refresh.get("Click"), "Refresh_Click")
                self.assertEqual(refresh.get("Style"), "{StaticResource FwIconButtonStyle}")

    def test_busy_visual_replaces_glyph_but_does_not_own_click_or_tab(self):
        for relative, refresh_name, ring_name, reading_name in CASES:
            with self.subTest(relative=relative):
                refresh, ring, host, _ = shape(relative, refresh_name, ring_name)
                for prop in ("HorizontalAlignment", "VerticalAlignment"):
                    self.assertEqual(ring.get(prop), "Center")
                self.assertEqual(ring.get("IsHitTestVisible"), "False")
                self.assertEqual(ring.get("IsTabStop"), "False")
                self.assertEqual(ring.get("IsActive"), "False")
                self.assertEqual(ring.get("Visibility"), "Collapsed")
                self.assertEqual(ring.get("AutomationProperties.Name"), reading_name)
                for prop in ("Opacity", "Foreground", "Background", "Template"):
                    self.assertIsNone(ring.get(prop))
                glyph, = list(refresh)
                self.assertEqual(glyph.get("IconName"), "arrows-clockwise")
                glyph_name = "RecentRefreshGlyph" if relative.startswith("Recent/") else "HistoryRefreshGlyph"
                self.assertEqual(glyph.get(X + "Name"), glyph_name)
                self.assertIsNone(glyph.get("Visibility"))

    def test_existing_load_state_still_sets_native_active_visibility_and_refresh_gates(self):
        recent = (CONTROLS / "Recent/RecentAccessControl.xaml.cs").read_text(encoding="utf-8-sig")
        transfer = (CONTROLS / "Transfers/TransferCenterControl.xaml.cs").read_text(encoding="utf-8-sig")
        self.assertIn("_controller.IsLoading || _controller.IsOpening", recent)
        self.assertIn("RecentRefreshButton.IsEnabled = !RecentLoadingRing.IsActive;", recent)
        self.assertIn("RecentLoadingRing.Visibility = RecentLoadingRing.IsActive ? Visibility.Visible : Visibility.Collapsed;", recent)
        self.assertIn("RecentRefreshGlyph.Visibility = RecentLoadingRing.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;", recent)
        self.assertIn("RecentEmptyState.Title = _controller.IsLoading ?", recent)
        self.assertIn("HistoryLoadingRing.IsActive = loading;", transfer)
        self.assertIn("RefreshButton.IsEnabled = !loading;", transfer)
        self.assertIn("HistoryLoadingRing.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;", transfer)
        self.assertIn("HistoryRefreshGlyph.Visibility = HistoryLoadingRing.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;", transfer)
        self.assertIn('EmptyState.Title = loading ? "正在读取记录"', transfer)
        self.assertIn('EmptyState.Description = loading ? ""', transfer)
        self.assertIn('重试只读取记录，不会重新提交任务。', transfer)


if __name__ == "__main__":
    unittest.main()
