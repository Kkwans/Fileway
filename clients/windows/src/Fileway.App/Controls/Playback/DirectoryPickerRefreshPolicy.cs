using Fileway.Core.Contracts;

namespace Fileway.App.Controls.Playback;

internal static class DirectoryPickerRefreshPolicy
{
    internal static bool CanPublish(long request, long latest, bool closed, bool canceled) =>
        request == latest && !closed && !canceled;

    internal static (bool ClearRows, string Message) AfterFailure(Exception error, bool subtitles, bool hasRows)
    {
        var details = (error as FilewayException)?.Error;
        return details switch
        {
            { Code: ErrorCode.PermissionDenied } or { HttpStatus: 403 } =>
                (true, subtitles ? "当前账号无权查看此目录的字幕。" : "当前账号无权查看此目录的视频。"),
            { Code: ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable } or { HttpStatus: 401 } =>
                (true, "登录已失效，请重新连接服务器后再试。"),
            { Code: ErrorCode.SourceChanged } =>
                (true, "播放目录已更改，请重新打开列表。"),
            _ when hasRows => (false, "刷新失败，仍可使用上次读取的列表。"),
            _ => (false, "读取失败，请检查连接后刷新。"),
        };
    }
}
