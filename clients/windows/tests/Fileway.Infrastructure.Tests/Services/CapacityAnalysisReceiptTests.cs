using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Ipc;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CapacityAnalysisReceiptTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string PostEndpoint = "/api/analysis/storage";
    private static readonly string[] OneScope = ["/fixture"];
    private static bool IsStart(HostCall call) => call.Operation == "request" && CoreReadHost.Endpoint(call) == PostEndpoint;

    [Fact]
    public async Task ExactCapacityPostWithControlPreservesDispatchedUnknown()
    {
        // Production GoHostClient; only the existing no-response executable over stdio (no sockets).
        await using var harness = new HarnessFixture("no-response");
        await using var client = await GoHostClient.StartAsync(harness.Options, Token);
        var call = new HostCall("request", JsonSerializer.SerializeToElement(new
        {
            method = "POST", endpoint = PostEndpoint, body = new { paths = OneScope },
        }), "fixture-scope", Safety: HostCallSafety.Control, Timeout: TimeSpan.FromSeconds(3));
        Task<HostReply> response = client.CallAsync(call, Token);
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(Token);
        deadline.CancelAfter(TimeSpan.FromSeconds(2));
        while (!File.Exists(harness.RequestSeen)) await Task.Delay(10, deadline.Token);
        var error = await Assert.ThrowsAsync<FilewayException>(() => response);
        Assert.Equal(ErrorCode.OutcomeUnknown, error.Error.Code);
        Assert.False(client.Completion.IsCompleted);
    }

    [Theory]
    [InlineData("{}")]
    [InlineData("{\"id\":\" \"}")]
    [InlineData("{\"id\":\"bad/path\"}")]
    [InlineData("not-json")]
    public async Task AcceptedCapacityWithoutUsableReceiptIsNotOrdinaryFailure(string raw)
    {
        var (host, services) = Setup((_, _) => Task.FromResult(CoreReadHost.Http(null, 202, raw)));
        await using var dispose = services;
        var scope = await ScopeAsync(services);
        IStorageAnalysisService capacity = services;
        var exception = await Assert.ThrowsAsync<FilewayException>(() => capacity.StartAsync(scope, Token));
        Assert.Equal(ErrorCode.OutcomeUnknown, exception.Error.Code);
        Assert.Equal(202, exception.Error.HttpStatus);
        Assert.Single(host.Calls, IsStart);
    }

    [Fact]
    public async Task TypedTransportUnknownSurvivesProductionCapacityWrapper()
    {
        var (host, services) = Setup((_, _) => Task.FromException<object>(
            new FilewayException(new(ErrorCode.OutcomeUnknown, "synthetic secret"))));
        await using var dispose = services;
        var scope = await ScopeAsync(services);
        IStorageAnalysisService capacity = services;
        var error = await Assert.ThrowsAsync<FilewayException>(() => capacity.StartAsync(scope, Token));
        Assert.Equal(ErrorCode.OutcomeUnknown, error.Error.Code);
        Assert.DoesNotContain("synthetic secret", error.Error.Message, StringComparison.Ordinal);
        var post = Assert.Single(host.Calls, IsStart);
        Assert.Equal(HostCallSafety.Control, post.Safety);
        Assert.Equal("POST", post.Parameters!.Value.GetProperty("method").GetString());
    }

    [Fact]
    public async Task ExplicitServerRejectionAndPreflightChangeDoNotBecomeUnknown()
    {
        var (host, services) = Setup((_, _) => Task.FromResult(CoreReadHost.Http(null, 403)));
        await using var dispose = services;
        IStorageAnalysisService capacity = services;
        var scope = await ScopeAsync(services);
        var rejection = await Assert.ThrowsAsync<FilewayException>(() => capacity.StartAsync(scope, Token));
        Assert.Equal(ErrorCode.PermissionDenied, rejection.Error.Code);
        Assert.Single(host.Calls, IsStart);
        host.Dispatch = (request, _) => CoreReadHost.Endpoint(request) == "/api/resources/fixture?metadata=1"
            ? Task.FromResult(CoreReadHost.Http(CoreReadHost.Metadata("/fixture", directory:false)))
            : throw new InvalidOperationException("Preflight must prevent POST.");
        var changed = await Assert.ThrowsAsync<FilewayException>(() => capacity.StartAsync(scope, Token));
        Assert.Equal(ErrorCode.SourceChanged, changed.Error.Code);
        Assert.Single(host.Calls, IsStart);
    }

    [Fact]
    public async Task KnownReceiptReadsOnlyThatIdAndNotYetPublishedDoesNotResubmit()
    {
        var (host, services) = Setup((request, _) =>
        {
            Assert.True(IsStart(request));
            return Task.FromResult(CoreReadHost.Http(new { id = "fixture-capacity-receipt" }, 202));
        });
        await using var dispose = services;
        var scope = await ScopeAsync(services);
        IStorageAnalysisService capacity = services;
        var result = await capacity.StartAsync(scope, Token);
        Assert.Equal(new ServerTaskRef(scope.Account, "fixture-capacity-receipt"), result);
        host.Dispatch = (request, _) =>
        {
            Assert.Equal("GET", request.Parameters!.Value.GetProperty("method").GetString());
            Assert.Equal(PostEndpoint + "/fixture-capacity-receipt", CoreReadHost.Endpoint(request));
            return Task.FromResult(CoreReadHost.Http(null, 409));
        };
        Assert.Null(await capacity.GetReportAsync(result, Token));
        Assert.Null(await capacity.GetReportAsync(result, Token));
        Assert.Single(host.Calls, IsStart);
        Assert.Equal(2, host.Calls.Count(request => request.Operation=="request" &&
            CoreReadHost.Endpoint(request)==PostEndpoint+"/fixture-capacity-receipt"));
    }

    private static (CoreReadHost, FilewayClientServices) Setup(Func<HostCall, CancellationToken, Task<object>> submit)
    {
        var host = new CoreReadHost
        {
            Dispatch = (request, token) => CoreReadHost.Endpoint(request) switch
            {
                "/api/resources/fixture?metadata=1" =>
                    Task.FromResult(CoreReadHost.Http(CoreReadHost.Metadata("/fixture", directory:true))),
                PostEndpoint => submit(request, token),
                _ => throw new InvalidOperationException("Unexpected fixture route."),
            },
        };
        return (host, new FilewayClientServices(host));
    }

    private static async Task<RemoteResourceRef> ScopeAsync(FilewayClientServices services)
    {
        var session = await services.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        return new(session.Account, "/fixture", "fixture", "/fixture");
    }
}
