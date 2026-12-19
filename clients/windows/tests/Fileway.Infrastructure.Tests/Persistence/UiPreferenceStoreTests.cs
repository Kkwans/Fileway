using System.Text;
using System.Text.Json;
using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Persistence;

public sealed class UiPreferenceStoreTests : IDisposable
{
    private readonly DirectoryInfo _root = Directory.CreateTempSubdirectory("fileway-ui-pref-");
    private readonly UiPreferenceStore _store;
    private const string Key = "account-a";
    private string FileName => Path.Combine(_root.FullName, "ui-preferences.json");

    public UiPreferenceStoreTests() => _store = Reopen();

    private UiPreferenceStore Reopen()
    {
        var store = new UiPreferenceStore();
        store.Configure(_root.FullName);
        return store;
    }

    private static OfflineCopy Receipt(string path = "A.mp4", long length = 101) =>
        new("library/movie", "电影", null, path, length, 42);

    [Fact]
    public void FinishedOriginalCanBeRecordedAndRemainsAnOrdinaryCopy()
    {
        string final = Path.Combine(_root.FullName, "published.mp4");
        byte[] bytes = [12, 23, 34, 45];
        File.WriteAllBytes(final, bytes);
        Assert.True(OfflineCopy.TryReadPublishedFile("library/movie", "电影", "第一季", final, out var copy));
        Assert.NotNull(copy);
        Assert.Equal(Receipt(final, bytes.Length) with
        {
            Season = "第一季",
            Modified = File.GetLastWriteTimeUtc(final).Ticks,
        }, copy);
        Assert.True(_store.TryRecordOfflineCopy(Key, copy, out var copies));
        Assert.Equal(copy, Assert.Single(copies));
        Assert.Equal(bytes, File.ReadAllBytes(final));
    }

    [Fact]
    public void DisappearingPublishedOriginalDoesNotThrowOrCreateAnIndexEntry()
    {
        string final = Path.Combine(_root.FullName, "published.mp4");
        string moved = Path.Combine(_root.FullName, "moved.mp4");
        byte[] bytes = [12, 23, 34, 45];
        File.WriteAllBytes(final, bytes);
        File.Move(final, moved);
        Assert.Throws<FileNotFoundException>(() => new FileInfo(final).Length);

        var existing = Receipt();
        Assert.True(_store.TryRecordOfflineCopy(Key, existing, out _));
        byte[] previousIndex = File.ReadAllBytes(FileName);
        var recorded = OfflineCopy.TryReadPublishedFile("library/movie", "电影", null, final, out var copy);
        Assert.False(recorded);
        Assert.Null(copy);
        Assert.Equal(previousIndex, File.ReadAllBytes(FileName));
        Assert.True(Reopen().TryGetOfflineCopies(Key, out var copies));
        Assert.Equal(existing, Assert.Single(copies));
        Assert.Equal(bytes, File.ReadAllBytes(moved));
    }

    [Fact]
    public void UnreadableOrEmptyFileMetadataCannotFabricateAnOrdinaryCopy()
    {
        string directory = Path.Combine(_root.FullName, "not-a-file.mp4");
        string empty = Path.Combine(_root.FullName, "empty.mp4");
        Directory.CreateDirectory(directory);
        File.WriteAllBytes(empty, []);
        Assert.False(OfflineCopy.TryReadPublishedFile("library/movie", "电影", null, directory, out var noFile));
        Assert.Null(noFile);
        Assert.False(OfflineCopy.TryReadPublishedFile("library/movie", "电影", null, empty, out var noBytes));
        Assert.Null(noBytes);
        Assert.False(File.Exists(FileName));
    }
    [Fact]
    public void LegacyNamesAndUnknownFieldsSurviveAnUnrelatedWriteAndRestart()
    {
        File.WriteAllText(FileName, """
            {"Theme":"Light","PopupMaterial":"SoftBlur","SidebarCollapsed":true,"legacy":{"keep":1},
             "Cinema":{"account-a":{"numbers":true,"posterWidth":202,"frozenSetting":"v2"}},
             "completedOriginals":{"account-a":[{"work":"lib/id","title":"片名","path":"A.mp4","bytes":7,"modified":13,"codec":"extra"}]}}
            """, Encoding.UTF8);
        _store.SaveWindowState(new(100, 222, 1234, 843), maximized: false);
        Assert.True(_store.SetCinemaNumbers(Key, false));
        var restored = Reopen();
        Assert.Equal("Light", restored.Theme);
        Assert.True(restored.SidebarCollapsed);
        Assert.Equal("SoftBlur", restored.PopupMaterial);
        Assert.Equal(new WindowBounds(100, 222, 1234, 843), restored.LoadWindowState().Bounds);
        Assert.False(restored.ReadCinema(Key).Numbers);
        Assert.Equal(202, restored.ReadCinema(Key).PosterWidth);
        Assert.True(restored.TryGetOfflineCopies(Key, out var list));
        Assert.Equal(7, Assert.Single(list).Bytes);
        using var doc = JsonDocument.Parse(File.ReadAllBytes(FileName));
        Assert.Equal(1, doc.RootElement.GetProperty("legacy").GetProperty("keep").GetInt32());
        Assert.Equal("v2", doc.RootElement.GetProperty("cinema").GetProperty(Key).GetProperty("frozenSetting").GetString());
        Assert.Equal("extra", doc.RootElement.GetProperty("completedOriginals").GetProperty(Key)[0].GetProperty("codec").GetString());
    }

    [Theory]
    [InlineData("")]
    [InlineData("null")]
    [InlineData("{")]
    [InlineData("[]")]
    [InlineData("{\"cinema\":42}")]
    [InlineData("{\"theme\":\"Dark\",\"theme\":\"Light\"}")]
    [InlineData("{\"completedOriginals\":{\"who\":[{\"bytes\":\"broken\"}]}}")]
    public void DisplayFallbackIsNeverAReplacementForAnUnreadableFile(string contents)
    {
        File.WriteAllText(FileName, contents, new UTF8Encoding(false));
        var original = File.ReadAllBytes(FileName);
        int events = 0;
        _store.CinemaNumbersChanged += (_, _) => events++;
        Assert.Equal(new CinemaPreferences(), _store.ReadCinema(Key));
        Assert.False(_store.TryGetOfflineCopies(Key, out _));
        Assert.False(_store.TrySaveTheme("Dark"));
        _store.SaveSidebarCollapsed(true);
        _store.SaveWindowState(null, maximized: true);
        _store.RememberCinemaWindow(Key, new(1, 2, 3, 4), maximized: true, changedSource: true);
        Assert.False(_store.SetCinemaNumbers(Key, true));
        Assert.False(_store.SaveCinemaDisplay(Key, new(), new(Numbers: true), out var unpublished));
        Assert.Null(unpublished);
        Assert.False(_store.TryRecordOfflineCopy(Key, Receipt(), out var visible));
        Assert.Empty(visible);
        var failure = Record.Exception(() => _store.SavePopupMaterial("Acrylic"));
        Assert.True(failure is JsonException or InvalidDataException);
        Assert.Equal(0, events);
        Assert.Equal(original, File.ReadAllBytes(FileName));
        Assert.Empty(_root.EnumerateFiles("*.tmp"));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void ExclusiveReadAndDeniedReplacementDoNotPublishOrLoseData(bool denyRead)
    {
        Assert.True(_store.TrySaveTheme("Light"));
        Assert.True(_store.TryRecordOfflineCopy(Key, Receipt(), out _));
        var original = File.ReadAllBytes(FileName);
        int events = 0;
        _store.CinemaNumbersChanged += (_, _) => events++;
        // Read sharing permits deserialization but denies replacing the destination on Windows.
        using (var held = new FileStream(FileName, FileMode.Open, FileAccess.Read, denyRead ? FileShare.None : FileShare.Read))
        {
            Assert.Equal(!denyRead, _store.TryGetOfflineCopies(Key, out var records));
            Assert.Equal(denyRead ? 0 : 1, records.Count);
            Assert.False(_store.SetCinemaNumbers(Key, true));
            Assert.False(_store.TryRecordOfflineCopy(Key, Receipt("B.mp4"), out var preview));
            Assert.Empty(preview);
            Assert.False(_store.TrySaveTheme("Dark"));
            Assert.Equal(0, events);
            Assert.Empty(_root.EnumerateFiles("*.tmp"));
        }
        Assert.Equal(original, File.ReadAllBytes(FileName));
        Assert.True(_store.SetCinemaNumbers(Key, true));
        Assert.Equal(1, events);
        Assert.True(_store.TryGetOfflineCopies(Key, out var persisted));
        Assert.Equal("A.mp4", Assert.Single(persisted).Path);
        Assert.Equal("Light", Reopen().Theme);
    }

    [Fact]
    public void ThemeRetryAfterDeniedReplacementPreservesOtherSettingsAndFutureFields()
    {
        File.WriteAllText(FileName, """{"theme":"Light","sidebarCollapsed":true,"future":{"value":3}}""");
        using (var held = new FileStream(FileName, FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.False(_store.TrySaveTheme("Dark"));

        Assert.Equal("Light", Reopen().Theme);
        Assert.Empty(_root.EnumerateFiles("*.tmp"));
        Assert.True(_store.TrySaveTheme("Dark"));
        Assert.Equal("Dark", Reopen().Theme);
        Assert.True(Reopen().SidebarCollapsed);
        using var restored = JsonDocument.Parse(File.ReadAllBytes(FileName));
        Assert.Equal(3, restored.RootElement.GetProperty("future").GetProperty("value").GetInt32());
        Assert.Empty(_root.EnumerateFiles("*.tmp"));
    }

    [Fact]
    public void NotificationsHappenOnlyForPublishedChangesAndCarryAccountIdentity()
    {
        var events = new List<(string Key, bool Value)>();
        _store.CinemaNumbersChanged += (key, value) =>
        {
            Assert.Equal(value, Reopen().ReadCinema(key).Numbers);
            events.Add((key, value));
        };
        Assert.True(_store.SetCinemaNumbers(Key, false));
        Assert.Empty(events);
        Assert.True(_store.SetCinemaNumbers(Key, true));
        Assert.True(_store.SetCinemaNumbers(Key, true));
        Assert.True(_store.SetCinemaNumbers("other", true));
        var current = _store.ReadCinema(Key);
        Assert.True(_store.SaveCinemaDisplay(Key, current, current with { Numbers = false }, out _));
        Assert.Equal([(Key, true), ("other", true), (Key, false)], events);
        Assert.True(Reopen().ReadCinema("other").Numbers);
    }

    [Fact]
    public void WindowClosingAndStaleDisplayDialogCannotUndoAPlayerSelection()
    {
        var initial = _store.ReadCinema(Key);
        Assert.True(_store.SetCinemaNumbers(Key, true));
        _store.RememberCinemaWindow(Key, new(25, 42, 1024, 800), maximized: true, changedSource: true);
        var edited = initial with { PosterWidth = 212, HomeOrder = ["recently-added", "continue"], ShowRatings = false };
        Assert.True(_store.SaveCinemaDisplay(Key, initial, edited, out var saved));
        Assert.NotNull(saved);
        Assert.True(saved.Numbers);
        _store.RememberCinemaWindow(Key, null, maximized: false, changedSource: null);
        var actual = Reopen().ReadCinema(Key);
        Assert.True(actual.Numbers);
        Assert.Equal(212, actual.PosterWidth);
        Assert.False(actual.ShowRatings);
        Assert.Equal(edited.HomeOrder, actual.HomeOrder);
        Assert.True(actual.Green);
        Assert.False(actual.Maximized);
        Assert.Equal(new WindowBounds(25, 42, 1024, 800), actual.Bounds);
    }

    [Fact]
    public void ReopeningAfterUnavailableDataNeverErasesUnseenFieldsOrEntries()
    {
        Assert.True(_store.TrySaveTheme("Dark"));
        Assert.True(_store.SaveCinemaDisplay(Key, new(), new(PosterWidth: 214, Numbers: true), out _));
        Assert.True(_store.TryRecordOfflineCopy(Key, Receipt(), out _));
        CinemaPreferences fallback;
        using (var lease = new FileStream(FileName, FileMode.Open, FileAccess.Read, FileShare.None))
        {
            fallback = _store.ReadCinema(Key);
            Assert.False(_store.TryGetOfflineCopies(Key, out _));
        }
        Assert.Equal(new CinemaPreferences(), fallback);
        Assert.True(_store.SaveCinemaDisplay(Key, fallback, fallback with { Rotate = false }, out var saved));
        Assert.NotNull(saved);
        Assert.True(saved.Numbers);
        Assert.Equal(214, saved.PosterWidth);
        Assert.True(_store.TryRecordOfflineCopy(Key, Receipt("B.mp4"), out var merged));
        Assert.Equal(["B.mp4", "A.mp4"], merged.Select(x => x.Path));
        Assert.True(_store.TryRecordOfflineCopy(Key, Receipt("a.MP4", 123), out var deduplicated));
        Assert.Equal(2, deduplicated.Count);
        Assert.Equal(123, deduplicated[0].Bytes);
        var settings = Reopen().ReadCinema(Key);
        Assert.True(settings.Numbers);
        Assert.Equal(214, settings.PosterWidth);
        Assert.False(settings.Rotate);
    }

    [Fact]
    public void FailedPublicationOfMultipleDisplayFieldsIsAllOrNothing()
    {
        Assert.True(_store.SetCinemaNumbers(Key, true));
        var initial = _store.ReadCinema(Key);
        var edits = initial with { Numbers = false, Rotate = false, ShowRatings = false, PosterWidth = 220 };
        int events = 0;
        _store.CinemaNumbersChanged += (_, _) => events++;
        using (var held = new FileStream(FileName, FileMode.Open, FileAccess.Read, FileShare.Read))
        {
            Assert.False(_store.SaveCinemaDisplay(Key, initial, edits, out var saved));
            Assert.Null(saved);
        }
        Assert.Equal(0, events);
        Assert.Equal(initial, Reopen().ReadCinema(Key));
        Assert.Empty(_root.EnumerateFiles("*.tmp"));
        Assert.True(_store.SaveCinemaDisplay(Key, initial, edits, out var published));
        Assert.Equal(edits, published);
        Assert.Equal(1, events);
        Assert.Equal(edits, Reopen().ReadCinema(Key));
    }

    [Fact]
    public void SourceRevisionUserAndProfileAllParticipateInThePrivateKey()
    {
        var account = new AccountKey(Guid.NewGuid(), Guid.NewGuid(), "fixture-1");
        var key = UiPreferenceStore.CinemaKey(account);
        Assert.DoesNotContain(account.ServerUserId, key, StringComparison.Ordinal);
        Assert.True(_store.SetCinemaNumbers(key, true));
        Assert.True(_store.TryRecordOfflineCopy(key, Receipt(), out _));
        foreach (var other in new[] { account with { ProfileId = Guid.NewGuid() },
                                      account with { SourceRevision = Guid.NewGuid() },
                                      account with { ServerUserId = "fixture-2" } })
        {
            var different = UiPreferenceStore.CinemaKey(other);
            Assert.NotEqual(key, different);
            Assert.False(_store.ReadCinema(different).Numbers);
            Assert.True(_store.TryGetOfflineCopies(different, out var records));
            Assert.Empty(records);
        }
        Assert.DoesNotContain(account.ServerUserId, File.ReadAllText(FileName), StringComparison.Ordinal);
    }

    [Fact]
    public async Task ConcurrentIndependentChangesAreNotLostAtReadModifyWriteBoundary()
    {
        using var go = new ManualResetEventSlim(false);
        var token = TestContext.Current.CancellationToken;
        var work = Enumerable.Range(0, 12).Select(i => Task.Run(() =>
        {
            go.Wait(token);
            Assert.True(_store.TryRecordOfflineCopy(Key, Receipt(FormattableString.Invariant($"video-{i}.mp4")), out _));
        }, token)).ToArray();
        go.Set();
        await Task.WhenAll(work);
        Assert.True(Reopen().TryGetOfflineCopies(Key, out var final));
        Assert.Equal(12, final.Select(x => x.Path).Distinct(StringComparer.OrdinalIgnoreCase).Count());
        Assert.Empty(_root.EnumerateFiles("*.tmp"));
    }

    public void Dispose() => _root.Delete(recursive: true);
}
