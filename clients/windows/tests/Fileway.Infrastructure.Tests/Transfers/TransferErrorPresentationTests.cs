using Fileway.App;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Tests.Transfers;

public sealed class TransferErrorPresentationTests
{
    private const string ProviderDetail = "request failed at https://fixture.invalid/private?token=test-placeholder; Authorization=fake";
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "transfer-fixture");

    [Fact]
    public void EveryStructuredErrorHasChineseGuidanceWithoutProviderText()
    {
        foreach (var code in Enum.GetValues<ErrorCode>())
        {
            foreach (var surface in Enum.GetValues<TransferErrorSurface>())
            {
                var text = TransferErrorPresentation.Describe(new(code, ProviderDetail, 403), surface);
                Assert.Matches("[\\u4e00-\\u9fff]", text);
                Assert.DoesNotContain("fixture.invalid", text, StringComparison.Ordinal);
                Assert.DoesNotContain("token=", text, StringComparison.Ordinal);
                Assert.DoesNotContain("Authorization=", text, StringComparison.Ordinal);
                Assert.DoesNotContain("HTTP", text, StringComparison.Ordinal);
            }
        }
    }

    [Theory]
    [InlineData(401, "错误代码：AuthenticationExpired · HTTP 401")]
    [InlineData(599, "错误代码：AuthenticationExpired · HTTP 599")]
    [InlineData(999, "错误代码：AuthenticationExpired")]
    [InlineData(null, "错误代码：AuthenticationExpired")]
    public void CopiedDiagnosticContainsOnlyTheKnownCodeAndOptionalStatus(int? status, string expected) =>
        Assert.Equal(expected, TransferErrorPresentation.DiagnosticText(new(ErrorCode.AuthenticationExpired, ProviderDetail, status)));

    [Fact]
    public void DownloadStatusKeepsTheLocalReconciliationInstructions()
    {
        var task = new TransferTaskRef(Account, Guid.NewGuid());
        var resource = new RemoteResourceRef(Account, "/fixture.txt", "fixture.txt", "/fixture.txt");
        var snapshot = new DownloadTaskSnapshot(task, TransferIntent.Cancel, TransferPhase.OutcomeUnknown,
            null, 1000, false, TransferUncertainty.LocalPublish, new(ErrorCode.OutcomeUnknown, ProviderDetail, 503),
            1, 1, CanReconcileLocally: true);
        var item = new DownloadItem(new(Account, Guid.NewGuid(), Guid.NewGuid()), resource, "fixture.txt",
            "C:\\示例\\fixture.txt", DownloadStatus.OutcomeUnknown, snapshot);
        Assert.Equal("取消结果待本地核实", DownloadPresentationPolicy.Stage(item));
        Assert.Equal("核实取消结果", DownloadPresentationPolicy.PrimaryLabel(item));
        Assert.Contains("不要重复下载", DownloadPresentationPolicy.Detail(item), StringComparison.Ordinal);
        Assert.DoesNotContain(ProviderDetail, DownloadPresentationPolicy.Detail(item), StringComparison.Ordinal);
        var failed = item with
        {
            Status = DownloadStatus.Failed,
            Snapshot = snapshot with { Phase = TransferPhase.Failed, Intent = TransferIntent.Run,
                Uncertainty = TransferUncertainty.None, Error = new(ErrorCode.PermissionDenied, ProviderDetail, 403) },
        };
        Assert.Contains("权限", DownloadPresentationPolicy.Detail(failed), StringComparison.Ordinal);
        Assert.DoesNotContain(ProviderDetail, DownloadPresentationPolicy.Detail(failed), StringComparison.Ordinal);
    }

    [Fact]
    public void UploadUnknownAndConflictRetainDistinctNonMutatingAdvice()
    {
        var task = new TransferTaskRef(Account, Guid.NewGuid());
        var resource = new RemoteResourceRef(Account, "/fixture", "fixture", "/fixture");
        var snapshot = new UploadTaskSnapshot(task, TransferIntent.Run, TransferPhase.OutcomeUnknown,
            100, 1000, false, false, TransferUncertainty.RemoteWrite, new(ErrorCode.OutcomeUnknown, ProviderDetail), 1, 1);
        var item = new UploadItem(new(Account, Guid.NewGuid(), Guid.NewGuid()), resource, "fixture.txt",
            "/示例/fixture.txt", UploadStatus.OutcomeUnknown, snapshot);
        Assert.Contains("不要重新提交", UploadPresentationPolicy.UploadDetailLabel(item), StringComparison.Ordinal);
        Assert.Equal(UploadCommand.Reconcile, UploadPresentationPolicy.PrimaryUploadCommand(item));
        var conflict = item with
        {
            Status = UploadStatus.Conflict,
            Snapshot = snapshot with { Phase = TransferPhase.Conflict, Error = new(ErrorCode.Conflict, ProviderDetail, 409) },
        };
        Assert.Contains("不会覆盖", UploadPresentationPolicy.UploadDetailLabel(conflict), StringComparison.Ordinal);
        Assert.DoesNotContain(ProviderDetail, UploadPresentationPolicy.UploadDetailLabel(conflict), StringComparison.Ordinal);
        Assert.Null(UploadPresentationPolicy.PrimaryUploadCommand(conflict));
    }
}
