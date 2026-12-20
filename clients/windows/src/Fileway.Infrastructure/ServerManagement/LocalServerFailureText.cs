using System.ComponentModel;
using System.Globalization;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.ServerManagement;

/// <summary>Only app-owned text and structured numbers belong in status and notices.</summary>
internal static class LocalServerFailureText
{
    private const string LegacyCreate = "Cannot create the local server process (Win32 error ";
    private const string LegacyLog = "Cannot open the local server log file (Win32 error ";

    // Match the exception boundary, not exception.Message. A system message can contain a path.
    internal static IOException ProcessCreationFailed(int nativeCode) => new NativeLaunchException(false, nativeCode);
    internal static IOException LogOpenFailed(int nativeCode) => new NativeLaunchException(true, nativeCode);

    internal static FilewayException StartFailure(Exception error)
    {
        string message = error is NativeLaunchException known
            ? PhaseMessage(known.IsLog, known.NativeCode)
            : "启动本地服务端时无法访问本地文件，请检查相关目录的访问权限。";
        return new FilewayException(new ErrorInfo(ErrorCode.LocalStorageUnavailable, message, Retryable: true), error);
    }

    internal static FilewayException InstallationFailure(Exception error)
    {
        string message = error is Win32Exception native
            ? WithCode("无法运行本地服务端安装步骤，请检查本地服务端组件和访问权限", native.NativeErrorCode)
            : "无法运行本地服务端安装步骤，请检查本地服务端组件。";
        return new FilewayException(new ErrorInfo(ErrorCode.LocalStorageUnavailable, message), error);
    }

    // Only translate complete persisted messages produced by these two old app paths.
    // Other saved status reports (including action-specific Chinese diagnostics) stay unchanged.
    internal static string DescribeRecorded(string message)
    {
        if (TryReadLegacy(message, LegacyCreate, out int code)) return PhaseMessage(false, code);
        if (TryReadLegacy(message, LegacyLog, out code)) return PhaseMessage(true, code);
        return message;
    }

    private static bool TryReadLegacy(string message, string prefix, out int code)
    {
        code = 0;
        if (message.Length <= prefix.Length + 2 || !message.StartsWith(prefix, StringComparison.Ordinal) ||
            !message.EndsWith(").", StringComparison.Ordinal))
            return false;

        ReadOnlySpan<char> number = message.AsSpan(prefix.Length, message.Length - prefix.Length - 2);
        return int.TryParse(number, NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out code) &&
            number.SequenceEqual(code.ToString(CultureInfo.InvariantCulture));
    }

    private static string PhaseMessage(bool log, int code) => WithCode(log
        ? "无法打开本地服务端日志，请检查日志目录的访问权限"
        : "无法启动本地服务端进程，请检查程序是否被阻止", code);

    private static string WithCode(string message, int code) =>
        message + "（Win32 错误代码 " + code.ToString(CultureInfo.InvariantCulture) + "）。";

    private sealed class NativeLaunchException(bool isLog, int nativeCode)
        : IOException(PhaseMessage(isLog, nativeCode), new Win32Exception(nativeCode))
    {
        internal bool IsLog { get; } = isLog;
        internal int NativeCode { get; } = nativeCode;
    }
}
