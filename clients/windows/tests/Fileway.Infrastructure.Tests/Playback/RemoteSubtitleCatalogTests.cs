using Fileway.App.MediaSurfaces;
using Fileway.Core.Contracts;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class RemoteSubtitleCatalogTests
{
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "test");

    private static RemoteFile File(string name, string parent = "", string? type = null) =>
        new(new RemoteResourceRef(Account, parent + "/" + name, name, "/显示目录/" + name), false, 1024, null, type);

    [Theory]
    [InlineData(49, "")]
    [InlineData(50, "/%E5%89%A7")]
    [InlineData(51, "")]
    [InlineData(120, "/%E5%89%A7")]
    public async Task RootAndSubdirectoryUseOneFullVideoOrder(int current, string parent)
    {
        var videos = Enumerable.Range(1, 120).Reverse().Select(i => File($"E{i}.mkv", parent)).ToArray();
        var source = new Repository([File("E1.mp3", parent, "audio"), File("E1.wav", parent),
            File("E2.mkv", parent) with { IsDirectory = true }, .. videos, videos[0]]);
        var catalog = new RemoteSubtitleCatalog(source);
        var origin = videos[120 - current].Resource;
        var options = await catalog.ListEpisodesAsync(origin, TestContext.Current.CancellationToken);
        Assert.Equal(120, options.Count);
        Assert.Same(origin, Assert.Single(options, item => item.IsCurrent).Resource);
        Assert.True(options[current - 1].IsCurrent);
        Assert.Equal($"E{current - 1}.mkv", options[current - 2].Resource.DisplayName);
        Assert.Equal(current == 120 ? null : options[current].Resource,
            await catalog.FindNextVideoAsync(origin, TestContext.Current.CancellationToken));
        Assert.Equal(parent.Length == 0 ? "/" : parent, source.Parent);
    }

    [Fact]
    public async Task SameNameAndLanguageSuffixBeatPrefixAcrossPages()
    {
        var origin = File("E1.mkv").Resource with { WirePath = "/%451.mkv" };
        var source = new Repository([.. Enumerable.Range(10, 100).Select(i => File($"E{i}.srt")),
            File("E1.idx"), File("E1.sub"), File("E1other.ass"), File("E1.zh-Hans.SUP"), File("E1.en.srt"),
            File("E1.cut2.ass"), File("E1.5.srt"), File("E1.trailer.srt"),
            .. LocalSubtitlePolicy.Extensions.Select(ext => File("E1" + ext))]);
        var options = await new RemoteSubtitleCatalog(source).ListAsync(origin, TestContext.Current.CancellationToken);
        int exact = LocalSubtitlePolicy.Extensions.Count;
        Assert.Equal(106 + exact, options.Count);
        Assert.All(options.Take(exact), item => Assert.Equal("E1", Path.GetFileNameWithoutExtension(item.Resource.DisplayName)));
        Assert.Equal("E1.en.srt", options[exact].Resource.DisplayName);
        Assert.Equal("E1.zh-Hans.SUP", options[exact + 1].Resource.DisplayName);
        Assert.Contains(options, item => item.Resource.DisplayName == "E10.srt");
    }

    [Fact]
    public async Task MissingEpisodesAreSkippedAndDifferentAccountsAreExcluded()
    {
        var origin = File("E2.mp4");
        var foreign = File("E3.mp4");
        foreign = foreign with { Resource = foreign.Resource with { Account = Account with { SourceRevision = Guid.NewGuid() } } };
        var video = File("E10.unknown", type: "video");
        var catalog = new RemoteSubtitleCatalog(new Repository([foreign, video, origin]));
        Assert.Equal(video.Resource, await catalog.FindNextVideoAsync(origin.Resource, TestContext.Current.CancellationToken));
        Assert.Null(await catalog.FindNextVideoAsync(File("missing.mkv").Resource, TestContext.Current.CancellationToken));
    }

    [Fact]
    public async Task RepeatedCursorFailsInsteadOfPublishingTruncatedList()
    {
        var catalog = new RemoteSubtitleCatalog(new Repository([File("E1.mp4")], repeat: true));
        var error = await Assert.ThrowsAsync<FilewayException>(() =>
            catalog.ListEpisodesAsync(File("E1.mp4").Resource, TestContext.Current.CancellationToken));
        Assert.Equal(ErrorCode.ProtocolMismatch, error.Error.Code);
    }

    [Fact]
    public void NaturalOrderHandlesPaddingCaseAndUnboundedDigits()
    {
        string huge = new('9', 100);
        string[] names = ["E02-2", "e2-10", "E2-2", "E1", "E" + huge, "E10", "E2-1"];
        Array.Sort(names, NaturalNameComparer.Instance);
        Assert.Equal(["E1", "E2-1", "E2-2", "E02-2", "e2-10", "E10", "E" + huge], names);
    }

    private sealed class Repository(RemoteFile[] files, bool repeat = false) : IFileRepository
    {
        internal string? Parent { get; private set; }
        public Task<DirectoryPage> ListAsync(RemoteResourceRef directory, DirectoryQuery query, CancellationToken cancellationToken)
        {
            Parent = directory.WirePath;
            int start = query.Cursor is null ? 0 : int.Parse(query.Cursor, System.Globalization.CultureInfo.InvariantCulture);
            string? next = repeat ? "0" : start + 23 < files.Length ? (start + 23).ToString(System.Globalization.CultureInfo.InvariantCulture) : null;
            return Task.FromResult(new DirectoryPage(directory, files.Skip(start).Take(23).ToArray(), next, null));
        }

        public Task<RemoteResourceRef> GetRootAsync(ConnectionSession session, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<RemoteFile> GetAsync(RemoteResourceRef resource, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> CreateDirectoryAsync(RemoteResourceRef parent, string name, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> RenameAsync(RemoteResourceRef resource, string name, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<FileOperationResult> TrashAsync(IReadOnlyList<RemoteResourceRef> resources, CancellationToken cancellationToken) => throw new NotSupportedException();
    }
}
