using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Presentation;

public sealed class BrowserFolderHistoryTests
{
    private static readonly AccountKey User = new(Guid.NewGuid(), Guid.NewGuid(), "fixture");
    private static readonly ConnectionSession Session = new(Guid.NewGuid(), User, "Example",
        new(true, true, false, false, false, false), new());
    private static readonly RemoteResourceRef Root = Folder("/");
    private static readonly RemoteResourceRef Parent = Folder("/a");
    private static readonly RemoteResourceRef Child = Folder("/a/b");

    private static RemoteResourceRef Folder(string path) => new(User, path, "same label", path);
    private static RemoteFile File(string path) => new(Folder(path), false, 124, DateTimeOffset.UnixEpoch);

    private static BrowserFolderHistory.Visit Visit(RemoteResourceRef parent, params RemoteFile[] selected) =>
        BrowserFolderHistory.Capture(Session, Root, parent, [Root, parent], "camera", selected, selected.FirstOrDefault(),
            new BrowserPreferences(ViewMode: BrowserViewMode.Mosaic))!;

    [Fact]
    public void ReturnAndForwardKeepTheirOwnViewsFilterAndTrail()
    {
        var history = new BrowserFolderHistory();
        var trail = new List<RemoteResourceRef> { Root, Parent };
        var current = BrowserFolderHistory.Capture(Session, Root, Parent, trail, "first", [], null, new())!;
        history.Leave(current, Child);
        trail.Add(Child);
        var child = Visit(Child, File("/a/b/same"));
        Assert.NotNull(current);
        Assert.Equal("first", current.Filter);
        Assert.Same(current, history.Move(child, forward: false));
        Assert.Equal([Root, Parent], current.Trail);
        Assert.False(history.CanGoBack);
        Assert.True(history.CanGoForward);
        Assert.Same(child, history.Move(current, forward: true));
        Assert.Equal(BrowserViewMode.Mosaic, child.Preferences.ViewMode);
        Assert.Equal("camera", child.Filter);
        Assert.False(history.CanGoForward);
        Assert.True(history.CanGoBack);
    }

    [Fact]
    public void RefreshingTheSameFolderDoesNotDuplicateOrCutHistoryButANewBranchDoes()
    {
        var history = new BrowserFolderHistory();
        var parent = Visit(Parent);
        history.Leave(parent, Child);
        Assert.Same(parent, history.Move(Visit(Child), false));
        history.Leave(parent, Parent with { DisplayName = "different alias" });
        Assert.False(history.CanGoBack);
        Assert.True(history.CanGoForward);
        history.Leave(parent, Folder("/a/c"));
        Assert.False(history.CanGoForward);
        history.Clear();
        Assert.False(history.CanGoBack);
    }

    [Fact]
    public void ANewSessionCannotReturnToAnotherSessionEvenForTheSameAccount()
    {
        var history = new BrowserFolderHistory();
        history.Leave(Visit(Parent), Child);
        var fresh = Visit(Child) with { Session = Guid.NewGuid() };
        Assert.Null(history.Move(fresh, false));
        Assert.False(history.CanGoForward);
        Assert.False(history.CanGoBack);
    }

    [Fact]
    public void OwnershipIncludesAllAccountComponentsAndDirectoryVersion()
    {
        var mark = Visit(Parent);
        foreach (var account in new[] { User with { ProfileId = Guid.NewGuid() },
                     User with { SourceRevision = Guid.NewGuid() }, User with { ServerUserId = "different" } })
        {
            Assert.False(mark.Matches(Session with { Account = account }, Parent));
            Assert.False(mark.Matches(Session, Parent with { Account = account }));
            Assert.Null(BrowserFolderHistory.Capture(Session, Root, Parent, [Root, Child with { Account = account }, Parent],
                "", [], null, new()));
        }
        Assert.False(mark.Matches(Session, Parent with { SourceVersion = "replacement" }));
        Assert.False(mark.Matches(Session, Child));
        Assert.False(mark.Matches(Session with { Id = Guid.NewGuid() }, Parent));
        Assert.Null(BrowserFolderHistory.Capture(Session, Root, Parent, [], "", [], null, new()));
        Assert.Null(BrowserFolderHistory.Capture(Session, Root, Parent, [Root, Child], "", [], null, new()));
        Assert.Null(BrowserFolderHistory.Capture(Session, Root, Parent, [Child, Parent], "", [], null, new()));
    }

    [Fact]
    public void OnlyFreshUnambiguousRowsCanBeReselected()
    {
        var old = File("/a/1");
        var current = old with { Resource = old.Resource with { DisplayName = "new label" } };
        var bookmark = Visit(Parent, old, File("/a/removed"));
        var (rows, anchor) = bookmark.Resolve([File("/a/other"), current]);
        Assert.Same(current, Assert.Single(rows));
        Assert.Same(current, anchor);
        Assert.DoesNotContain(rows, row => ReferenceEquals(row, old));
        Assert.Empty(bookmark.Resolve([current, current with { Size = 125 }]).Selected);
        Assert.Null(bookmark.Resolve([current, old]).Anchor);
        Assert.Empty(bookmark.Resolve([]).Selected);
    }

    [Fact]
    public void ReplacementsAtTheSamePathDoNotBecomeOperationTargets()
    {
        var file = File("/a/name");
        var visit = Visit(Parent, file);
        foreach (var changed in new[] { file with { IsDirectory = true }, file with { Size = 145 },
                     file with { Modified = null }, file with { Created = DateTimeOffset.UnixEpoch },
                     file with { Resource = file.Resource with { SourceVersion = "2" } },
                     file with { Resource = file.Resource with { Account = User with { ServerUserId = "other" } } } })
        {
            var result = visit.Resolve([changed]);
            Assert.Empty(result.Selected);
            Assert.Null(result.Anchor);
        }
    }

    [Theory]
    [InlineData("/a/nested/row")]
    [InlineData("/a/")]
    [InlineData("/a")]
    [InlineData("/A/x")]
    [InlineData("/aa/a")]
    [InlineData("relative")]
    public void UnexpectedChildrenNeverGainSelection(string wrongPath)
    {
        var row = File(wrongPath);
        var mark = Visit(Parent, row);
        Assert.True(mark.Incomplete);
        Assert.Empty(mark.Resolve([row]).Selected);
        Assert.Null(mark.Resolve([row]).Anchor);
    }

    [Fact]
    public void WirePathsAreOpaqueAndOrdinal()
    {
        var literal = File("/one%20two");
        var duplicateLabel = File("/one two");
        var mark = BrowserFolderHistory.Capture(Session, Root, Root, [Root], "", [literal], literal, new())!;
        var resolved = mark.Resolve([literal, duplicateLabel, File("/ONE%20two")]);
        Assert.Same(literal, Assert.Single(resolved.Selected));
        Assert.Same(literal, resolved.Anchor);
    }

    [Fact]
    public void ExcessiveSelectionsAreNotSilentlyTruncatedAndHistoryIsBounded()
    {
        var marks = Enumerable.Range(1, 1025).Select(i => File($"/a/{i}")).ToArray();
        var many = Visit(Parent, marks);
        Assert.True(many.Incomplete);
        Assert.Empty(many.Resolve(marks).Selected);
        Assert.Same(marks[0], many.Resolve(marks).Anchor);
        var history = new BrowserFolderHistory();
        for (int i = 0; i < 80; i++) history.Leave(Visit(Folder($"/{i}")), Folder($"/{i + 1}"));
        var next = Visit(Folder("/80"));
        for (int i = 79; i >= 16; i--)
        {
            next = history.Move(next, forward: false)!;
            Assert.Equal($"/{i}", next.Folder.WirePath);
        }
        Assert.Null(history.Move(next, forward: false));
    }
}
