"""Source geometry and scope guards; native focus and sizing still need testing."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"


class BrowserSidebarPreviewLayoutTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.shell = (APP / "MainPage.BrowserShell.cs").read_text(encoding="utf8")
        cls.preview = (APP / "MainPage.FilePreview.cs").read_text(encoding="utf8")
        cls.main = (APP / "MainPage.xaml.cs").read_text(encoding="utf8")
        cls.caption = (APP / "MainPage.WorkspaceStyle.cs").read_text(encoding="utf8")
        cls.tree = ET.parse(APP / "MainPage.xaml")
        cls.update = cls.shell.split("private void UpdateSidebarLayout(", 1)[1].split("private void Pane_Click", 1)[0]

    def named(self, name):
        return next(n for n in self.tree.iter() if n.get("{http://schemas.microsoft.com/winfx/2006/xaml}Name") == name)

    def test_dock_projects_same_space_and_sidebar_preference(self):
        xname = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"
        workspace = next(n for n in self.tree.iter() if n.get(xname) == "Workspace")
        self.assertEqual(workspace.get("Padding"), "16,0,16,0")
        projection = self.shell.split("private double ProjectedDockedContentWidth(", 1)[1].split("private void UpdateSidebarLayout(", 1)[0]
        self.assertIn("Workspace.Padding.Left - Workspace.Padding.Right", projection)
        self.assertIn("SidebarWidthFor(shellWidth, _sidebarCollapsed)", projection)
        self.assertIn("ProjectedDockedContentWidth(widthAvailable)", self.update)
        self.assertIn("SidebarWidthFor(widthAvailable, rail)", self.update)
        self.assertIn("UpdateSidebarLayout(args.NewSize.Width)", self.shell)
        self.assertNotIn("SaveSidebarCollapsed", self.update)

    def test_dock_guard_is_limited_to_active_preview_from_overlay(self):
        self.assertIn("wasOverlay && (modal || preservePreview", self.shell)
        self.assertIn("projectedContentWidth < WorkspacePreviewMinWidth", self.shell)
        self.assertIn("_currentPane == MainPane.Browser && _workspacePreviewRequested", self.update)
        self.assertIn("WorkspacePreviewPanel.Visibility == Visibility.Visible", self.update)
        self.assertNotRegex(self.update, r"\bFocus\(")
        self.assertIn("ShouldOverlaySidebar(widthAvailable, _sidebarOverlay, preservePreview", self.update)

    def test_drawer_uses_existing_details_without_taking_list_width(self):
        panel = self.named("WorkspacePreviewPanel")
        self.assertEqual(panel.get("Grid.ColumnSpan"), "2")
        self.assertEqual(panel.get("HorizontalAlignment"), "Right")
        for name in ("WorkspacePreviewDetails", "WorkspacePreviewCalculate", "WorkspacePreviewScroll"):
            self.assertIn(self.named(name), list(panel.iter()))
        self.assertEqual(self.named("WorkspacePreviewDismiss").get("Click"), "WorkspacePreviewClose_Click")
        self.assertNotIn("WorkspacePreviewToggle.Visibility =", self.preview)
        self.assertIn("var reserved = IsWorkspacePreviewOverlay ? 0 : width;", self.preview)
        self.assertIn("_workspacePreviewRequested && !WorkspacePreviewFits", self.preview)
        self.assertIn("!IsWorkspacePreviewOverlay", self.update)
        self.assertIn("SidebarColumn.Width.Value - Workspace.Padding.Left - Workspace.Padding.Right", self.preview)

    def test_drawer_focus_and_shortcuts_do_not_operate_on_covered_files(self):
        self.assertIn("WorkspacePreviewPanel.TabFocusNavigation = overlay ? KeyboardNavigationMode.Cycle", self.preview)
        self.assertIn("WorkspacePreviewClose.Focus(state)", self.preview)
        self.assertIn("WorkspacePreviewToggle.IsEnabled && WorkspacePreviewToggle.Focus", self.preview)
        self.assertEqual(self.named("FilesArea").get("PreviewKeyDown"), "FilesArea_PreviewKeyDown")
        self.assertEqual(self.named("WorkspacePreviewPanel").get("KeyDown"), "WorkspacePreview_KeyDown")
        self.assertIn("e.Key != VirtualKey.Escape || SidebarHasTransientSurface()", self.preview)
        self.assertIn("PreviewOutside_PointerPressed", self.shell)
        for file in ("Clipboard", "RemoteTools", "Workspace", "AppMenus"):
            self.assertIn("IsWorkspacePreviewOverlay", (APP / f"MainPage.{file}.cs").read_text(encoding="utf8"))
        close = self.preview.split("private void CloseWorkspacePreview()", 1)[1].split("private enum", 1)[0]
        self.assertLess(close.index("_workspacePreviewOverlay = null;"), close.index("UpdateWorkspacePreview();"))
        self.assertLess(close.index("_workspacePreviewRequested = false;"), close.index("UpdateWorkspacePreview();"))

    def test_drag_and_keyboard_share_a_bounded_layout_only_resize(self):
        thumb = self.named("WorkspacePreviewResize")
        self.assertEqual(thumb.get("DragDelta"), "WorkspacePreviewResize_DragDelta")
        self.assertEqual(thumb.get("KeyDown"), "WorkspacePreviewResize_KeyDown")
        for contract in ("_workspacePreviewWidth = 360", "PreviewWidthMinimum = 300", "PreviewWidthMaximum = 420"):
            self.assertIn(contract, self.preview)
        size = self.preview.split("private void SizeWorkspacePreview(", 1)[1].split("private void RestoreWorkspacePreviewFocus", 1)[0]
        self.assertIn("Math.Clamp(width, PreviewWidthMinimum, PreviewWidthMaximum)", size)
        self.assertIn("_workspacePreviewWidth - args.HorizontalChange", size)
        self.assertIn("VirtualKey.Left => _workspacePreviewWidth + 8", size)
        self.assertIn("LayoutWorkspacePreviewDetails(scale, target.IsDirectory)", size)
        self.assertIn("WorkspaceDetailsWidth(BrowserBody.ActualWidth)", size)
        self.assertIn("WorkspaceDetailsWidth(content) - captionButtons", self.caption)
        self.assertNotIn("BrowserCommands.ActualWidth", self.caption)
        for forbidden in ("UpdateFileDetailsContext(", "StopWorkspacePreview(", "UpdateWorkspacePreview(", "LoadAsync(", "ApplyFilter("):
            self.assertNotIn(forbidden, size)

    def test_compact_list_keeps_one_scaled_line_and_its_own_column_budget(self):
        template = next(n for n in self.tree.iter() if n.get("{http://schemas.microsoft.com/winfx/2006/xaml}Key") == "BrowserCompactListTemplate")
        self.assertFalse(any(n.tag.endswith("}StackPanel") for n in template.iter()))
        fields = {n.get("Text"): n for n in template.iter() if n.tag.endswith("}TextBlock")}
        self.assertEqual(fields["{x:Bind Name}"].get("ToolTipService.ToolTip"), "{x:Bind Name}")
        for text in ("{x:Bind TypeLabel, Mode=OneWay}", "{x:Bind Modified}", "{x:Bind Size}", "{x:Bind CompactSummary, Mode=OneWay}"):
            self.assertIn("BrowserCompactColumns", fields[text].get("Visibility"))
        self.assertIn("BrowserViewMode.CompactList => (36d, 22d)", self.main)
        self.assertIn('Resources["BrowserCompactColumns"]).Update(panel.ItemWidth, textScale)', self.main)
        self.assertIn("Math.Ceiling((textScale - 1) * textHeight)", self.main)

    def test_layout_does_not_keep_unauthorized_or_incomplete_preview(self):
        visible = self.preview.index("var visible = ready && (fits && _workspacePreviewRequested || overlay);")
        self.assertIn("!ready || fits || LoadingRing.IsActive", self.preview[:visible])
        self.assertIn("_workspacePreviewOverlay != (session.Id, _navigationRevision, _generation)", self.preview[:visible])
        stopped = self.preview.index("StopWorkspacePreview();", visible)
        released = self.preview.index("UpdateSidebarLayout();", stopped)
        self.assertLess(visible, stopped)
        self.assertIn("wasVisible && _sidebarOverlay && !IsSidebarModal", self.preview[stopped:released])
        self.assertIn("private bool WorkspacePreviewFits => CanFitWorkspacePreview", self.preview)
        self.assertIn("CurrentWorkspacePreviewSelection() == selection", self.preview)


if __name__ == "__main__":
    unittest.main()
