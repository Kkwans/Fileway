using Fileway.Core.Contracts;
using Fileway.Infrastructure.ServerManagement;

namespace Fileway.Infrastructure.Tests.Persistence;

public sealed class LocalServerShareRootTests
{
    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData(" \t ")]
    [InlineData("shared")]
    [InlineData("computer")]
    [InlineData("drives")]
    [InlineData(@"C:shared")]
    [InlineData(@"\shared")]
    [InlineData("C:\\shared\0broken")]
    public void InvalidExplicitFolderDoesNotYieldAnyLaunchArguments(string? invalid)
    {
        var layout = IsolatedLayout();
        var document = new LocalServerDocument { MountsWholeComputer = false, FilesRoot = invalid! };

        Assert.False(LocalServerLayout.TryRootArgument(document, out string root));
        Assert.Equal(string.Empty, root);
        Assert.False(layout.TryLaunchArguments(document, out var arguments));
        Assert.Empty(arguments);
        Assert.Equal(ErrorCode.InvalidRequest, Assert.Throws<FilewayException>(() => layout.LaunchArguments(document)).Error.Code);
    }

    [Fact]
    public void ValidExplicitFolderUsesSameSavedValueForLaunchAndStartupPlans()
    {
        var layout = IsolatedLayout();
        const string folder = @"C:\Local Shared Folder";
        var document = new LocalServerDocument { MountsWholeComputer = false, FilesRoot = folder };
        var request = new LocalServerDeploymentRequest(document.Port, document.MountsWholeComputer, folder,
            "fixture-account", "example-fixture-secret");

        Assert.Equal(folder, ServerInstaller.Validate(request, layout.FilesRoot));
        Assert.Equal(folder, LocalServerLayout.RootArgument(document));
        Assert.True(layout.TryLaunchArguments(document, out var validatedArguments));
        Assert.Equal(layout.LaunchArguments(document), validatedArguments);
        Assert.Equal(folder, validatedArguments[Array.IndexOf(validatedArguments.ToArray(), "--root") + 1]);
        // Command only formats a string here. It does not touch the registry.
        Assert.Contains("--root \"" + folder + "\"", StartupRegistration.Command(layout.ExecutablePath, validatedArguments),
            StringComparison.Ordinal);
    }

    [Fact]
    public void ExistingWholeComputerConfigurationRemainsAnExplicitChoice()
    {
        var layout = IsolatedLayout();
        var document = LocalServerLayout.NewDocument(layout.ExecutablePath, string.Empty);
        // This slice deliberately does not change the product's existing default.
        Assert.True(document.MountsWholeComputer);
        Assert.True(LocalServerLayout.TryRootArgument(document, out string root));
        Assert.Equal(LocalServerLayout.ComputerRoot, root);
        Assert.True(layout.TryLaunchArguments(document, out var arguments));
        Assert.Equal(LocalServerLayout.ComputerRoot, arguments[Array.IndexOf(arguments.ToArray(), "--root") + 1]);
    }

    [Theory]
    [InlineData(true, null, false)]
    [InlineData(false, null, false)]
    [InlineData(true, "legacy entry", true)]
    [InlineData(false, "legacy entry", true)]
    public void InvalidSavedFolderExposesOnlyAnActuallyPresentStartupEntry(bool recordedAutoStart, string? entry, bool expected)
    {
        var document = new LocalServerDocument { MountsWholeComputer = false, AutoStart = recordedAutoStart };
        int reads = 0;

        bool registered = StartupRegistration.MatchesDeployment(IsolatedLayout(), document, () =>
        {
            reads++;
            return entry;
        });

        Assert.Equal(expected, registered);
        Assert.Equal(1, reads);
    }

    [Fact]
    public void ValidSavedFolderKeepsExactStartupMatching()
    {
        var layout = IsolatedLayout();
        var document = new LocalServerDocument { MountsWholeComputer = false, FilesRoot = @"C:\Shared", AutoStart = true };
        string command = StartupRegistration.Command(layout.ExecutablePath, layout.LaunchArguments(document));

        Assert.True(StartupRegistration.MatchesDeployment(layout, document, () => command));
        Assert.False(StartupRegistration.MatchesDeployment(layout, document, () => "stale entry"));
        document.AutoStart = false;
        Assert.False(StartupRegistration.MatchesDeployment(layout, document, () => throw new InvalidOperationException("Must not read")));
    }

    [Fact]
    public async Task InvalidExplicitFolderIsRejectedBeforeCreatingDeploymentFiles()
    {
        var layout = IsolatedLayout();
        var request = new LocalServerDeploymentRequest(LocalServerLayout.DefaultPort, false, "",
            "fixture-account", "example-fixture-secret");
        var document = new LocalServerDocument { MountsWholeComputer = false };

        Assert.False(Directory.Exists(layout.DataRoot));
        Assert.Equal(ErrorCode.InvalidRequest,
            Assert.Throws<FilewayException>(() => ServerInstaller.Validate(request, layout.FilesRoot)).Error.Code);
        FilewayException failure = await Assert.ThrowsAsync<FilewayException>(
            () => ServerInstaller.PrepareAsync(layout, document, request.AdminPassword, TestContext.Current.CancellationToken));
        Assert.Equal(ErrorCode.InvalidRequest, failure.Error.Code);
        Assert.False(Directory.Exists(layout.DataRoot));
    }

    private static LocalServerLayout IsolatedLayout()
    {
        string root = Path.Combine(Path.GetTempPath(), "FilewayLocalServerRootTests-" + Guid.NewGuid().ToString("N"));
        return new LocalServerLayout(Path.Combine(root, "app"), Path.Combine(root, "data"));
    }
}
