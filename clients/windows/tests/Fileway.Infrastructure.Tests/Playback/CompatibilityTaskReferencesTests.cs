using Fileway.Core.Contracts;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class CompatibilityTaskReferencesTests
{
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "test");

    [Fact]
    public void SupersededRequestCannotCancelTheActiveStreamWithTheSameId()
    {
        var tasks = new CompatibilityTaskReferences();
        tasks.Acquire(Account, "same", created: true);
        tasks.Acquire(Account, "same", created: false);
        Assert.False(tasks.Release(Account, "same"));
        Assert.True(tasks.Release(Account, "same"));
        Assert.False(tasks.Release(Account, "same"));
    }

    [Fact]
    public void ReusedServerTaskAndOtherAccountAreNeverCanceled()
    {
        var tasks = new CompatibilityTaskReferences();
        var other = Account with { SourceRevision = Guid.NewGuid() };
        tasks.Acquire(Account, "shared", created: false);
        tasks.Acquire(other, "shared", created: true);
        Assert.False(tasks.Release(Account, "shared"));
        Assert.True(tasks.Release(other, "shared"));
    }
}
