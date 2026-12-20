"""Source contracts for the workspace preview only; not native WinUI focus evidence."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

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

    def test_focus_follows_the_entire_hidden_action_group_without_extra_live_regions(self):
        page = ET.parse(APP / "MainPage.xaml")
        name = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"
        actions = next(n for n in page.iter() if n.get(name) == "WorkspacePreviewActions")
        controls = {n.get(name) for n in actions.iter() if n.tag.endswith("}Button")}
        self.assertEqual(controls, {"WorkspacePreviewOpen", "WorkspacePreviewFavorite", "WorkspacePreviewDetails"})
        self.assertIn("!canOpen && IsWithinPreviewControl(focus, WorkspacePreviewActions)", self.preview)
        self.assertIn("!canLoad && IsWithinPreviewControl(focus, WorkspacePreviewLoad)", self.preview)
        self.assertIn("IsWithinPreviewControl(focus, WorkspaceVideoPlay)", self.preview)
        play = next(n for n in page.iter() if n.get(name) == "WorkspaceVideoPlay")
        self.assertEqual(play.get("IsTabStop"), "False")
        self.assertEqual(play.get("Click"), "WorkspacePreviewOpen_Click")
        self.assertEqual(self.preview.count("WorkspacePreviewClose.Focus(FocusState.Keyboard);"), 1)
        self.assertLess(self.preview.index("WorkspacePreviewClose.Focus(FocusState.Keyboard);"),
                        self.preview.index("WorkspacePreviewActions.Visibility = canOpen"))
        self.assertIn("Category: OpenWithCategory.Image, CanDownload: true, Service: not null", self.preview)
        self.assertEqual(self.preview.count("AutomationEvents.LiveRegionChanged"), 1)

    def test_displayed_thumbnail_is_same_session_visible_and_does_not_start_a_video_request(self):
        browser = (APP / "Controls/Browser/BrowserThumbnailController.cs").read_text(encoding="utf-8")
        reader = browser.split("internal WriteableBitmap? DisplayedPreview(", 1)[1].split("\n    }", 1)[0]
        for guard in ("Permissions.Download: true", "session.Id != sessionId", "session.Account != row.File.Resource.Account",
                      "!ReferenceEquals(service, _service)", "ReferenceEquals(state.Row, row)", "IsVisible(state)"):
            self.assertIn(guard, reader)
        self.assertNotIn("DecodeAsync", reader)
        self.assertIn("Invalidate(dropPreviews: true)", browser)
        self.assertIn("canOpen && selection is { Category: OpenWithCategory.Image or OpenWithCategory.Video", self.preview)
        self.assertIn("_thumbnailController.DisplayedPreview(selection.Row, selection.SessionId, service)", self.preview)
        load = self.preview.split("private async Task LoadWorkspacePreviewAsync()", 1)[1]
        self.assertIn("CurrentWorkspacePreviewSelection() is not { Category: OpenWithCategory.Image, CanDownload: true", load)
        self.assertIn("CurrentWorkspacePreviewSelection() == selection", load)
        self.assertIn("if (!Current()) return;", load)

    def test_preview_preserves_aspect_and_does_not_reserve_an_empty_frame_for_panoramas(self):
        page = ET.parse(APP / "MainPage.xaml")
        image = next(n for n in page.iter() if n.get("{http://schemas.microsoft.com/winfx/2006/xaml}Name") == "WorkspacePreviewImage")
        self.assertEqual(image.get("Stretch"), "Uniform")
        self.assertIn("Math.Min(available / bitmap.PixelWidth, available * .86 / bitmap.PixelHeight)", self.preview)
        self.assertIn("WorkspacePreviewArtwork.Width = Math.Max(1, bitmap.PixelWidth * fit);", self.preview)
        self.assertIn("WorkspacePreviewArtwork.Height = Math.Max(1, bitmap.PixelHeight * fit);", self.preview)

    def test_permission_and_unsupported_reasons_are_distinct_and_translated(self):
        self.assertIn('DownloadRestricted => BrowserText(isImage', self.preview)
        self.assertIn('Unsupported => BrowserText("此文件类型暂不支持打开，仅显示文件信息。")', self.preview)
        localized = (APP / "Localization.cs").read_text(encoding="utf-8")
        for phrase in ("没有下载权限，仅显示文件信息。", "此文件类型暂不支持打开，仅显示文件信息。"):
            self.assertIn(f'["{phrase}"] = "', localized)


if __name__ == "__main__":
    unittest.main()
