"""Source contracts for an explicit, task-scoped return after download playback fails."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"
SOURCE = (APP / "MainPage.Downloads.cs").read_text(encoding="utf-8")


def section(start, end):
    return SOURCE.split(start, 1)[1].split(end, 1)[0]


class DownloadPlaybackReturn(unittest.TestCase):
    def test_preserve_hide_open_success_and_quiet_cancellation(self):
        play = section("private async Task PlayDownloadAsync(", "private async Task OpenDownloadLocallyAsync(")
        self.assertEqual(play.count("playback.OpenAsync("), 1)
        self.assertLess(play.index("_downloadDialog?.Hide();"), play.index("playback.OpenAsync("))
        self.assertIn("if (!IsCurrentDownloadContext(context)) await session.DisposeAsync();", play)
        self.assertIn("catch (OperationCanceledException) { }", play)
        self.assertIn("errorVersion == _downloadErrorVersion", play)
        self.assertNotIn("ShowDownloadDetailsAsync(", play)

    def test_stale_or_access_denied_failure_keeps_only_diagnostic(self):
        notice = section("private void RenderDownloadNotice(", "private void RecordDownloadNoticeOutcome(")
        scope = section("private bool IsCurrentDownloadPlaybackScope(", "private async Task ShowDownloadDetailsAsync(")
        self.assertIn("!IsCurrentDownloadPlaybackScope(pendingTarget)", notice)
        self.assertIn("is not (ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable)", notice)
        self.assertIn('new DownloadNoticeLink(context, null, error.Error, PlaybackTarget: target)', notice)
        for check in ("ReferenceEquals(_downloads, target.Service)", "_downloadViewGeneration == target.ViewGeneration",
                      "IsCurrentDownloadContext(target.Context)", "_session?.Permissions.Download == true",
                      "!_removedDownloadTasks.Contains(target.Task)", "_downloadItems.TryGetValue(target.Task",
                      "current.Context == target.Context", "current.Snapshot.Generation == target.Generation",
                      "current.Snapshot.Revision >= target.Revision"):
            self.assertIn(check, scope)

    def test_explicit_return_consumes_its_link_and_gives_only_target_the_safe_error(self):
        click = section("private async void DownloadDetails_Click(", "private bool IsCurrentDownloadPlaybackScope(")
        details = section("private async Task ShowDownloadDetailsAsync(", "private void RenderDownloadDetails(")
        self.assertIn('"返回下载详情"', SOURCE)
        self.assertIn("!DownloadNotice.IsOpen || !IsCurrentDownloadPlaybackScope(target)", click)
        self.assertLess(click.index("DownloadDetailsButton.Tag = null;"),
                        click.index("await ShowDownloadDetailsAsync(target.Task, playbackError)"))
        self.assertIn("else await ShowTransferDiagnosticAsync(playbackError, TransferErrorSurface.Download);", click)
        self.assertNotIn("_pendingDownloadError", click)
        self.assertNotIn("PlayDownloadAsync(", click)
        self.assertLess(details.index("_downloadDetailTask = task"), details.index("(task, initialPlaybackError, null)"))
        self.assertIn("ClearDownloadDetailError(closedTask)", details)
        self.assertIn("SetTransferDiagnostic(view.CopyDiagnostic, detailError?.Error ?? item.Snapshot.Error);", SOURCE)

    def test_newer_download_error_owns_pending_slot_and_scope_reset_discards_it(self):
        route = section("private void ShowDownloadError(string title, ErrorInfo error,", "private void ClearDownloadDetailError(")
        retire = section("private void ClearDownloadPresentation(", "private void DisposeDownloadPresentation(")
        self.assertIn("++_downloadErrorVersion;", route)
        self.assertIn("_pendingDownloadError = (title, error, playbackTarget);", route)
        self.assertIn("++_downloadViewGeneration;", retire)
        self.assertIn("_pendingDownloadError = null;", retire)
        self.assertIn("DownloadDetailsButton.Tag = null;", retire)


if __name__ == "__main__":
    unittest.main()
