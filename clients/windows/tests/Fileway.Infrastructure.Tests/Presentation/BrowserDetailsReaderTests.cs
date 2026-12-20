using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Presentation;

public sealed class BrowserDetailsReaderTests
{
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "fixture");
    private static readonly RemoteResourceRef Root = new(Account, "/", "root", "/");
    private static readonly RemoteResourceRef Child = new(Account, "/one%20two", "one two", "/one two");
    private static readonly DateTimeOffset Modified = DateTimeOffset.UnixEpoch.AddDays(3);
    private static readonly DateTimeOffset Created = DateTimeOffset.UnixEpoch.AddDays(1);

    private static BrowserDetailsTarget Target(Repository files, RemoteFile? entry = null) =>
        new(files, Guid.NewGuid(), new(false, false, false, false, false, false), 1, 1, entry?.Resource ?? Root, entry);

    [Fact]
    public async Task DirectoryUsesItsOwnDatesAndOnlyWalksWhenRequested()
    {
        var files = new Repository();
        using var reader = new BrowserDetailsReader();
        var root = Target(files);
        await reader.BindAsync(root, TestContext.Current.CancellationToken);
        await reader.BindAsync(root with { }, TestContext.Current.CancellationToken);
        Assert.Same(Root, Assert.Single(files.Reads));
        Assert.Equal(Created, reader.Created);
        Assert.Equal(Modified, reader.Modified);
        var selected = Target(files, new(Child, true, 4096, Modified.AddDays(2)));
        var pending = reader.BindAsync(selected, TestContext.Current.CancellationToken);
        Assert.Null(reader.Modified);
        Assert.Null(reader.FileSize);
        await pending;
        Assert.Equal(Modified, reader.Modified);
        Assert.Empty(files.Walks);
        Assert.Null(reader.Statistics);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        Assert.Same(Child, Assert.Single(files.Walks).Resource);
        Assert.Equal(new DirectoryStatistics(3, 2, 1234), reader.Statistics);
        await reader.BindAsync(root, TestContext.Current.CancellationToken);
        Assert.Null(reader.Statistics);
        Assert.Single(files.Walks);
    }

    [Fact]
    public async Task MissingBirthTimeStaysUnknownAndAFileNeverWalks()
    {
        var file = new RemoteFile(Child, false, 0, Modified);
        var files = new Repository { Metadata = _ => Task.FromResult(file) };
        using var reader = new BrowserDetailsReader();
        await reader.BindAsync(Target(files, file), TestContext.Current.CancellationToken);
        Assert.Null(reader.Created);
        Assert.Equal(Modified, reader.Modified);
        Assert.Equal(0, reader.FileSize);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        Assert.Empty(files.Walks);
        await reader.BindAsync(Target(files, file with { Created = Created }), TestContext.Current.CancellationToken);
        Assert.Single(files.Reads);
        Assert.Equal(Created, reader.Created);
    }

    [Fact]
    public async Task CancelThenRetrySerializesEvenIfTheBackendIgnoresCancellation()
    {
        var first = new TaskCompletionSource<DirectoryStatistics>(TaskCreationOptions.RunContinuationsAsynchronously);
        var files = new Repository { Walk = () => first.Task };
        using var reader = new BrowserDetailsReader();
        await reader.BindAsync(Target(files), TestContext.Current.CancellationToken);
        var canceled = reader.CalculateAsync(TestContext.Current.CancellationToken);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        reader.CancelCalculation();
        Assert.True(Assert.Single(files.Walks).Token.IsCancellationRequested);
        Assert.Equal(ErrorCode.Canceled, reader.StatisticsError);
        Assert.Null(reader.Statistics);
        files.Walk = () => Task.FromResult(new DirectoryStatistics(0, 0, 0));
        var retry = reader.CalculateAsync(TestContext.Current.CancellationToken);
        Assert.Single(files.Walks);
        first.SetResult(new(10, 5, 1000));
        await Task.WhenAll(canceled, retry);
        Assert.Equal(2, files.Walks.Count);
        Assert.Equal(new DirectoryStatistics(0, 0, 0), reader.Statistics);
        Assert.Null(reader.StatisticsError);
    }

    [Fact]
    public async Task NewPermissionsSessionSelectionOrClosureRetireTheWalkWithoutRestartingIt()
    {
        var files = new Repository();
        var target = Target(files);
        foreach (var next in new BrowserDetailsTarget?[]
        {
            target with { Permissions = target.Permissions with { Download = true } },
            target with { Session = Guid.NewGuid() },
            target with { Navigation = 2 },
            target with { Generation = 2 },
            target with { Resource = Root with { Account = Account with { ServerUserId = "other" } } },
            Target(files, new(Child, true, 0, null)),
            null,
        })
        {
            using var reader = new BrowserDetailsReader();
            var stale = new TaskCompletionSource<DirectoryStatistics>(TaskCreationOptions.RunContinuationsAsynchronously);
            files.Walk = () => stale.Task;
            var read = reader.BindAsync(target, TestContext.Current.CancellationToken);
            var calculation = reader.CalculateAsync(TestContext.Current.CancellationToken);
            var switched = reader.BindAsync(next, TestContext.Current.CancellationToken);
            Assert.True(files.Walks[^1].Token.IsCancellationRequested);
            stale.SetResult(new(99, 9, 999));
            await Task.WhenAll(read, calculation, switched);
            Assert.Null(reader.Statistics);
            Assert.False(reader.Calculating);
            Assert.Null(reader.StatisticsError);
        }
        Assert.Equal(7, files.Walks.Count);
    }

    [Fact]
    public async Task ReplacedMetadataCannotReturnAfterTheSameFolderIsReopened()
    {
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var late = new TaskCompletionSource<RemoteFile>(TaskCreationOptions.RunContinuationsAsynchronously);
        var first = true;
        var files = new Repository
        {
            Metadata = resource =>
            {
                if (!first) return Task.FromResult(new RemoteFile(resource, true, 0, Modified));
                first = false;
                started.SetResult();
                return late.Task;
            },
        };
        using var reader = new BrowserDetailsReader();
        var target = Target(files);
        var original = reader.BindAsync(target, TestContext.Current.CancellationToken);
        await started.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);
        await reader.BindAsync(null, TestContext.Current.CancellationToken);
        var reopened = reader.BindAsync(target, TestContext.Current.CancellationToken);
        late.SetResult(new(Root, true, 0, Modified.AddDays(2), Created: Created));
        await Task.WhenAll(original, reopened);
        Assert.Null(reader.Created);
        Assert.Equal(Modified, reader.Modified);
        Assert.Empty(files.Walks);
    }

    [Fact]
    public async Task MismatchedMetadataRetiresTheWalkAndCannotSupplyDates()
    {
        var files = new Repository { Metadata = _ => Task.FromResult(new RemoteFile(Child, true, 0, Modified, Created: Created)) };
        using var reader = new BrowserDetailsReader();
        var read = reader.BindAsync(Target(files), TestContext.Current.CancellationToken);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        await read;
        Assert.Null(reader.Created);
        Assert.Null(reader.Modified);
        Assert.Null(reader.Statistics);
        Assert.False(reader.CanCalculate);
    }

    [Fact]
    public async Task DetachedWindowRefreshReusesTheExactRowAndRejectsStaleResults()
    {
        var files = new Repository();
        using var reader = new BrowserDetailsReader();
        var target = Target(files, new(Child, true, 0, null));
        await reader.BindAsync(target, TestContext.Current.CancellationToken);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        var updated = new RemoteFile(Child, true, 4096, Modified.AddDays(1));
        Assert.False(reader.ApplyRefresh(target, updated with { Resource = Root }));
        Assert.True(reader.ApplyRefresh(target, updated));
        Assert.False(reader.ApplyRefresh(target, updated));
        await reader.BindAsync(target with { Entry = updated }, TestContext.Current.CancellationToken);
        Assert.Single(files.Reads);
        Assert.Equal(updated.Modified, reader.Modified);
        Assert.Null(reader.Statistics);
        Assert.Null(reader.Created);
    }

    [Fact]
    public async Task FailedCalculationIsNotAnEmptyDirectoryAndMayBeRetried()
    {
        var files = new Repository { Walk = () => throw new FilewayException(new(ErrorCode.ResponseTooLarge, "")) };
        using var reader = new BrowserDetailsReader();
        await reader.BindAsync(Target(files), TestContext.Current.CancellationToken);
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        Assert.Equal(ErrorCode.ResponseTooLarge, reader.StatisticsError);
        Assert.Null(reader.Statistics);
        files.Walk = () => Task.FromResult(new DirectoryStatistics(8, 3, 500));
        await reader.CalculateAsync(TestContext.Current.CancellationToken);
        Assert.Null(reader.StatisticsError);
        Assert.Equal(500, reader.Statistics?.Bytes);
    }

    private sealed class Repository : IFileRepository, IDirectoryStatisticsService
    {
        internal List<RemoteResourceRef> Reads { get; } = [];
        internal List<(RemoteResourceRef Resource, CancellationToken Token)> Walks { get; } = [];
        internal Func<RemoteResourceRef, Task<RemoteFile>> Metadata { get; init; } =
            resource => Task.FromResult(new RemoteFile(resource, true, 4096, Modified, Created: Created));
        internal Func<Task<DirectoryStatistics>> Walk { get; set; } = () => Task.FromResult(new DirectoryStatistics(3, 2, 1234));

        public Task<RemoteFile> GetAsync(RemoteResourceRef resource, CancellationToken cancellationToken)
        {
            Reads.Add(resource);
            return Metadata(resource);
        }

        public Task<DirectoryStatistics> ReadDirectoryStatisticsAsync(RemoteResourceRef directory, CancellationToken cancellationToken)
        {
            Walks.Add((directory, cancellationToken));
            return Walk();
        }

        public Task<RemoteResourceRef> GetRootAsync(ConnectionSession session, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<DirectoryPage> ListAsync(RemoteResourceRef directory, DirectoryQuery query, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> CreateDirectoryAsync(RemoteResourceRef parent, string name, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> RenameAsync(RemoteResourceRef resource, string name, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> TrashAsync(IReadOnlyList<RemoteResourceRef> resources, CancellationToken cancellationToken) => throw new NotSupportedException();
    }
}
