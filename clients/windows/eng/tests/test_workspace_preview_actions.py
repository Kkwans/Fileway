"""Source contracts for the workspace preview only; not native WinUI focus evidence."""
from pathlib import Path
import unittest

APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"


class WorkspacePreviewActionTests(unittest.TestCase):
    def setUp(self):
        self.preview = (APP / "MainPage.FilePreview.cs").read_text(encoding="utf-8")
        self.logic = self.preview.split("private static WorkspacePreviewOpenState GetWorkspacePreviewOpenState", 1)[1].split(
            "private async void WorkspacePreviewLoad_Click", 1
        )[0]

    def test_folders_do_not_require_download_and_unknown_is_not_denied(self):
        folder = self.logic.index("selection.Row.File.IsDirectory")
        unknown = self.logic.index("selection.Category is null")
        download = self.logic.index("selection.CanDownload")
        self.assertLess(folder, unknown)
        self.assertLess(unknown, download)
        self.assertIn("if (selection.Row.File.IsDirectory) return WorkspacePreviewOpenState.Available;", self.logic)
        self.assertIn("if (selection.Category is null) return WorkspacePreviewOpenState.Unsupported;", self.logic)

    def test_render_and_click_share_policy_without_cached_selection(self):
        self.assertIn("GetWorkspacePreviewOpenState(selection);", self.preview)
        self.assertIn("WorkspacePreviewActions.Visibility = canOpen ? Visibility.Visible : Visibility.Collapsed;", self.preview)
        self.assertIn("WorkspacePreviewPanel.Visibility == Visibility.Visible", self.logic)
        self.assertIn("GetWorkspacePreviewOpenState(CurrentWorkspacePreviewSelection()) == WorkspacePreviewOpenState.Available", self.logic)
        self.assertEqual(self.logic.count("await OpenSelectedAsync();"), 1)

    def test_focus_and_thumbnail_rules_do_not_add_actions_or_live_regions(self):
        self.assertIn("!canOpen && IsWithinPreviewControl(focus, WorkspacePreviewOpen)", self.preview)
        self.assertEqual(self.preview.count("WorkspacePreviewClose.Focus(FocusState.Keyboard);"), 1)
        self.assertIn("Category: OpenWithCategory.Image, CanDownload: true, Service: not null", self.preview)
        self.assertEqual(self.preview.count("AutomationEvents.LiveRegionChanged"), 1)

    def test_permission_and_unsupported_reasons_are_distinct_and_translated(self):
        self.assertIn('DownloadRestricted => BrowserText(isImage', self.preview)
        self.assertIn('Unsupported => BrowserText("此文件类型暂不支持打开，仅显示文件信息。")', self.preview)
        localized = (APP / "Localization.cs").read_text(encoding="utf-8")
        for phrase in ("没有下载权限，仅显示文件信息。", "此文件类型暂不支持打开，仅显示文件信息。"):
            self.assertIn(f'["{phrase}"] = "', localized)


if __name__ == "__main__":
    unittest.main()
