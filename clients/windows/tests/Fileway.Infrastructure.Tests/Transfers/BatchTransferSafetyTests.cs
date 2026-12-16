using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Transfers;

public sealed class BatchTransferSafetyTests
{
    [Theory]
    [InlineData(999, false)]
    [InlineData(1000, false)]
    [InlineData(1001, true)]
    public void UploadLimitNeverSilentlyTakesAPrefix(int count, bool blocked) =>
        Assert.Equal(blocked, BatchTransferPolicy.BlocksBatch(count, BatchTransferPolicy.MaximumUploads));

    [Theory]
    [InlineData(99, false, false)]
    [InlineData(100, false, false)]
    [InlineData(101, false, true)]
    [InlineData(1, true, true)]
    public void DirectAndExpandedDownloadsShareTheLimit(int count, bool truncated, bool blocked) =>
        Assert.Equal(blocked, BatchTransferPolicy.BlocksBatch(count, BatchTransferPolicy.MaximumDownloads, truncated));

    [Fact]
    public void LostAcknowledgementDoesNotBecomeAnUnstartedOrRejectedItem()
    {
        var report = new BatchAdmission(["ok", "bad", "unknown", "rest"]);
        report.Accept();
        report.Fail(new FilewayException(new(ErrorCode.Conflict, "conflict")), "conflict");
        report.Fail(new OperationCanceledException(), "interrupted");
        Assert.False(report.Complete);
        Assert.Equal(1, report.Accepted);
        Assert.Equal("bad：conflict", Assert.Single(report.Rejected));
        Assert.Equal("unknown：interrupted", Assert.Single(report.Unknown));
        Assert.Equal("rest", Assert.Single(report.Unstarted));
        Assert.Equal(1, report.Remaining);
    }

    [Fact]
    public void TreeOverLimitRetainsProofOfTheFirstExtraFileAndBlocksAdmission()
    {
        var root = Directory.CreateTempSubdirectory("fileway-limit-");
        try
        {
            for (int i = 0; i <= BatchTransferPolicy.MaximumUploads; i++)
                File.WriteAllBytes(Path.Combine(root.FullName, $"{i}.txt"), []);
            var tree = BatchTransferPolicy.InspectTree(root.FullName, null, TestContext.Current.CancellationToken);
            Assert.Equal(1001, tree.Files.Count);
            Assert.True(BatchTransferPolicy.BlocksBatch(tree.Files.Count, BatchTransferPolicy.MaximumUploads));
        }
        finally { root.Delete(recursive: true); }
    }

    [Fact]
    public void FolderAndLooseFilePreflightsAccountForEmptyMissingAndDuplicateEntries()
    {
        var root = Directory.CreateTempSubdirectory("fileway-batch-");
        try
        {
            var nested = root.CreateSubdirectory("nested");
            nested.CreateSubdirectory("empty");
            var path = Path.Combine(nested.FullName, "a.txt");
            File.WriteAllBytes(path, [1, 2, 3]);
            var token = TestContext.Current.CancellationToken;
            var tree = BatchTransferPolicy.InspectTree(root.FullName, null, token);
            Assert.Equal(1, tree.EmptyDirectories);
            Assert.Equal(2, tree.Directories.Count);
            Assert.Equal(Path.Combine("nested", "a.txt"), Assert.Single(tree.Files).Relative);
            Assert.Equal(3, tree.TotalBytes);
            var loose = BatchTransferPolicy.InspectFiles([path, path, Path.Combine(root.FullName, "missing")], token);
            Assert.Single(loose.Files);
            Assert.Equal(2, loose.Excluded.Count);
            Assert.Equal(1, loose.Conflicts);
            Assert.Throws<OperationCanceledException>(() => BatchTransferPolicy.InspectTree(root.FullName, null, new CancellationToken(true)));
        }
        finally { root.Delete(recursive: true); }
    }
}
