using Fileway.App;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Files;

public sealed class BatchRenamePolicyTests
{
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "fixture");
    private static RemoteFile File(string name, bool directory = false) =>
        new(new(Account, "/opaque/" + Uri.EscapeDataString(name), name, "/" + name), directory, 0, null);

    [Fact]
    public void SuffixPreservesOnlyTheLastExtensionAndLeavesDirectoriesAndDotfilesWhole()
    {
        RemoteFile[] files = [File("a.tar.gz"), File("2026.01", true), File(".env")];
        var changes = BatchRenamePolicy.Preview(files, new(RenameRule.Suffix, "-x", "", "", "", true), new Dictionary<int, string>());
        Assert.Equal(["a.tar-x.gz", "2026.01-x", ".env-x"], changes.Select(c => c.Name));
        Assert.Same(files[0].Resource, changes[0].Source);
    }

    [Fact]
    public void NumberingHonorsSelectionOrderAndManualOverrides()
    {
        RemoteFile[] files = [File("b.txt"), File("a.md"), File("dir", true)];
        var changes = BatchRenamePolicy.Preview(files, new(RenameRule.Number, "P", "", "9", "3", true),
            new Dictionary<int, string> { [1] = "manual.md" });
        Assert.Equal(["P009.txt", "manual.md", "P011"], changes.Select(c => c.Name));
        Assert.All(changes, c => Assert.Null(c.Error));
    }

    [Fact]
    public void ReplacementExcludesUnchangedItemsAndFlagsCaseCollisionsWithThem()
    {
        var changes = BatchRenamePolicy.Preview([File("a.txt"), File("B.txt"), File(".txt")],
            new(RenameRule.Replace, "b", "a", "", "", true), new Dictionary<int, string>());
        Assert.NotNull(changes[0].Error);
        Assert.False(changes[1].Changed);
        Assert.False(changes[2].Changed);
    }

    [Theory]
    [InlineData("/", "name")]
    [InlineData(" ", "name")]
    [InlineData("prefix", "bad\uFFFDname")]
    public void UnsafeRuleTargetsNeedCorrection(string prefix, string original)
    {
        var changes = BatchRenamePolicy.Preview([File(original)], new(RenameRule.Prefix, prefix, "", "", "", true), new Dictionary<int, string>());
        Assert.NotNull(changes[0].Error);
    }

    [Theory]
    [InlineData("-1", "2")]
    [InlineData("0", "9")]
    [InlineData("1000000000", "3")]
    public void InvalidNumberSettingsCannotProduceExecutableTargets(string start, string padding)
    {
        var changes = BatchRenamePolicy.Preview([File("a")], new(RenameRule.Number, "", "", start, padding, true), new Dictionary<int, string>());
        Assert.NotNull(changes[0].Error);
    }
}
