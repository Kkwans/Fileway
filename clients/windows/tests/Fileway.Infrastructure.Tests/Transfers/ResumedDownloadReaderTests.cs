using System.Collections.Concurrent;
using System.Net;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Persistence;
using Fileway.Infrastructure.Transfers;

namespace Fileway.Infrastructure.Tests.Transfers;

public sealed class ResumedDownloadReaderTests
{
    private const string Version = "fixture-fixed-version";
    private static readonly DateTimeOffset Modified = new(2026, 10, 20, 0, 0, 0, TimeSpan.Zero);
    private static readonly byte[] Content = [1, 2, 3, 4, 5, 6];
    private static readonly TimeSpan Limit = TimeSpan.FromSeconds(10);
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task RestartCreatesNewReaderOnlyAfterTruncationAndMatchingSourceObservation()
    {
        var f = await Fixture.CreateAsync();
        await using (var stopped = f.Start())
        {
            var previous = await Assert.ThrowsAsync<FilewayException>(() => stopped.AcquireReadLeaseAsync(f.Reference, Token));
            Assert.Equal(ErrorCode.SourceChanged, previous.Error.Code);
        }
        await using var runner = f.Start();
        var resumed = runner.ResumeAsync(f.Reference, Token);
        Task<IDownloadReadLease>? pending = null;
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            Assert.Equal(new byte[] { 1, 2 }, f.Destination.Bytes);
            var current = await f.ReadAsync();
            Assert.Equal(f.Stopped.Generation + 1, current.Generation);
            Assert.Equal(2, current.Checkpoint.ConfirmedOffset);
            Assert.NotEqual(f.StoppedRun, current.Run);
            pending = RequestReaderAsync(runner, f.Reference);
            using (var canceled = CancellationTokenSource.CreateLinkedTokenSource(Token))
            {
                var probe = runner.AcquireReadLeaseAsync(f.Reference, canceled.Token);
                await canceled.CancelAsync();
                var error = await Assert.ThrowsAsync<FilewayException>(() => probe.WaitAsync(Limit, Token));
                Assert.Equal(ErrorCode.Canceled, error.Error.Code);
            }
            Assert.False(pending.IsCompleted);
            Assert.Empty(f.Destination.Readers);
            f.ReleaseMetadata.TrySetResult();
            await f.LeaseEntered.Task.WaitAsync(Limit, Token);
            await using var reader = await pending.WaitAsync(Limit, Token);
            Assert.Equal(current.Run, reader.Run);
            Assert.Equal(2, reader.ReadablePrefixBytes);
            var buffer = new byte[2];
            Assert.Equal(2, await reader.ReadAsync(0, buffer, Token));
            Assert.Equal(new byte[] { 1, 2 }, buffer);
            f.ReleaseLease.TrySetResult();
            var final = await resumed.WaitAsync(Limit, Token);
            Assert.Equal(TransferPhase.Completed, final.Checkpoint.Phase);
            Assert.Equal("bytes=2-5", Assert.Single(f.Http.Ranges));
            Assert.Equal(Content, f.Destination.Bytes);
            Assert.Equal(Content.Length, reader.ReadablePrefixBytes);
            Assert.Equal(0, await reader.ReadAsync(Content.Length, buffer, Token));
        }
        finally { f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult(); }
    }

    [Theory]
    [InlineData(0)]
    [InlineData(2)]
    public async Task ResumeReportsExactlyTheConfirmedCumulativeBaselineBeforeAnyNewBody(int retained)
    {
        var f = await Fixture.CreateAsync(retained);
        await using var runner = f.Start();
        var received = new TaskCompletionSource<DownloadTaskProgress>(TaskCreationOptions.RunContinuationsAsynchronously);
        var completeBytes = new TaskCompletionSource<DownloadTaskProgress>(TaskCreationOptions.RunContinuationsAsynchronously);
        runner.ProgressChanged += (_, sample) =>
        {
            if (sample.ReceivedBytes == Content.Length && sample.ConfirmedOffset == Content.Length)
                completeBytes.TrySetResult(sample);
            else received.TrySetResult(sample);
        };
        var resumed = runner.ResumeAsync(f.Reference, Token);
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            var initial = await received.Task.WaitAsync(Limit, Token);
            var running = await f.ReadAsync();
            Assert.Equal(TransferPhase.Running, running.Checkpoint.Phase);
            Assert.Equal(running.Run, initial.Run);
            Assert.Equal(f.Stopped.Generation + 1, initial.Run.Generation);
            Assert.Equal(retained, initial.ReceivedBytes);
            Assert.Equal(retained, initial.ConfirmedOffset);
            Assert.Equal(retained, f.Destination.Length);
            Assert.Equal(0, f.Destination.Writes);
            Assert.Empty(f.Http.Ranges);
            Assert.False(f.LeaseEntered.Task.IsCompleted);

            f.ReleaseMetadata.TrySetResult();
            f.ReleaseLease.TrySetResult();
            Assert.Equal(TransferPhase.Completed, (await resumed.WaitAsync(Limit, Token)).Checkpoint.Phase);
            var filled = await completeBytes.Task.WaitAsync(Limit, Token);
            Assert.Equal(initial.Run, filled.Run);
            Assert.Equal(Content.Length - retained, filled.ReceivedBytes - initial.ReceivedBytes);
            Assert.Equal(retained == 0 ? null : "bytes=2-5", Assert.Single(f.Http.Ranges));
        }
        finally { f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult(); }
    }

    [Fact]
    public async Task FailedResumeCheckpointSaveCannotPublishAnUnacceptedProgressSample()
    {
        var f = await Fixture.CreateAsync();
        await using var runner = f.Start(failFirstRunningSave: true);
        var samples = new ConcurrentQueue<DownloadTaskProgress>();
        runner.ProgressChanged += (_, sample) => samples.Enqueue(sample);

        var error = await Assert.ThrowsAsync<FilewayException>(() => runner.ResumeAsync(f.Reference, Token).WaitAsync(Limit, Token));
        Assert.Equal(ErrorCode.LocalStorageUnavailable, error.Error.Code);
        var stillDurable = await f.ReadAsync();
        Assert.Equal(f.Stopped.Checkpoint.ConfirmedOffset, stillDurable.Checkpoint.ConfirmedOffset);
        Assert.Equal(TransferPhase.Reconciling, stillDurable.Checkpoint.Phase);
        Assert.False(f.MetadataEntered.Task.IsCompleted);
        Assert.False(f.LeaseEntered.Task.IsCompleted);
        Assert.Empty(samples);
        Assert.Equal(0, f.Destination.Writes);
        Assert.Empty(f.Http.Ranges);
    }

    [Theory]
    [InlineData("version", ErrorCode.SourceChanged)]
    [InlineData("account", ErrorCode.InvalidRequest)]
    [InlineData("wire", ErrorCode.ProtocolMismatch)]
    [InlineData("modified", ErrorCode.SourceChanged)]
    [InlineData("length", ErrorCode.SourceChanged)]
    [InlineData("directory", ErrorCode.SourceChanged)]
    public async Task BadResumedSourceNeverCreatesReaderOrAppendRequest(string field, ErrorCode expected)
    {
        var f = await Fixture.CreateAsync();
        f.AlterMetadata = source => field switch
        {
            "version" => source with { Resource = source.Resource with { SourceVersion = "other-version" } },
            "account" => source with { Resource = source.Resource with { Account = source.Resource.Account with { ServerUserId = "other" } } },
            "wire" => source with { Resource = source.Resource with { WirePath = "/other.mp4" } },
            "modified" => source with { Modified = Modified.AddSeconds(1) },
            "length" => source with { Size = Content.Length + 1 },
            "directory" => source with { IsDirectory = true },
            _ => throw new InvalidOperationException(),
        };
        await using var runner = f.Start();
        var resumed = runner.ResumeAsync(f.Reference, Token);
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            var pending = RequestReaderAsync(runner, f.Reference);
            f.ReleaseMetadata.TrySetResult();
            var result = await resumed.WaitAsync(Limit, Token);
            Assert.Equal(expected, Assert.IsType<ErrorInfo>(result.Checkpoint.Error).Code);
            await Assert.ThrowsAsync<FilewayException>(() => pending.WaitAsync(Limit, Token));
            Assert.Empty(f.Destination.Readers);
            Assert.Empty(f.Http.Ranges);
            Assert.False(f.LeaseEntered.Task.IsCompleted);
            Assert.Equal(0, f.Destination.Writes);
        }
        finally { f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult(); }
    }

    [Fact]
    public async Task MissingConditionalCapabilityDoesNotTouchTheLocalPrefixOrAcquireAReader()
    {
        var f = await Fixture.CreateAsync();
        f.Conditional = false;
        await using var runner = f.Start();
        var resumed = await runner.ResumeAsync(f.Reference, Token).WaitAsync(Limit, Token);
        Assert.Equal(ErrorCode.CapabilityMissing, Assert.IsType<ErrorInfo>(resumed.Checkpoint.Error).Code);
        await Assert.ThrowsAsync<FilewayException>(() => runner.AcquireReadLeaseAsync(f.Reference, Token));
        Assert.Equal(0, f.Destination.Truncates);
        Assert.Empty(f.Destination.Readers);
        Assert.Empty(f.Http.Ranges);
    }

    [Fact]
    public async Task DurableCancelWhileSourceCheckIsWaitingNeverCreatesAReader()
    {
        var f = await Fixture.CreateAsync();
        await using var runner = f.Start();
        var resumed = runner.ResumeAsync(f.Reference, Token);
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            var current = await f.ReadAsync();
            await f.Store.SetTransferIntentAsync(f.Reference, current.Revision, TransferIntent.Cancel, Token);
            var pending = RequestReaderAsync(runner, f.Reference);
            f.ReleaseMetadata.TrySetResult();
            Assert.Equal(TransferPhase.Canceled, (await resumed.WaitAsync(Limit, Token)).Checkpoint.Phase);
            await Assert.ThrowsAsync<FilewayException>(() => pending.WaitAsync(Limit, Token));
            Assert.Empty(f.Destination.Readers);
            Assert.Empty(f.Http.Ranges);
            Assert.False(f.LeaseEntered.Task.IsCompleted);
        }
        finally { f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult(); }
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task ResumeReaderCapturedAfterDurableAuthorityChangedIsReleasedWithoutAdmission(bool changeGeneration)
    {
        var f = await Fixture.CreateAsync();
        var acquireEntered = Signal();
        var releaseAcquire = Signal();
        f.Destination.BeforeAcquire = () => { acquireEntered.TrySetResult(); return releaseAcquire.Task; };
        await using var runner = f.Start();
        var resumed = runner.ResumeAsync(f.Reference, Token);
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            f.ReleaseMetadata.TrySetResult();
            await f.LeaseEntered.Task.WaitAsync(Limit, Token);
            var acquiring = RequestReaderAsync(runner, f.Reference);
            await acquireEntered.Task.WaitAsync(Limit, Token);
            var current = await f.ReadAsync();
            if (changeGeneration)
                await f.Store.ClaimTransferAsync(f.Reference, current.Revision, Guid.NewGuid(), recovery: true, Token);
            else
                await f.Store.SetTransferIntentAsync(f.Reference, current.Revision, TransferIntent.Cancel, Token);
            releaseAcquire.TrySetResult();
            var error = await Assert.ThrowsAsync<FilewayException>(() => acquiring.WaitAsync(Limit, Token));
            Assert.Equal(ErrorCode.SourceChanged, error.Error.Code);
            Assert.Equal(1, Assert.Single(f.Destination.Readers).Disposals);
            Assert.Empty(f.Http.Ranges);
        }
        finally
        {
            releaseAcquire.TrySetResult(); f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult();
            // The simulated external re-claim can leave the intentionally displaced writer
            // with Conflict. This assertion concerns no read handoff, not writer recovery.
            try { await resumed.WaitAsync(Limit, Token); }
            catch (FilewayException error) when (changeGeneration && error.Error.Code == ErrorCode.Conflict) { }
        }
    }

    [Fact]
    public async Task OldGenerationReaderReturnedByDestinationIsNeverHandedOff()
    {
        var f = await Fixture.CreateAsync();
        f.Destination.ReturnRun = f.StoppedRun;
        await using var runner = f.Start();
        var resumed = runner.ResumeAsync(f.Reference, Token);
        try
        {
            await f.MetadataEntered.Task.WaitAsync(Limit, Token);
            f.ReleaseMetadata.TrySetResult();
            await f.LeaseEntered.Task.WaitAsync(Limit, Token);

            var error = await Assert.ThrowsAsync<FilewayException>(() =>
                RequestReaderAsync(runner, f.Reference).WaitAsync(Limit, Token));
            Assert.Equal(ErrorCode.ProtocolMismatch, error.Error.Code);
            var stale = Assert.Single(f.Destination.Readers);
            Assert.Equal(f.StoppedRun, stale.Run);
            Assert.Equal(1, stale.Disposals);
            Assert.Empty(f.Http.Ranges);

            f.Destination.ReturnRun = null;
            await using var fresh = await RequestReaderAsync(runner, f.Reference).WaitAsync(Limit, Token);
            Assert.NotEqual(stale.Run, fresh.Run);
            Assert.Equal(f.Stopped.Generation + 1, fresh.Run.Generation);
            f.ReleaseLease.TrySetResult();
            Assert.Equal(TransferPhase.Completed, (await resumed.WaitAsync(Limit, Token)).Checkpoint.Phase);
        }
        finally { f.ReleaseMetadata.TrySetResult(); f.ReleaseLease.TrySetResult(); }
    }

    private static async Task<IDownloadReadLease> RequestReaderAsync(FileDownloadRunner runner, TransferTaskRef task) =>
        await runner.AcquireReadLeaseAsync(task, Token);

    private static TaskCompletionSource Signal() => new(TaskCreationOptions.RunContinuationsAsynchronously);

    private sealed class Fixture : IDownloadSourceProvider, IConditionalDownloadSourceProvider, IDownloadDestinationProvider
    {
        private Fixture(InMemoryProfileStore store, TransferTaskRecord stopped, TransferRunToken stoppedRun)
        {
            Store = store; Stopped = stopped; StoppedRun = stoppedRun;
            Destination = new(stopped.Checkpoint.Files!);
        }
        internal InMemoryProfileStore Store { get; }
        internal TransferTaskRecord Stopped { get; }
        internal TransferRunToken StoppedRun { get; }
        internal TransferTaskRef Reference => Stopped.Plan.Reference;
        internal Destination Destination { get; }
        internal Handler Http { get; private set; } = null!;
        internal bool Conditional { get; set; } = true;
        internal TaskCompletionSource MetadataEntered { get; } = Signal();
        internal TaskCompletionSource ReleaseMetadata { get; } = Signal();
        internal TaskCompletionSource LeaseEntered { get; } = Signal();
        internal TaskCompletionSource ReleaseLease { get; } = Signal();
        internal Func<RemoteFile, RemoteFile>? AlterMetadata { get; set; }

        internal static async Task<Fixture> CreateAsync(int retained = 2)
        {
            var store = new InMemoryProfileStore();
            var saved = new SavedConnection(new(Guid.NewGuid(), Guid.NewGuid(), "fixture profile", new("https://fixture.invalid/"),
                NetworkMode.SystemNetwork, new(ProxyMode.Direct)), AuthenticationMode.Password, "fixture", "7", false, DateTimeOffset.UtcNow);
            await store.SaveAsync(saved, Token);
            var plan = new TransferPlan(new(saved.Account, Guid.NewGuid()), TransferDirection.Download,
                new(saved.Account, "/sample.mp4", "sample.mp4", "/sample.mp4"), @"C:\synthetic-download\sample.mp4");
            var created = await store.CreateTransferAsync(plan, Token);
            var booked = await store.ClaimTransferAsync(plan.Reference, created.Revision, Guid.NewGuid(), recovery: false, Token);
            var oldRun = booked.Run!.Value;
            var checkpoint = new TransferCheckpoint(TransferPhase.Running, new(Content.Length, Modified, Version), retained,
                Files: new(plan.LocalPath + ".owned-partial", "fixture:owned-partial"));
            var running = await store.SaveTransferCheckpointAsync(oldRun, booked.Revision, checkpoint, releaseRun: false, Token);
            var pausing = await store.SetTransferIntentAsync(plan.Reference, running.Revision, TransferIntent.Pause, Token);
            var stopped = await store.SaveTransferCheckpointAsync(oldRun, pausing.Revision, checkpoint with
            { Phase = TransferPhase.Paused }, releaseRun: true, Token);
            return new Fixture(store, stopped, oldRun);
        }

        internal async Task<TransferTaskRecord> ReadAsync() => Assert.IsType<TransferTaskRecord>(await Store.GetTransferAsync(Reference, Token));
        internal FileDownloadRunner Start(bool failFirstRunningSave = false) => new(
            failFirstRunningSave ? new RejectRunningSaveStore(Store) : Store, this, this, new LockProvider(),
            Http = new Handler((int)Stopped.Checkpoint.ConfirmedOffset!.Value),
            new FileDownloadRunnerOptions { ControlCallTimeout = Limit, RequestIdleTimeout = Limit, PersistenceTimeout = Limit, BufferSizeBytes = 4 });

        public bool CanUseConditionalDownload(RemoteResourceRef resource) => Conditional;
        public async Task<RemoteFile> PrepareConditionalDownloadAsync(RemoteResourceRef resource, CancellationToken token)
        {
            Assert.Equal(Stopped.Plan.Remote, resource);
            MetadataEntered.TrySetResult();
            // Model a metadata provider that only settles when explicitly released.
            await ReleaseMetadata.Task.WaitAsync(Limit, CancellationToken.None);
            var file = new RemoteFile(resource with { SourceVersion = Version }, false, Content.Length, Modified);
            return AlterMetadata?.Invoke(file) ?? file;
        }
        public async Task<IDownloadLease> AcquireConditionalDownloadAsync(ConditionalDownloadLeaseRequest request, CancellationToken token)
        {
            Assert.Equal(Version, request.SourceVersion);
            Assert.Equal(Version, request.Source.SourceVersion);
            LeaseEntered.TrySetResult();
            await ReleaseLease.Task.WaitAsync(Limit, token);
            return new Lease(request);
        }
        public Task<FileChecksumResult> CalculateConditionalDownloadChecksumAsync(ConditionalDownloadLeaseRequest request, CancellationToken token)
            => Task.FromResult(new FileChecksumResult(request.Source, ChecksumAlgorithm.Sha256, Hash(Content),
                ChecksumComparison.NotRequested, Content.Length, Modified));
        public Task<RemoteFile> PrepareDownloadAsync(RemoteResourceRef resource, CancellationToken token) => throw new NotSupportedException();
        public Task<IDownloadLease> AcquireDownloadAsync(DownloadLeaseRequest request, CancellationToken token) => throw new NotSupportedException();
        public Task<FileChecksumResult> CalculateDownloadChecksumAsync(DownloadLeaseRequest request, CancellationToken token) => throw new NotSupportedException();
        public Task<IDownloadDestination> CreateFreshAsync(string path, CancellationToken token) => throw new NotSupportedException();
        public Task<IDownloadDestination> OpenOwnedAsync(string path, TransferWorkFiles files, CancellationToken token) => throw new NotSupportedException();
        public Task<IDownloadDestination> OpenOwnedReadableAsync(string path, TransferWorkFiles files, CancellationToken token)
        {
            Assert.Equal(Stopped.Plan.LocalPath, path);
            Assert.Equal(Stopped.Checkpoint.Files, files);
            return Task.FromResult<IDownloadDestination>(Destination);
        }
    }

    private sealed class RejectRunningSaveStore(InMemoryProfileStore store) : ITransferTaskStore
    {
        public bool IsPersistent => store.IsPersistent;
        public Task<TransferTaskRecord> CreateTransferAsync(TransferPlan plan, CancellationToken token) =>
            store.CreateTransferAsync(plan, token);
        public Task<TransferTaskRecord?> GetTransferAsync(TransferTaskRef task, CancellationToken token) =>
            store.GetTransferAsync(task, token);
        public Task<TransferTaskPage> ListTransfersAsync(AccountKey account, string? cursor, int limit, CancellationToken token) =>
            store.ListTransfersAsync(account, cursor, limit, token);
        public Task<bool> HasProtectedTransfersAsync(AccountKey account, CancellationToken token) =>
            store.HasProtectedTransfersAsync(account, token);
        public Task<TransferTaskRecord> SetTransferIntentAsync(TransferTaskRef task, long revision, TransferIntent intent, CancellationToken token) =>
            store.SetTransferIntentAsync(task, revision, intent, token);
        public Task<TransferTaskRecord> ClaimTransferAsync(TransferTaskRef task, long revision, Guid runId, bool recovery, CancellationToken token) =>
            store.ClaimTransferAsync(task, revision, runId, recovery, token);
        public Task<TransferTaskRecord> SaveTransferCheckpointAsync(TransferRunToken run, long revision,
            TransferCheckpoint checkpoint, bool release, CancellationToken token) => checkpoint.Phase == TransferPhase.Running
            ? Task.FromException<TransferTaskRecord>(new FilewayException(new(ErrorCode.LocalStorageUnavailable, "fixture")))
            : store.SaveTransferCheckpointAsync(run, revision, checkpoint, release, token);
    }

    private static string Hash(byte[] value) => Convert.ToHexStringLower(SHA256.HashData(value));

    private sealed class Destination(TransferWorkFiles files) : IDownloadDestination, IReadableDownloadDestination
    {
        internal byte[] Bytes { get; private set; } = [1, 2, 99, 99];
        internal int Truncates { get; private set; }
        internal int Writes { get; private set; }
        internal Func<Task>? BeforeAcquire { get; set; }
        internal TransferRunToken? ReturnRun { get; set; }
        internal ConcurrentQueue<Reader> Readers { get; } = new();
        public TransferWorkFiles Files { get; private set; } = files;
        public bool IsPublished { get; private set; }
        public long Length => Bytes.Length;
        public Task WriteAsync(ReadOnlyMemory<byte> bytes, CancellationToken token)
        {
            Writes++;
            Bytes = [.. Bytes, .. bytes.Span];
            return Task.CompletedTask;
        }
        public Task TruncateAsync(long length, CancellationToken token)
        {
            Truncates++;
            Bytes = Bytes[..(int)length];
            return Task.CompletedTask;
        }
        public Task<long> FlushToDiskAsync(CancellationToken token) => Task.FromResult(Length);
        public Task<DownloadLocalFileHash> CalculateSha256Async(CancellationToken token) => Task.FromResult(new DownloadLocalFileHash(Length, Hash(Bytes)));
        public Task<string> PublishNoReplaceAsync(CancellationToken token)
        {
            IsPublished = true;
            var id = Files.PartialIdentity!;
            Files = Files with { PublishedFileIdentity = id };
            return Task.FromResult(id);
        }
        public Task DeleteOwnedPartialAsync(CancellationToken token) { Bytes = []; return Task.CompletedTask; }
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
        public async Task<IDownloadReadLease> AcquireReadLeaseAsync(TransferRunToken run, long total, CancellationToken token)
        {
            // A native lease can arrive after cancellation; the runner must release it.
            if (BeforeAcquire is { } before) await before().WaitAsync(Limit, CancellationToken.None);
            var reader = new Reader(this, ReturnRun ?? run, total);
            Readers.Enqueue(reader);
            return reader;
        }
        public Task RevokeReadersAsync(CancellationToken token)
        {
            foreach (var reader in Readers) reader.Revoked = true;
            return Task.CompletedTask;
        }
    }
    private sealed class Reader(Destination owner, TransferRunToken run, long total) : IDownloadReadLease
    {
        public TransferRunToken Run { get; } = run;
        public long TotalBytes { get; } = total;
        public long ReadablePrefixBytes => owner.Length;
        internal int Disposals { get; private set; }
        internal bool Revoked { get; set; }
        public ValueTask<int> ReadAsync(long offset, Memory<byte> buffer, CancellationToken token)
        {
            Assert.False(Revoked);
            var n = Math.Min(buffer.Length, (int)(owner.Length - offset));
            owner.Bytes.AsMemory((int)offset, n).CopyTo(buffer);
            return ValueTask.FromResult(n);
        }
        public ValueTask DisposeAsync() { Disposals++; return ValueTask.CompletedTask; }
    }
    private sealed class Handler(int retained) : HttpMessageHandler
    {
        internal ConcurrentQueue<string?> Ranges { get; } = new();
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            Ranges.Enqueue(request.Headers.Range?.ToString());
            var content = new ByteArrayContent(Content[retained..]);
            if (retained > 0) content.Headers.ContentRange = new ContentRangeHeaderValue(retained, Content.Length - 1, Content.Length);
            var response = new HttpResponseMessage(retained == 0 ? HttpStatusCode.OK : HttpStatusCode.PartialContent) { Content = content };
            response.Headers.Add("X-Fileway-Source-Version", Version);
            return Task.FromResult(response);
        }
    }
    private sealed class Lease(ConditionalDownloadLeaseRequest request) : IDownloadLease
    {
        public RemoteResourceRef Resource => request.Source;
        public Uri Address { get; } = new("http://127.0.0.1:32450/stream/synthetic");
        public long Length => request.Length;
        public string? SourceVersion => request.SourceVersion;
        public bool SupportsResume => false;
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
    }
    private sealed class LockProvider : ITransferExecutionLockProvider
    {
        public Task<ITransferExecutionLock> AcquireAsync(TransferTaskRef task, CancellationToken token)
            => Task.FromResult<ITransferExecutionLock>(new TransferLock(task));
    }
    private sealed class TransferLock(TransferTaskRef task) : ITransferExecutionLock
    {
        public TransferTaskRef Task => task;
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
    }
}
