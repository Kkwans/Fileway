using System.Text;
using Fileway.App;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class TextSaveSafetyTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string Modified = "2026-10-11T11:00:00.000000001Z";

    [Theory]
    [InlineData("UTF-8", "E4B8ADE69687")]
    [InlineData("UTF-8 BOM", "EFBBBFE4B8ADE69687")]
    [InlineData("UTF-16 LE BOM", "FFFE2D4E8765")]
    [InlineData("UTF-16 BE BOM", "FEFF4E2D6587")]
    [InlineData("GB18030（回退）", "D6D0CEC4")]
    public void EncodingAndPreambleRoundTrip(string encoding, string hex)
    {
        byte[] bytes = Convert.FromHexString(hex);
        var decoded = FilewayClientServices.DecodeText(bytes);
        Assert.Equal(("中文", encoding), decoded);
        Assert.Equal(bytes, FilewayClientServices.EncodeText(decoded.Text, decoded.EncodingName));
    }

    [Theory]
    [InlineData("EFBBBF80")]
    [InlineData("FFFE31")]
    [InlineData("FEFFDA00")]
    [InlineData("81")]
    public void LossyDecodingNeverAuthorizesEditing(string hex)
    {
        var bytes = Convert.FromHexString(hex);
        var (text, name) = FilewayClientServices.DecodeText(bytes);
        Assert.False(FilewayClientServices.RoundTrips(bytes, text, name));
    }

    [Theory]
    [InlineData("a\r\nb\nc\rd", "a\rB\rc\rd", "a\r\nB\nc\rd")]
    [InlineData("a\r\nb\nc\rd", "a\nb\nnew\nc\nd", "a\r\nb\nnew\r\nc\rd")]
    [InlineData("a\r\nb\nc\rd", "a\nc\nd", "a\r\nc\rd")]
    [InlineData("a\rb\r", "A\nb\n", "A\rb\r")]
    [InlineData("a\nb", "a\r\nB\r\n", "a\nB\n")]
    public void EditorNormalizationsPreserveUneditedBreaks(string original, string draft, string expected) =>
        Assert.Equal(expected, TextEditPolicy.Restore(original, draft));

    [Theory]
    [InlineData("UTF-8 BOM")]
    [InlineData("UTF-8")]
    [InlineData("UTF-16 BE BOM")]
    [InlineData("UTF-16 LE BOM")]
    [InlineData("GB18030（回退）")]
    public async Task OneConditionalWriteRetainsFormatAcrossNextEdit(string encoding)
    {
        var initial = FilewayClientServices.EncodeText("中文\r\nb\nc\r", encoding);
        var bytes = initial;
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, written => bytes = written);
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var opened = await service.OpenAsync(resource, Token);
        var draft = TextEditPolicy.Restore(opened.Text, "中文\rB\rc\r");
        var saved = await service.SaveAsync(resource, Assert.IsType<TextEditExpectation>(opened.Edit), draft, Token);
        Assert.Equal(FilewayClientServices.EncodeText("中文\r\nB\nc\r", encoding), bytes);
        Assert.Equal(encoding, saved.NextExpectation?.EncodingName);
        var put = Assert.Single(host.Calls, call => call.Safety == HostCallSafety.Mutation);
        Assert.Equal($"/api/resources/script.txt?conditional=true&expectedSize={initial.Length}&expectedModified={Uri.EscapeDataString(Modified)}",
            CoreReadHost.Endpoint(put));
    }

    [Fact]
    public async Task LeadingInvisibleCharacterCannotChangeBomlessUtf8DuringSave()
    {
        byte[] bytes = "before"u8.ToArray();
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, written => bytes = written);
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var before = await service.OpenAsync(resource, Token);
        var expected = Assert.IsType<TextEditExpectation>(before.Edit);
        Assert.Equal("UTF-8", expected.EncodingName);
        var failure = await Assert.ThrowsAsync<FilewayException>(() => service.SaveAsync(resource, expected, "\uFEFFedited", Token));
        Assert.Equal(ErrorCode.InvalidRequest, failure.Error.Code);
        Assert.Contains("未保存", failure.Error.Message, StringComparison.Ordinal);
        Assert.DoesNotContain(host.Calls, call => call.Safety == HostCallSafety.Mutation);
        Assert.Equal("before"u8.ToArray(), bytes);
        var unchanged = await service.OpenAsync(resource, Token);
        Assert.Equal(before.Text, unchanged.Text);
        Assert.Equal(expected, unchanged.Edit);

        var saved = await service.SaveAsync(resource, expected, "edited", Token);
        Assert.Equal("edited"u8.ToArray(), bytes);
        Assert.Equal(bytes.LongLength, saved.SavedSize);
        Assert.Equal("UTF-8", saved.NextExpectation?.EncodingName);
        Assert.Single(host.Calls, call => call.Safety == HostCallSafety.Mutation);
    }

    [Theory]
    [InlineData(true, "EFBBBFEFBBBF6F6E65", "EFBBBFEFBBBF74776F")]
    [InlineData(false, "6F6E65EFBBBF", "74776FEFBBBF")]
    public async Task UnambiguousInvisibleTextSurvivesTwoConditionalWrites(bool bom, string firstHex, string secondHex)
    {
        byte[] bytes = Convert.FromHexString(bom ? "EFBBBF6265666F7265" : "6265666F7265");
        string originalEncoding = bom ? "UTF-8 BOM" : "UTF-8";
        string firstText = bom ? "\uFEFFone" : "one\uFEFF";
        string secondText = bom ? "\uFEFFtwo" : "two\uFEFF";
        int revision = 1;
        string Version() => $"2026-10-11T11:00:00.{revision:D9}Z";
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, written => { bytes = written; revision++; }, Version);
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var initial = await service.OpenAsync(resource, Token);
        var expected = Assert.IsType<TextEditExpectation>(initial.Edit);
        var first = await service.SaveAsync(resource, expected, firstText, Token);
        Assert.Equal(Convert.FromHexString(firstHex), bytes);
        Assert.Equal(bytes.LongLength, first.SavedSize);
        var next = Assert.IsType<TextEditExpectation>(first.NextExpectation);
        Assert.NotEqual(expected.ModifiedRaw, next.ModifiedRaw);
        Assert.Equal(originalEncoding, next.EncodingName);

        var second = await service.SaveAsync(resource, next, secondText, Token);
        Assert.Equal(Convert.FromHexString(secondHex), bytes);
        Assert.Equal(bytes.LongLength, second.SavedSize);
        Assert.Equal(originalEncoding, second.NextExpectation?.EncodingName);
        var opened = await service.OpenAsync(resource, Token);
        Assert.Equal(secondText, opened.Text);
        Assert.Equal(originalEncoding, opened.EncodingName);
        Assert.Equal(2, host.Calls.Count(call => call.Safety == HostCallSafety.Mutation));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task UnconfirmedOrRejectedWriteNeverReplaysWhenCheckingServer(bool conflict)
    {
        var bytes = Encoding.UTF8.GetBytes("before");
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, _ => throw new InvalidOperationException());
        host.ErrorForCall = call => call.Safety == HostCallSafety.Mutation
            ? new HostError("OutcomeUnknown", "fixture", false, conflict ? 409 : null) : null;
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var opened = await service.OpenAsync(resource, Token);
        var failure = await Assert.ThrowsAsync<FilewayException>(() => service.SaveAsync(resource, opened.Edit!, "after", Token));
        Assert.Equal(conflict ? ErrorCode.SourceChanged : ErrorCode.OutcomeUnknown, failure.Error.Code);
        Assert.Equal("before", (await service.OpenAsync(resource, Token)).Text);
        Assert.Single(host.Calls, call => call.Safety == HostCallSafety.Mutation);
    }

    [Fact]
    public async Task SameSizeCompetingEditAfterAcknowledgementDoesNotBecomeNextExpectation()
    {
        var bytes = Encoding.UTF8.GetBytes("before");
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, _ => bytes = Encoding.UTF8.GetBytes("other"));
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var opened = await service.OpenAsync(resource, Token);
        var saved = await service.SaveAsync(resource, opened.Edit!, "after", Token);
        Assert.Equal(5, saved.SavedSize);
        Assert.Null(saved.NextExpectation);
        Assert.Single(host.Calls, call => call.Safety == HostCallSafety.Mutation);
    }

    [Fact]
    public async Task MetadataChangesDuringSameSizeReadForceReadOnlyMode()
    {
        int metadataReads = 0;
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, "one"u8.ToArray()));
        await using var host = TextHost(raw, () => "one"u8.ToArray(), _ => throw new InvalidOperationException(),
            () => ++metadataReads == 1 ? Modified : "2026-10-11T11:00:00.000000002Z");
        await using var services = new FilewayClientServices(host);
        var resource = await ConnectAsync(services);
        var content = await ((ITextContentService)services).OpenAsync(resource, Token);
        Assert.Equal("one", content.Text);
        Assert.Null(content.Edit);
        Assert.Equal(2, metadataReads);
    }

    [Fact]
    public async Task FailureRefreshingConfirmedWriteOnlyDisablesTheNextSave()
    {
        var bytes = "one"u8.ToArray();
        bool written = false;
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, bytes));
        await using var host = TextHost(raw, () => bytes, _ => written = true);
        host.ErrorForCall = call => written && call.Operation == "request" && CoreReadHost.Endpoint(call).EndsWith("?metadata=1", StringComparison.Ordinal)
            ? new HostError("NetworkUnavailable", "fixture", false) : null;
        await using var services = new FilewayClientServices(host);
        ITextContentService service = services;
        var resource = await ConnectAsync(services);
        var opened = await service.OpenAsync(resource, Token);
        var result = await service.SaveAsync(resource, opened.Edit!, "longer", Token);
        Assert.Equal(6, result.SavedSize);
        Assert.Null(result.NextExpectation);
        Assert.Single(host.Calls, call => call.Safety == HostCallSafety.Mutation);
    }

    private static async Task<RemoteResourceRef> ConnectAsync(FilewayClientServices services)
    {
        var session = await services.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        return new RemoteResourceRef(session.Account, "/script.txt", "script.txt", "/script.txt");
    }

    private static CoreReadHost TextHost(HttpFixture raw, Func<byte[]> read, Action<byte[]> write, Func<string>? version = null) => new()
    {
        Dispatch = (call, _) =>
        {
            if (call.Safety == HostCallSafety.Mutation)
            {
                write(call.Parameters!.Value.GetProperty("bodyBase64").GetBytesFromBase64());
                return Task.FromResult(CoreReadHost.Http(null));
            }
            return Task.FromResult<object>(call.Operation switch
            {
                "lease" => raw.BaseUrl + "/script.txt",
                "revoke" => new { },
                "request" => CoreReadHost.Http(CoreReadHost.Metadata("/script.txt", size: read().Length, modified: version?.Invoke() ?? Modified)),
                _ => throw new InvalidOperationException(),
            });
        },
    };
}
