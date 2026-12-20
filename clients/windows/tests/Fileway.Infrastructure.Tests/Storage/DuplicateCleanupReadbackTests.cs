using Fileway.App.Controls.StorageTools;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Storage;

public sealed class DuplicateCleanupReadbackTests
{
    private const string ReportId = "scan-one";
    private const string GroupA = "first";
    private const string GroupB = "second";
    private const string KeepA = "/资料/甲/原件";
    private const string CopyA = "/资料/甲/副本";
    private const string KeepB = "/资料/乙/原件";
    private const string CopyB = "/资料/乙/副本";

    private static readonly DuplicateCleanupSelection[] Selections = [new(GroupA, KeepA), new(GroupB, KeepB)];
    private static readonly DuplicateReport Snapshot = new(["/资料"], 4, 40, 4, 2, 4, 20,
        [Group(GroupA, KeepA, CopyA), Group(GroupB, KeepB, CopyB)], 0, false);

    [Fact]
    public void ExactAndPartialCheckpointsAreValid()
    {
        DuplicateCleanupResult exact = new(ReportId, [(GroupA, KeepA, [Row(CopyA)]), (GroupB, KeepB, [Row(CopyB)])]);
        DuplicateCleanupResult partial = new(ReportId, [(GroupA, KeepA, [Row(CopyA)])]);
        DuplicateCleanupResult emptyGroup = new(ReportId, [(GroupA, KeepA, [])]);
        Assert.True(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections, exact));
        Assert.True(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections, partial));
        Assert.True(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections, emptyGroup));
    }

    [Fact]
    public void WrongReportOrGroupDoesNotRender()
    {
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new("different-report", [(GroupA, KeepA, [Row(CopyA)])])));
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [("other", KeepA, [Row(CopyA)])])));
    }

    [Fact]
    public void SameReportCannotChangeConfirmedKeepOrClaimItWasMoved()
    {
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [(GroupA, CopyA, [Row(KeepA)])])));
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [(GroupA, KeepA, [Row(KeepA)])])));
    }

    [Fact]
    public void UnrelatedPathAndOrdinalMismatchesAreNotOurGroup()
    {
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [(GroupA, KeepA, [Row(CopyB)])])));
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [(GroupA.ToUpperInvariant(), KeepA, [Row(CopyA)])])));
    }

    [Fact]
    public void DuplicateGroupsAndDuplicateResultRowsAreRejected()
    {
        var larger = Snapshot with
        {
            Groups = [Snapshot.Groups[0] with { Files = [.. Snapshot.Groups[0].Files, new("/资料/甲/第三份", 10, null, true)] },
                Snapshot.Groups[1]],
        };
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, larger, Selections,
            new(ReportId, [(GroupA, KeepA, [Row(CopyA), Row(CopyA)])])));
        Assert.False(DuplicateCleanupReadback.Matches(ReportId, Snapshot, Selections,
            new(ReportId, [(GroupA, KeepA, [Row(CopyA)]), (GroupA, KeepA, [])])));
    }

    private static DuplicateGroup Group(string group, string keep, string copy) =>
        new(group, 10, 2, 10, [new(keep, 10, null, true), new(copy, 10, null, true)], keep, null);

    private static DuplicateCleanupFileResult Row(string path) => new(path, "success", "unused-receipt", "not display text");
}
