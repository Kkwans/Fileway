using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Trash;

public sealed class TrashRestoreBatchTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private static readonly ConnectionSession Session = new(Guid.NewGuid(), new(Guid.NewGuid(), Guid.NewGuid(), "user"),
        "fixture", new(true, true, true, true, true, false), new());

    [Fact]
    public async Task StatusAndSearchAreCombinedWithoutChangingServerRows()
    {
        var service = new Fixture();
        service.Rows[1] = service.Rows[1] with { Status = "restoring" };
        service.Rows[2] = service.Rows[2] with { SizeState = "failed" };
        using var controller = await OpenAsync(service);
        Assert.Same(service.Rows[1], Assert.Single(controller.Filter(" DIR/1 ", TrashFilter.Working)));
        Assert.Same(service.Rows[2], Assert.Single(controller.Filter("", TrashFilter.Failed)));
        Assert.Empty(controller.Filter("/dir/1", TrashFilter.Available));
        Assert.Equal(4, controller.Items.Count);
    }

    [Fact]
    public async Task UnknownStopsRemainingItemsAndPreventsReplayEvenAfterRefresh()
    {
        var service = new Fixture();
        service.Results.Enqueue(new(OperationOutcome.Confirmed, false, "/dir/0"));
        service.Results.Enqueue(new(OperationOutcome.OutcomeUnknown));
        using var controller = await OpenAsync(service);
        var result = await controller.RestoreBatchAsync(service.Rows, FileConflictPolicy.Fail, Token);
        Assert.Equal([RestoreStatus.Restored, RestoreStatus.Unknown, RestoreStatus.NotSent, RestoreStatus.NotSent],
            result.Select(row => row.Status));
        await controller.RefreshAsync(Token);
        Assert.Same(service.Rows[1], Assert.Single(controller.Filter("", TrashFilter.Unresolved)));
        Assert.False(controller.CanRestore(service.Rows[1], FileConflictPolicy.Fail));
        Assert.Equal(["0", "1"], service.Requests);
    }

    [Fact]
    public async Task ConfirmedSkipConflictAndFailureRemainDistinct()
    {
        var service = new Fixture();
        service.Results.Enqueue(new(OperationOutcome.Confirmed, true, "/dir/0"));
        service.Results.Enqueue(new(OperationOutcome.Partial, Error: new(ErrorCode.Conflict, "fixture")));
        service.Results.Enqueue(new(OperationOutcome.Partial, Error: new(ErrorCode.InvalidRequest, "fixture")));
        service.Results.Enqueue(new(OperationOutcome.Confirmed, false, "/dir/3"));
        using var controller = await OpenAsync(service);
        var result = await controller.RestoreBatchAsync(service.Rows, FileConflictPolicy.Skip, Token);
        Assert.Equal([RestoreStatus.Skipped, RestoreStatus.Conflict, RestoreStatus.Failed, RestoreStatus.Restored],
            result.Select(row => row.Status));
        Assert.Equal(3, controller.Items.Count);
        Assert.Equal(4, service.Requests.Count);
    }

    [Fact]
    public async Task ReplaceNeverOverwritesEarlierMemberOfTheSameBatch()
    {
        var service = new Fixture();
        service.Rows[1] = service.Rows[1] with { DisplayPath = "/DIR/0" };
        using var controller = await OpenAsync(service);
        var result = await controller.RestoreBatchAsync(service.Rows, FileConflictPolicy.Replace, Token);
        Assert.All(result, row => Assert.Equal(RestoreStatus.NotSent, row.Status));
        Assert.Empty(service.Requests);
    }

    [Fact]
    public async Task SessionSwitchPreventsRemainingDispatches()
    {
        var service = new Fixture();
        using var controller = await OpenAsync(service);
        service.Results.Enqueue(new(OperationOutcome.Confirmed, false, "/dir/0"));
        service.OnRestore = () => controller.SetContext(service, service, Session with { Id = Guid.NewGuid() });
        var result = await controller.RestoreBatchAsync(service.Rows, FileConflictPolicy.Fail, Token);
        Assert.Equal("0", Assert.Single(service.Requests));
        Assert.All(result.Skip(1), row => Assert.Equal(RestoreStatus.NotSent, row.Status));
    }

    private static async Task<TrashListController> OpenAsync(Fixture service)
    {
        var controller = new TrashListController();
        controller.SetContext(service, service, Session);
        await controller.RefreshAsync(Token);
        return controller;
    }

    private sealed class Fixture : ITrashService, IOperationHistoryService
    {
        internal TrashItem[] Rows { get; } = Enumerable.Range(0, 4).Select(index => new TrashItem(
            new(Session.Account, index.ToString(System.Globalization.CultureInfo.InvariantCulture)),
            Session.Account.ServerUserId, "/dir/" + index, "available", false, 5, "accurate")).ToArray();
        internal Queue<TrashRestoreResult> Results { get; } = new();
        internal List<string> Requests { get; } = [];
        internal Action? OnRestore { get; set; }
        public Task<IReadOnlyList<TrashItem>> ListTrashAsync(AccountKey account, CancellationToken cancellationToken) =>
            Task.FromResult<IReadOnlyList<TrashItem>>(Rows);
        public Task<TrashRestoreResult> RestoreTrashAsync(TrashItemRef item, FileConflictPolicy conflict, CancellationToken cancellationToken)
        {
            Requests.Add(item.Id);
            OnRestore?.Invoke();
            return Task.FromResult(Results.Dequeue());
        }
        public Task<OperationPage> ListOperationsAsync(AccountKey account, string? cursor, int limit, CancellationToken cancellationToken) =>
            Task.FromResult(new OperationPage([], null));
        public Task<OperationReconciliation> ReconcileAsync(OperationRef operation, CancellationToken cancellationToken) => throw new InvalidOperationException();
    }
}
