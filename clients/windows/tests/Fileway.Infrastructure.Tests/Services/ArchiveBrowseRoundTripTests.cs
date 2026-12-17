using System.IO.Compression;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class ArchiveBrowseRoundTripTests
{
    private const string ArchivePath = "/archive-fixture.zip";
    private const string Readme = "旅行资料/说明.txt";
    private const string Existing = "旅行资料/保留.txt";
    private const string Unselected = "不解压.txt";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task SelectedEntriesUseRealZipReaderAndKeepExistingFiles()
    {
        byte[] archiveBytes = FixtureZip();
        await using var raw = new HttpFixture(request =>
            request is { Method: "GET", Target: ArchivePath }
                ? new FixtureResponse(200, archiveBytes, "application/zip")
                : new FixtureResponse(404, []));
        await using var host = ZipHost(raw, archiveBytes.Length);
        await using var services = new FilewayClientServices(host);
        var resource = await ConnectAsync(services);

        var output = Directory.CreateTempSubdirectory("fileway-archive-roundtrip-");
        try
        {
            await using IArchiveBrowseSession session = await ((IArchiveBrowseService)services).OpenAsync(resource, Token);
            Assert.Same(resource, session.Archive);
            Assert.Collection(session.Entries,
                entry => { Assert.Equal("旅行资料/", entry.FullName); Assert.True(entry.IsDirectory); },
                entry => Assert.Equal(Readme, entry.FullName),
                entry => Assert.Equal(Existing, entry.FullName),
                entry => Assert.Equal(Unselected, entry.FullName));
            var selected = session.Entries.Single(entry => entry.FullName == Readme);
            var existing = session.Entries.Single(entry => entry.FullName == Existing);

            var preview = await session.ReadEntryAsync(selected.Index, 1024, Token);
            Assert.Equal(Readme, preview.FullName);
            Assert.Equal("中文说明\r\n第二行\r\n"u8.ToArray(), preview.Bytes);

            var existingPath = Path.Combine(output.FullName, "旅行资料", "保留.txt");
            Directory.CreateDirectory(Path.GetDirectoryName(existingPath)!);
            await File.WriteAllBytesAsync(existingPath, "original local bytes"u8.ToArray(), Token);
            var progress = new CollectingProgress();
            var result = await session.ExtractAsync([selected.Index, existing.Index], output.FullName, Token, progress);

            Assert.Equal((1, 1, 0), (result.Extracted, result.Skipped, result.Failed));
            Assert.Collection(result.Items,
                item => { Assert.Equal(Readme, item.FullName); Assert.Equal(ArchiveExtractOutcome.Extracted, item.Outcome); },
                item => { Assert.Equal(Existing, item.FullName); Assert.Equal(ArchiveExtractOutcome.Skipped, item.Outcome); });
            Assert.Equal(result.Items, progress.Items);
            var written = await File.ReadAllBytesAsync(Path.Combine(output.FullName, "旅行资料", "说明.txt"), Token);
            Assert.Equal(preview.Bytes, written);
            Assert.Equal("original local bytes"u8.ToArray(), await File.ReadAllBytesAsync(existingPath, Token));
            Assert.False(File.Exists(Path.Combine(output.FullName, Unselected)));
            Assert.False(Directory.EnumerateFiles(output.FullName, ".fileway-archive-*.partial", SearchOption.AllDirectories).Any());

            var repeated = await session.ExtractAsync([selected.Index, existing.Index], output.FullName, Token);
            Assert.Equal((0, 2, 0), (repeated.Extracted, repeated.Skipped, repeated.Failed));
            Assert.Equal(preview.Bytes, await File.ReadAllBytesAsync(Path.Combine(output.FullName, "旅行资料", "说明.txt"), Token));
            Assert.Equal(1, raw.Count);
            Assert.True(raw.Seen.Reader.TryRead(out var request));
            Assert.Equal(("GET", ArchivePath), (request.Method, request.Target));
            Assert.DoesNotContain(host.Calls, call => call.Safety == HostCallSafety.Mutation);
        }
        finally { DeleteOutput(output); }
        Assert.Contains(host.Calls, call => call.Operation == "revoke");
    }

    [Fact]
    public async Task PreviewBudgetAndCanceledExtractionDoNotPublishFiles()
    {
        byte[] archiveBytes = FixtureZip();
        await using var raw = new HttpFixture(_ => new FixtureResponse(200, archiveBytes, "application/zip"));
        await using var host = ZipHost(raw, archiveBytes.Length);
        await using var services = new FilewayClientServices(host);
        var resource = await ConnectAsync(services);
        var output = Directory.CreateTempSubdirectory("fileway-archive-roundtrip-");
        try
        {
            await using var session = await ((IArchiveBrowseService)services).OpenAsync(resource, Token);
            var selected = session.Entries.Single(entry => entry.FullName == Readme);
            var denied = await Assert.ThrowsAsync<FilewayException>(() => session.ReadEntryAsync(selected.Index, 1, Token));
            Assert.Equal(ErrorCode.ResponseTooLarge, denied.Error.Code);
            using var canceled = new CancellationTokenSource();
            canceled.Cancel();
            var destination = Path.Combine(output.FullName, "not-created");
            var progress = new CollectingProgress();
            await Assert.ThrowsAnyAsync<OperationCanceledException>(
                () => session.ExtractAsync([selected.Index], destination, canceled.Token, progress));
            Assert.False(Directory.Exists(destination));
            Assert.Empty(progress.Items);
            Assert.Equal(1, raw.Count);
        }
        finally { DeleteOutput(output); }
    }

    private static void DeleteOutput(DirectoryInfo output)
    {
        var temp = Path.TrimEndingDirectorySeparator(Path.GetFullPath(Path.GetTempPath()));
        var resolved = Path.GetFullPath(output.FullName);
        if (!Path.GetDirectoryName(resolved)!.Equals(temp, StringComparison.OrdinalIgnoreCase) ||
            !Path.GetFileName(resolved).StartsWith("fileway-archive-roundtrip-", StringComparison.Ordinal))
            throw new InvalidOperationException("Only delete the test's direct temporary child directory.");
        output.Delete(recursive: true);
    }

    private static async Task<RemoteResourceRef> ConnectAsync(FilewayClientServices services)
    {
        var session = await services.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        return new RemoteResourceRef(session.Account, ArchivePath, "旅行档案.zip", ArchivePath);
    }

    private static CoreReadHost ZipHost(HttpFixture raw, int length) => new()
    {
        Dispatch = (call, _) => Task.FromResult(call.Operation switch
        {
            "lease" => (object)(raw.BaseUrl + ArchivePath),
            "revoke" => new { },
            "request" when CoreReadHost.Endpoint(call).StartsWith("/api/resources" + ArchivePath, StringComparison.Ordinal)
                => CoreReadHost.Http(CoreReadHost.Metadata(ArchivePath, size: length)),
            _ => throw new InvalidOperationException("Unexpected archive test host call."),
        }),
    };

    private static byte[] FixtureZip()
    {
        using var stream = new MemoryStream();
        using (var zip = new ZipArchive(stream, ZipArchiveMode.Create, leaveOpen: true))
        {
            zip.CreateEntry("旅行资料/");
            WriteEntry(zip, Readme, "中文说明\r\n第二行\r\n"u8);
            WriteEntry(zip, Existing, "archive payload must not replace local file"u8);
            WriteEntry(zip, Unselected, "omit this file"u8);
        }
        return stream.ToArray();
    }

    private static void WriteEntry(ZipArchive zip, string name, ReadOnlySpan<byte> bytes)
    {
        using var stream = zip.CreateEntry(name, CompressionLevel.SmallestSize).Open();
        stream.Write(bytes);
    }

    private sealed class CollectingProgress : IProgress<ArchiveExtractItem>
    {
        internal List<ArchiveExtractItem> Items { get; } = [];
        public void Report(ArchiveExtractItem value) => Items.Add(value);
    }
}
