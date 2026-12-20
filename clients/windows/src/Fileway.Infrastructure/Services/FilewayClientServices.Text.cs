using System.Globalization;
using System.Text;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ITextContentService
{
    internal const long MaximumTextBytes = 4 * 1024 * 1024;

    async Task<TextContent> ITextContentService.OpenAsync(RemoteResourceRef resource, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(resource);
        ValidateWirePath(resource.WirePath);
        var state = GetResourceState(resource);
        // A read used to resolve a lost acknowledgement must not come from the media cache.
        // Bracket it with the server's exact version, including sub-tick timestamp precision.
        var before = await ExpectationAsync(state, resource, cancellationToken).ConfigureAwait(false);
        var lease = (ResourceLease)await AcquireAsync(resource, cancellationToken).ConfigureAwait(false);
        HttpResponseMessage? response = null;
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, lease.State.LifetimeToken);
        try
        {
            response = await _images.GetAsync(lease.Address, HttpCompletionOption.ResponseHeadersRead, linked.Token).ConfigureAwait(false);
            CheckStatus((int)response.StatusCode);
            if (response.Content.Headers.ContentLength > MaximumTextBytes)
                throw Safe(ErrorCode.ResponseTooLarge, "文本文件超过本次预览的 4 MB 上限。");
            using var input = await response.Content.ReadAsStreamAsync(linked.Token).ConfigureAwait(false);
            using var buffer = new MemoryStream();
            byte[] chunk = new byte[81920];
            while (true)
            {
                int count = await input.ReadAsync(chunk, linked.Token).ConfigureAwait(false);
                if (count == 0) break;
                if (buffer.Length + count > MaximumTextBytes)
                    throw Safe(ErrorCode.ResponseTooLarge, "文本文件超过本次预览的 4 MB 上限。");
                buffer.Write(chunk, 0, count);
            }
            var bytes = buffer.ToArray();
            await RefreshSessionAsync(lease.State, linked.Token).ConfigureAwait(false);
            RequireDownload(lease.State);
            var (text, encodingName) = DecodeText(bytes);
            var after = await ExpectationAsync(state, resource, linked.Token).ConfigureAwait(false);
            var edit = after is not null && after == before && after.Size == bytes.LongLength &&
                !text.Contains('\0') && RoundTrips(bytes, text, encodingName)
                ? after with { EncodingName = encodingName } : null;
            return new TextContent(resource, response.Content.Headers.ContentLength ?? bytes.LongLength, text, encodingName)
            {
                Edit = edit,
            };
        }
        catch (OperationCanceledException)
        {
            var code = cancellationToken.IsCancellationRequested ? ErrorCode.Canceled :
                lease.State.LifetimeToken.IsCancellationRequested ? ErrorCode.SourceChanged : ErrorCode.Timeout;
            throw Safe(code, Message(code));
        }
        catch (Exception error) when (error is HttpRequestException or IOException or ObjectDisposedException)
        {
            throw Safe(ErrorCode.NetworkUnavailable, "无法读取文本内容，请检查连接后重试。");
        }
        finally { response?.Dispose(); await lease.DisposeAsync().ConfigureAwait(false); }
    }

    /// <summary>Fetches the conditional-write expectation; null when the read is already stale.</summary>
    private async Task<TextEditExpectation?> ExpectationAsync(SessionState state, RemoteResourceRef resource,
        CancellationToken cancellationToken)
    {
        try
        {
            using var document = await DownloadMetadataDocumentAsync(state, resource, cancellationToken).ConfigureAwait(false);
            long size = document.RootElement.GetProperty("size").GetInt64();
            string modified = RequiredText(document.RootElement.GetProperty("modified"));
            if (size < 0 || document.RootElement.GetProperty("isDir").GetBoolean()) return null;
            return new TextEditExpectation(size, modified);
        }
        catch (Exception error) when (error is FilewayException { Error.Code: ErrorCode.SourceChanged or ErrorCode.InvalidRequest }
            or System.Text.Json.JsonException or KeyNotFoundException or InvalidOperationException or FormatException)
        { return null; }
    }

    async Task<TextSaveResult> ITextContentService.SaveAsync(RemoteResourceRef resource, TextEditExpectation expected,
        string newText, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(resource);
        ArgumentNullException.ThrowIfNull(expected);
        ArgumentNullException.ThrowIfNull(newText);
        ValidateWirePath(resource.WirePath);
        var state = GetResourceState(resource);
        // In BOM-less UTF-8, a leading U+FEFF would be read back as a preamble,
        // not as a character. Do not silently strip it or change the encoding.
        if (expected.EncodingName == "UTF-8" && newText.Length > 0 && newText[0] == '\uFEFF')
            throw Safe(ErrorCode.InvalidRequest, "无 BOM 的 UTF-8 无法区分文件开头的不可见字符（U+FEFF）与签名。未保存，请移除首字符后重试。");
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, state.LifetimeToken);
        byte[] bytes;
        try { bytes = EncodeText(newText, expected.EncodingName); }
        catch (ArgumentException)
        {
            throw Safe(ErrorCode.InvalidRequest, "原编码无法无损保存当前文本。请复制草稿后另存为副本。");
        }
        if (bytes.LongLength > MaximumTextBytes)
            throw Safe(ErrorCode.ResponseTooLarge, "文本超过本次编辑的 4 MB 上限。");
        try
        {
            string endpoint = "/api/resources" + resource.WirePath +
                "?conditional=true&expectedSize=" + expected.Size.ToString(CultureInfo.InvariantCulture) +
                "&expectedModified=" + Uri.EscapeDataString(expected.ModifiedRaw);
            var response = await SessionRequestAsync(state, new
            {
                method = "PUT",
                endpoint,
                bodyBase64 = Convert.ToBase64String(bytes),
            }, requireDownload: true, HostCallSafety.Mutation, linked.Token, operation: "request",
            authorizeSend: () => RequireModify(state)).ConfigureAwait(false);
            RequireExactStatus(response, 200);
        }
        catch (FilewayException error) when (error.Error.HttpStatus == 409)
        { throw Safe(ErrorCode.SourceChanged, "文件已在服务器上变化；本次修改未写入，请重新打开后再编辑。", 409); }
        catch (OperationCanceledException) { throw SessionCanceled(state, cancellationToken); }

        // A missing observation prevents another edit. The server has already confirmed the write.
        TextEditExpectation? next = null;
        try
        {
            // A same-length competing edit after the PUT must never become the next
            // expectation of our old draft. Re-read and compare the complete content.
            var observed = await ((ITextContentService)this).OpenAsync(resource, linked.Token).ConfigureAwait(false);
            if (observed.Edit is not null && observed.Text == newText && RoundTrips(bytes, observed.Text, observed.EncodingName))
                next = observed.Edit with { EncodingName = expected.EncodingName };
        }
        catch (Exception error) when (error is FilewayException or OperationCanceledException or ArgumentException or ObjectDisposedException) { }
        return new TextSaveResult(bytes.LongLength, next);
    }

    private void RequireModify(SessionState state)
    {
        lock (_gate)
        {
            EnsureActive(state);
            if (!state.Session.Permissions.Modify) throw Safe(ErrorCode.PermissionDenied, Message(ErrorCode.PermissionDenied));
        }
    }

    public static (string Text, string EncodingName) DecodeText(byte[] bytes)
    {
        if (bytes.Length == 0) return ("", "UTF-8");
        // BOM first: it is the only explicit author intent we can honor.
        if (bytes.Length >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF)
            return (new UTF8Encoding(false).GetString(bytes, 3, bytes.Length - 3), "UTF-8 BOM");
        if (bytes.Length >= 2 && bytes[0] == 0xFF && bytes[1] == 0xFE)
            return (Encoding.Unicode.GetString(bytes, 2, bytes.Length - 2), "UTF-16 LE BOM");
        if (bytes.Length >= 2 && bytes[0] == 0xFE && bytes[1] == 0xFF)
            return (Encoding.BigEndianUnicode.GetString(bytes, 2, bytes.Length - 2), "UTF-16 BE BOM");
        // Strict UTF-8 accepts the overwhelming majority of modern text.
        try { return (new UTF8Encoding(false, true).GetString(bytes), "UTF-8"); }
        catch (DecoderFallbackException) { }
        return (CodePagesEncodingProvider.Instance.GetEncoding(54936)!.GetString(bytes), "GB18030（回退）");
    }

    internal static bool RoundTrips(byte[] original, string text, string encodingName)
    {
        try { return original.AsSpan().SequenceEqual(EncodeText(text, encodingName)); }
        catch (ArgumentException) { return false; }
    }

    internal static byte[] EncodeText(string text, string encodingName)
    {
        Encoding encoding = encodingName switch
        {
            "UTF-8" => new UTF8Encoding(false, true),
            "UTF-8 BOM" => new UTF8Encoding(true, true),
            "UTF-16 LE BOM" => new UnicodeEncoding(false, true, true),
            "UTF-16 BE BOM" => new UnicodeEncoding(true, true, true),
            "GB18030（回退）" => CodePagesEncodingProvider.Instance.GetEncoding(54936,
                EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback)!,
            _ => throw new ArgumentException("未知文本编码。", nameof(encodingName)),
        };
        var prefix = encoding.Preamble;
        byte[] bytes = new byte[checked(prefix.Length + encoding.GetByteCount(text))];
        prefix.CopyTo(bytes);
        encoding.GetBytes(text.AsSpan(), bytes.AsSpan(prefix.Length));
        if (encoding.CodePage == 54936 && encoding.GetString(bytes) != text)
            throw new ArgumentException("编码转换会更改文本。", nameof(text));
        return bytes;
    }
}
