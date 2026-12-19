"""Source contracts for the separate local-open outcome after confirmed publication."""
from pathlib import Path
import re
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"
SOURCE = (APP / "MainPage.OpenWith.cs").read_text(encoding="utf-8")


def section(start, end):
    return SOURCE.split(start, 1)[1].split(end, 1)[0]


class CompletedLocalOpenTests(unittest.TestCase):
    def setUp(self):
        self.handoff = section("private async Task DownloadAndOpenExternalAsync(",
                               "private static bool LaunchSelectedApplication(")

    def test_only_local_verifier_outcome_unknown_uses_local_feedback(self):
        self.assertRegex(self.handoff, re.compile(
            r"var result = await completion\.Task\.WaitAsync\(_lifetime\.Token\);\s+"
            r"if \(!CanOpen\(\) \|\| DownloadPresentationPolicy\.EffectiveStatus\(result\) "
            r"!= DownloadStatus\.Completed\) return;\s+bool verified;\s+"
            r"try \{ verified = await control\.VerifyLocalOpenAsync\(context, task, _lifetime\.Token\); \}\s+"
            r"catch \(FilewayException error\) when \(error\.Error\.Code == ErrorCode\.OutcomeUnknown\)\s+"
            r"\{[^{}]*verified = false;\s+\}\s+if \(!CanOpen\(\)\) return;\s+if \(!verified\)", re.S))
        self.assertEqual(self.handoff.count("VerifyLocalOpenAsync("), 1)
        self.assertLess(self.handoff.index("service.SubmitAsync("), self.handoff.index("VerifyLocalOpenAsync("))
        self.assertIn('catch (OperationCanceledException) { }', SOURCE)
        self.assertIn('if (IsCurrentDownloadContext(context)) ShowDownloadError("外部打开未完成", error);', SOURCE)

    def test_warning_requires_current_owner_and_completed_generation_and_does_not_launch(self):
        self.assertIn("ReferenceEquals(current, completion)", self.handoff)
        self.assertIn("IsCurrentDownloadContext(context) && _session?.Permissions.Download == true", self.handoff)
        local_failure = self.handoff.split("if (!verified)", 1)[1].split("if (applicationPath", 1)[0]
        for check in ("_downloadItems.TryGetValue(task, out var latest)", "latest.Context == context",
                      "latest.Snapshot.Generation == result.Snapshot.Generation",
                      "DownloadPresentationPolicy.EffectiveStatus(latest) == DownloadStatus.Completed",
                      '"无法确认本机副本"', '"下载已完成，但未交给外部应用。可在传输中心核对保存位置。"',
                      "return;"):
            self.assertIn(check, local_failure)
        self.assertNotIn("Launch", local_failure)
        self.assertNotIn("Submit", local_failure)
        self.assertNotIn("已删除", local_failure)

    def test_original_launch_errors_and_pending_cleanup_are_separate(self):
        self.assertIn('var title = !opened ? "应用未能打开文件"', self.handoff)
        self.assertIn("catch (Exception) { opened = false; }", self.handoff)
        self.assertIn("finally { _pendingExternalDownloadOpens.Remove(task); }", self.handoff)
        self.assertEqual(self.handoff.count("service.SubmitAsync("), 1)


if __name__ == "__main__":
    unittest.main()
