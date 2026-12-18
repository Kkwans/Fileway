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
        cls.tree = ET.parse(APP / "MainPage.xaml")
        cls.update = cls.shell.split("private void UpdateSidebarLayout(", 1)[1].split("private void Pane_Click", 1)[0]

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

    def test_close_does_not_focus_a_toggle_hidden_by_new_docking(self):
        close = self.preview.split("private void CloseWorkspacePreview()", 1)[1].split("// Image content", 1)[0]
        self.assertLess(close.index("var wasOverlay = _sidebarOverlay;"), close.index("UpdateWorkspacePreview();"))
        self.assertLess(close.index("UpdateWorkspacePreview();"), close.index("wasOverlay && !_sidebarOverlay"))
        self.assertIn("ProjectedDockedContentWidth(Shell.ActualWidth) < WorkspacePreviewMinWidth", close)
        self.assertIn("if (!toggleWillCollapse && WorkspacePreviewToggle is { Visibility: Visibility.Visible, IsEnabled: true })", close)
        self.assertEqual(close.count("WorkspacePreviewToggle.Focus(FocusState.Keyboard)"), 1)

    def test_layout_does_not_keep_unauthorized_or_incomplete_preview(self):
        visible = self.preview.index("var visible = ready && fits && _workspacePreviewRequested;")
        stopped = self.preview.index("StopWorkspacePreview();", visible)
        released = self.preview.index("UpdateSidebarLayout();", stopped)
        self.assertLess(visible, stopped)
        self.assertIn("wasVisible && _sidebarOverlay && !IsSidebarModal", self.preview[stopped:released])
        self.assertIn("private bool WorkspacePreviewFits => CanFitWorkspacePreview", self.preview)
        self.assertIn("CurrentWorkspacePreviewSelection() == selection", self.preview)


if __name__ == "__main__":
    unittest.main()
