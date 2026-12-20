"""Source contracts for WinUI viewer retirement. No account or document is opened."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"
PAGE = (APP / "MainPage.xaml.cs").read_text(encoding="utf-8")
FORM = (APP / "MainPage.ConnectionForm.cs").read_text(encoding="utf-8")
TEXT = (APP / "Views/TextWindow.cs").read_text(encoding="utf-8")
VERIFY = (APP / "Views/TextWindow.Verification.cs").read_text(encoding="utf-8")
ARCHIVE = (APP / "Views/ArchiveWindow.cs").read_text(encoding="utf-8")


def method(source, signature):
    return source.split(signature, 1)[1].split("\n    }", 1)[0]


class AccountViewerLifetimeTests(unittest.TestCase):
    def test_active_exit_preflights_before_any_await_or_retirement(self):
        switching = method(PAGE, "private async Task RunConnectionCoreAsync(")
        self.assertIn("if (!openingOnly && ConnectionDrafts()", switching)
        ending = method(PAGE, "private async Task EndConnectionAsync(")
        self.assertIn("window.ProfileId == profileId", FORM)
        for body in (switching, ending):
            self.assertLess(body.index("ConnectionDrafts("), body.index("await "))
            self.assertLess(body.index("await ShowConnectionDraftsAsync("), body.index("SetConnecting(true)"))
            self.assertLess(body.index("RetireFileViewers();"), body.index("await ", body.index("SetConnecting(true)")))
        self.assertIn("await _catalog.ForgetAsync(", ending)
        self.assertIn("await _connection.LogoutAsync(", ending)
        forget = method(PAGE, "private async void ForgetSaved_Click(")
        self.assertLess(forget.index("await ShowBrowserDialogAsync(confirm)"), forget.index("EndConnectionAsync("))
        self.assertIn("_session?.Id != sessionId", forget)
        self.assertIn("EndConnectionAsync(", method(PAGE, "private async void Logout_Click("))
        shutdown = method(PAGE, "internal (string Name, string Reason)[] AdmitExplicitExit(")
        self.assertLess(shutdown.index("if (drafts.Length > 0) return drafts"), shutdown.index("PrepareApplicationExit()"))

    def test_invalidation_and_download_loss_cannot_wait_for_drafts(self):
        issue = method(PAGE, "private void Connection_Issue(")
        self.assertNotIn("ConnectionDrafts(", issue)
        self.assertLess(issue.index("ClearActiveWorkspace();"), issue.index("await "))
        self.assertIn("_session?.Id != issue.SessionId || _session.Account != issue.Account", issue)
        clear = method(PAGE, "private void ClearActiveWorkspace(")
        self.assertLess(clear.index("_session = null"), clear.index("RetireFileViewers();"))
        self.assertIn("RetireFileViewers();", method(PAGE, "public void Dispose()"))
        update = method(PAGE, "private void Connection_SessionUpdated(")
        self.assertIn("previous.Permissions.Download && !session.Permissions.Download", update)
        self.assertLess(update.index("_session = session"), update.index("RetireFileViewers();"))
        self.assertIn("previous.Permissions.Modify && !session.Permissions.Modify", update)
        self.assertIn("window.RestrictEditing();", update)

    def test_all_viewers_and_archive_children_close_without_republishing_late_errors(self):
        retire = method(PAGE, "private void RetireFileViewers(")
        for group, action in (("_imageWindows", "Close"), ("_archiveWindows", "Close"),
                              ("_pdfWindows", "CloseIfOpen"), ("_textWindows", "RetireConnection")):
            self.assertIn(f"in {group}.ToArray()) window.{action}();", retire)
        self.assertIn("++_fileViewerRevision;", retire)
        self.assertIn("CurrentOpen() && viewerRevision == _fileViewerRevision", PAGE)
        self.assertIn("in _previewWindows.ToArray()) window.Close();", ARCHIVE)
        closed = ARCHIVE.split("Closed += async", 1)[1].split("public ValueTask DisposeAsync", 1)[0]
        self.assertLess(closed.index("_closed = true"), closed.index("CloseEntryPreviews();"))
        self.assertLess(closed.index("CloseEntryPreviews();"), closed.index("await session.DisposeAsync()"))

    def test_detached_draft_keeps_local_copy_and_explicit_discard_only(self):
        retire = method(TEXT, "internal void RetireConnection(")
        self.assertLess(retire.index("ConnectionProtection()"), retire.index("Close();"))
        self.assertIn("_remoteLifetime.Cancel();", retire)
        self.assertNotIn("_lifetime.Cancel();", retire)
        self.assertIn("_remoteDialog?.Hide();", retire)
        self.assertIn("Detached ?", method(TEXT, "internal (string Name, string Reason)? ConnectionProtection("))
        self.assertIn("editor.SnapshotAsync(_lifetime.Token)", method(TEXT, "private async Task CopyDocumentAsync("))
        discard = method(TEXT, "private async Task DiscardEditAsync(")
        self.assertLess(discard.index("await dialog.ShowAsync()"), discard.index("if (Detached)"))
        self.assertIn("_textWindows.Remove(window)", PAGE)
        self.assertIn("document.Activate();", FORM)

    def test_late_save_and_verification_cannot_rearm_detached_document(self):
        save = method(TEXT, "private async Task SaveAsync(")
        self.assertIn("if (choice != ContentDialogResult.Primary || !_editing || _closed || Detached) return;", save)
        sent = save.split("await _service.SaveAsync(", 1)[1]
        self.assertLess(sent.index("if (Detached)"), sent.index("_expectation = result.NextExpectation"))
        self.assertIn("SaveState.Unknown", sent)
        self.assertIn("SaveState.Confirmed", sent)
        self.assertIn("_remoteLifetime.Token", sent)
        verify = method(VERIFY, "private async Task VerifySaveAsync(")
        before, after = verify.split("await _service.OpenAsync(_resource, _remoteLifetime.Token)", 1)
        self.assertIn("if (_closed || Detached) return;", before)
        self.assertLess(after.index("if (_closed || Detached) return;"), after.index("_pendingSave = null"))
        self.assertNotIn("SaveAsync(_resource", verify)


if __name__ == "__main__":
    unittest.main()
