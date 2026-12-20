using System.ComponentModel;
using Fileway.Core.Contracts;
using Fileway.Infrastructure.ServerManagement;

namespace Fileway.Infrastructure.Tests.ServerManagement;

public sealed class LocalServerFailureTextTests
{
    [Theory]
    [InlineData(false, 5, "无法启动本地服务端进程，请检查程序是否被阻止（Win32 错误代码 5）。")]
    [InlineData(true, 32, "无法打开本地服务端日志，请检查日志目录的访问权限（Win32 错误代码 32）。")]
    public void NativeLaunchKeepsPhaseCodeAndInner(bool log, int nativeCode, string expected)
    {
        IOException cause = log ? LocalServerFailureText.LogOpenFailed(nativeCode) : LocalServerFailureText.ProcessCreationFailed(nativeCode);
        FilewayException result = LocalServerFailureText.StartFailure(cause);
        Assert.Equal(new ErrorInfo(ErrorCode.LocalStorageUnavailable, expected, Retryable: true), result.Error);
        Assert.Same(cause, result.InnerException);
        Assert.Equal(nativeCode, Assert.IsType<Win32Exception>(cause.InnerException).NativeErrorCode);
    }

    [Fact]
    public void OrdinaryIoMessageDoesNotEscapeToVisibleState()
    {
        var cause = new UnauthorizedAccessException("Synthetic private path C:/test-only/secret");
        FilewayException result = LocalServerFailureText.StartFailure(cause);
        Assert.Contains("检查相关目录的访问权限", result.Error.Message, StringComparison.Ordinal);
        Assert.DoesNotContain("C:/test-only", result.Error.Message, StringComparison.Ordinal);
        Assert.Same(cause, result.InnerException);
    }

    [Theory]
    [InlineData(true, "无法运行本地服务端安装步骤，请检查本地服务端组件和访问权限（Win32 错误代码 2）。")]
    [InlineData(false, "无法运行本地服务端安装步骤，请检查本地服务端组件。")]
    public void InstallationUsesNumericDiagnosticNotPrivateError(bool native, string expected)
    {
        const string sensitive = "Synthetic private path C:/does-not-exist";
        Exception cause = native ? new Win32Exception(2, sensitive) : new InvalidOperationException(sensitive);
        FilewayException result = LocalServerFailureText.InstallationFailure(cause);
        Assert.Equal(new ErrorInfo(ErrorCode.LocalStorageUnavailable, expected), result.Error);
        Assert.Same(cause, result.InnerException);
    }

    [Theory]
    [InlineData("Cannot create the local server process (Win32 error 5).", "启动本地服务端进程", "5")]
    [InlineData("Cannot open the local server log file (Win32 error 32).", "打开本地服务端日志", "32")]
    public void OnlyExactHistoricalAppMessagesRecoverNumericCode(string before, string expected, string code)
    {
        string message = LocalServerFailureText.DescribeRecorded(before);
        Assert.Contains(expected, message, StringComparison.Ordinal);
        Assert.EndsWith("Win32 错误代码 " + code + "）。", message, StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("开机启动项与本部署不一致且写入失败，本次登录不会自动启动服务端。")]
    [InlineData("连续 5 次自动重启都没有成功，已暂停自动重启。请查看日志后手动重试。")]
    [InlineData("Cannot create the local server process (Win32 error 5). additional text")]
    [InlineData("Service said Cannot create the local server process (Win32 error 5).")]
    [InlineData("Cannot create the local server process (Win32 error +5).")]
    [InlineData("Cannot create the local server process (Win32 error 005).")]
    [InlineData("Cannot open the local server log file (Win32 error 99999999999999).")]
    public void OtherRecordedStatusIsNotReworded(string report) =>
        Assert.Equal(report, LocalServerFailureText.DescribeRecorded(report));
}
