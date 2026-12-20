using Fileway.Core.Contracts;

namespace Fileway.App.Controls.Playback;

public sealed class DirectoryPickerRow
{
    internal DirectoryPickerRow(int index, RemoteMediaOption option, string title, string? metadata)
    {
        Index = index;
        Option = option;
        Title = title;
        HasMetadata = !string.IsNullOrWhiteSpace(metadata);
        Metadata = HasMetadata ? metadata! : "";
        AccessibleName = HasMetadata ? $"{Title}，{Metadata}" : Title;
        TooltipText = HasMetadata ? $"{Title}\n{Metadata}" : Title;
    }

    internal int Index { get; }
    internal RemoteMediaOption Option { get; }
    public string Title { get; }
    public string Metadata { get; }
    public bool HasMetadata { get; }
    public string AccessibleName { get; }
    public string TooltipText { get; }
    public override string ToString() => "DirectoryPickerRow (private locations redacted)";
}

internal static class DirectoryPickerRefreshPolicy
{
    internal static bool CanPublish(long request, long latest, bool closed, bool canceled) =>
        request == latest && !closed && !canceled;

    internal static RemoteResourceRef? SelectedResource(object? clicked, IReadOnlyList<DirectoryPickerRow> shown,
        bool reading, bool closed, bool canceled)
    {
        if (reading || closed || canceled || clicked is not DirectoryPickerRow row ||
            (uint)row.Index >= (uint)shown.Count || !ReferenceEquals(shown[row.Index], row) || row.Option.IsCurrent)
            return null;
        return row.Option.Resource;
    }

    internal static (bool ClearRows, bool CanRefresh, string Message) AfterFailure(Exception error, bool subtitles, bool hasRows)
    {
        var details = (error as FilewayException)?.Error;
        return details switch
        {
            { Code: ErrorCode.CredentialsUnavailable } =>
                (true, false, "无法读取登录凭据。请重新登录后打开列表。"),
            { Code: ErrorCode.AuthenticationExpired } or { HttpStatus: 401 } =>
                (true, false, "登录已失效。请重新登录后打开列表。"),
            { Code: ErrorCode.SourceChanged } =>
                (true, false, "播放目录已更改，请重新打开列表。"),
            { Code: ErrorCode.PermissionDenied } or { HttpStatus: 403 } =>
                (true, true, subtitles ? "当前账号无权查看此目录的字幕。" : "当前账号无权查看此目录的视频。"),
            _ when hasRows => (false, true, "刷新失败，仍可使用上次读取的列表。"),
            _ => (false, true, "读取失败，请检查连接后刷新。"),
        };
    }
}
