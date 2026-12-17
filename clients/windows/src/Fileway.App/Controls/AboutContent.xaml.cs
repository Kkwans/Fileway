using System.Reflection;
using System.Security.Cryptography;
using System.Text.Json;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Windows.System;

namespace Fileway.App.Controls;

public sealed partial class AboutContent : UserControl, IDisposable
{
    internal event EventHandler? CloseRequested;
    private readonly IAppUpdateService _updates;
    private readonly Version? _installed;
    private readonly CancellationTokenSource _cancellation;
    private readonly CancellationToken _token;
    private readonly bool _english = Localization.IsEnglish;

    internal string DialogName => _english ? "About Fileway" : "关于栖卷";
    private string Label(string chinese, string english) => _english ? english : chinese;

    public AboutContent(string? version, IAppUpdateService updates, CancellationToken lifetime)
    {
        _updates = updates;
        _installed = Version.TryParse(version, out var parsed) && parsed.Build >= 0
            ? new Version(parsed.Major, parsed.Minor, parsed.Build) : null;
        _cancellation = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _token = _cancellation.Token;
        InitializeComponent();
        ProductName.Text = Label("栖卷", "Fileway");
        BuildHeading.Text = Label("本机构建", "Local build");
        ProductDescription.Text = Label("Windows 原生文件客户端 · x64", "Native Windows app · x64");
        BuildLabel.Text = Label("构建", "Build");
        ModuleLabel.Text = Label("模块标识", "Module ID");
        SourceLabel.Text = Label("包来源", "Source");
        var unknown = Label("未知", "Unknown");
        VersionText.Text = _installed?.ToString() ?? unknown;
        AutomationProperties.SetName(VersionText, Label("版本 ", "Version ") + VersionText.Text);
        AutomationProperties.SetLabeledBy(BuildText, BuildLabel);
        AutomationProperties.SetLabeledBy(ModuleText, ModuleLabel);
        AutomationProperties.SetLabeledBy(SourceText, SourceLabel);
        CopyBuild.Content = Label("复制构建信息", "Copy build info");
        ToolTipService.SetToolTip(CopyBuild, Label("复制版本、构建标识和本机包来源", "Copy the version, build ID and package source"));
        UpdateLabel.Text = Label("应用更新", "Updates");
        CheckButton.Content = Label("检查更新", "Check for updates");
        ReleaseLink.Content = Label("查看发布", "View release");
        UpdateStatus.Text = Label("手动检查 GitHub 上的正式版和预览版。", "Check GitHub for stable and preview releases.");
        CredentialNote.Text = Label("登录凭据保存在当前 Windows 用户账户下。", "Sign-in credentials are stored for this Windows user.");
        ProjectLink.Content = Label("项目主页", "Project home");
        LicenseLink.Content = Label("许可证", "License");
        CloseAbout.Content = Label("关闭", "Close");
        var assembly = typeof(AboutContent).Assembly;
        var build = assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        BuildText.Text = build ?? version ?? unknown;
        ModuleText.Text = assembly.ManifestModule.ModuleVersionId.ToString("D");
        CopyBuild.IsEnabled = false;
        SourceText.Text = Label("正在核对本机发行清单…", "Checking the local release manifest…");
        _ = LoadOriginAsync(version);
    }

    // Resolve the available lane at the owning dialog, including live host
    // resizing and accessibility text scale, without changing result or focus.
    internal void SetViewport(double width, double height, double textScale)
    {
        AboutLayout.Width = Math.Clamp(width - 80, 180, 460);
        AboutLayout.MaxHeight = Math.Clamp(height - 100, 185, 570);
        var stack = AboutLayout.Width < 360 || textScale >= 1.35;
        BuildHeader.ColumnSpacing = stack ? 0 : 10;
        Grid.SetColumnSpan(CopyBuild, stack ? 2 : 1);
        UpdateActions.MaxWidth = ResourceActions.MaxWidth = stack ? double.PositiveInfinity : 292;
        UpdateActions.HorizontalAlignment = ResourceActions.HorizontalAlignment =
            stack ? HorizontalAlignment.Stretch : HorizontalAlignment.Left;
        Grid.SetColumn(CopyBuild, stack ? 0 : 1);
        Grid.SetRow(CopyBuild, stack ? 1 : 0);
        CopyBuild.HorizontalAlignment = stack ? HorizontalAlignment.Left : HorizontalAlignment.Stretch;
        BuildFields.ColumnSpacing = stack ? 0 : 12;
        for (var i = 0; i < 3; i++)
        {
            var (label, value) = i switch
            {
                0 => (BuildLabel, BuildText),
                1 => (ModuleLabel, ModuleText),
                _ => (SourceLabel, SourceText),
            };
            Grid.SetRow(label, stack ? i * 2 : i);
            Grid.SetRow(value, stack ? i * 2 + 1 : i);
            Grid.SetColumn(value, stack ? 0 : 1);
            Grid.SetColumnSpan(value, stack ? 2 : 1);
            label.Margin = stack && i != 0 ? new Thickness(0, 4, 0, 0) : new Thickness(0);
        }
    }

    private async Task LoadOriginAsync(string? version)
    {
        string origin;
        try { origin = await Task.Run(() => PackageOrigin(version), _token); }
        catch (OperationCanceledException) when (_token.IsCancellationRequested) { return; }
        catch (Exception) { origin = Label("本机发行清单无法读取，来源未确认", "Manifest unreadable. Source unverified."); }
        if (_token.IsCancellationRequested) return;
        SourceText.Text = origin;
        CopyBuild.IsEnabled = true;
    }

    private string PackageOrigin(string? version)
    {
        var stable = Path.Combine(AppContext.BaseDirectory, "RELEASE-PACKAGE.json");
        var preview = Path.Combine(AppContext.BaseDirectory, "PREVIEW-PACKAGE.json");
        bool official = File.Exists(stable);
        var unknown = Label("未找到匹配的发行清单，来源未确认", "No matching manifest. Source unverified.");
        if (official == File.Exists(preview) || !Version.TryParse(version, out var installed) || installed.Build < 0) return unknown;
        using var stream = File.OpenRead(official ? stable : preview);
        if (stream.Length > 4 * 1024 * 1024) return unknown;
        using var document = JsonDocument.Parse(stream);
        var root = document.RootElement;
        var numeric = installed.ToString(3);
        string? declared = root.GetProperty("version").GetString();
        if (root.GetProperty("product").GetString() != "Fileway" || root.GetProperty("architecture").GetString() != "win-x64" ||
            root.GetProperty("signing").GetString() != "unsigned" ||
            root.GetProperty("distribution").GetString() != (official ? "unsigned public stable release" : "unsigned local development preview") ||
            !(declared == numeric && installed.Revision == 0 || !official && declared == $"{numeric}-preview.{installed.Revision}"))
            return unknown;
        // A manifest from an older installation with the same version is not evidence
        // for the current build. Only hash our fixed app module, never a path from JSON.
        const string module = "Fileway.App.dll";
        var record = root.GetProperty("payload").EnumerateArray().SingleOrDefault(item =>
            string.Equals(item.GetProperty("path").GetString(), module, StringComparison.OrdinalIgnoreCase));
        if (record.ValueKind != JsonValueKind.Object) return unknown;
        using var binary = File.OpenRead(Path.Combine(AppContext.BaseDirectory, module));
        if (record.GetProperty("length").GetInt64() != binary.Length ||
            !string.Equals(record.GetProperty("sha256").GetString(), Convert.ToHexString(SHA256.HashData(binary)), StringComparison.OrdinalIgnoreCase))
            return Label("本机构建与发行清单不一致，来源未确认", "Manifest mismatch. Source unverified.");
        return official
            ? Label("正式发行包（清单标注未签名）", "Stable release (manifest: unsigned)")
            : Label($"本地预览包 {declared}（清单标注未签名）", $"Local preview {declared} (manifest: unsigned)");
    }

    private string BuildInformation() =>
        $"{ProductName.Text} Windows x64 {VersionText.Text}\n{BuildLabel.Text}  {BuildText.Text}\n" +
        $"{ModuleLabel.Text}  {ModuleText.Text}\n{SourceLabel.Text}  {SourceText.Text}";

    private async void CopyBuild_Click(object sender, RoutedEventArgs e)
    {
        CopyBuild.IsEnabled = false;
        try
        {
            var package = new Windows.ApplicationModel.DataTransfer.DataPackage();
            package.SetText(BuildInformation());
            Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(package);
            CopyBuild.Content = Label("已复制", "Copied");
        }
        catch (Exception) { CopyBuild.Content = Label("复制失败，请重试", "Copy failed. Retry."); }
        try { await Task.Delay(TimeSpan.FromSeconds(2), _token); }
        catch (OperationCanceledException) { return; }
        CopyBuild.Content = Label("复制构建信息", "Copy build info");
        CopyBuild.IsEnabled = true;
    }

    private async void CheckUpdate_Click(object sender, RoutedEventArgs e)
    {
        CheckButton.IsEnabled = false;
        CheckButton.Content = Label("检查更新", "Check for updates");
        ReleaseLink.Visibility = Visibility.Collapsed;
        ReleaseLink.NavigateUri = null;
        UpdateProgress.Visibility = Visibility.Visible;
        UpdateProgress.IsIndeterminate = true;
        UpdateStatus.Text = Label("正在检查 GitHub 公开发布…", "Checking GitHub releases…");
        try
        {
            var release = await _updates.GetLatestWindowsReleaseAsync(_token);
            if (_token.IsCancellationRequested) return;
            if (release is null)
                UpdateStatus.Text = Label("未找到适用的 Windows x64 安装包。", "No compatible Windows x64 installer was found.");
            else
            {
                string channel = release.Preview ? "预览版" : "正式版";
                string kind = release.Preview ? "preview" : "stable";
                UpdateStatus.Text = _installed is null
                    ? Label($"公开{channel}为 {release.Version}，本机版本未知。", $"Latest {kind}: {release.Version}. Local version unknown.")
                    : release.Version > _installed
                        ? Label($"发现{channel} {release.Version}，请在发布页核对后下载。", $"New {kind}: {release.Version}. Review the release page before downloading.")
                        : release.Version == _installed
                            ? Label($"与公开{channel}同为 {release.Version}，请对照发布说明核对构建标识。", $"Same version as {kind} {release.Version}. Compare build IDs in the release notes.")
                            : Label($"本机版本高于公开{channel} {release.Version}。", $"Newer than the latest {kind} release ({release.Version}).");
                ReleaseLink.NavigateUri = release.ReleasePage;
                ReleaseLink.Visibility = Visibility.Visible;
            }
        }
        catch (OperationCanceledException) when (_token.IsCancellationRequested) { }
        catch (Exception error)
        {
            if (_token.IsCancellationRequested) return;
            UpdateStatus.Text = error is FilewayException known
                ? _english ? UpdateError(known.Error.Code) : known.Error.Message
                : Label("检查更新未完成，请重试。", "Could not check for updates. Try again.");
            CheckButton.Content = Label("重试", "Retry");
        }
        finally
        {
            if (!_token.IsCancellationRequested)
            {
                UpdateProgress.IsIndeterminate = false;
                UpdateProgress.Visibility = Visibility.Collapsed;
                CheckButton.IsEnabled = true;
            }
        }
    }

    private static string UpdateError(ErrorCode code) => code switch
    {
        ErrorCode.Timeout => "The update check timed out. Check your connection and retry.",
        ErrorCode.NetworkUnavailable => "Could not reach GitHub. Try again later.",
        ErrorCode.ProtocolMismatch => "Could not read the GitHub release catalog. Try again later.",
        ErrorCode.ResponseTooLarge => "Could not verify the complete list of releases. Check GitHub.",
        _ => "Could not check for updates. Try again.",
    };

    public void Dispose()
    {
        _cancellation.Cancel();
        _cancellation.Dispose();
    }

    private async void OpenSource_Click(object sender, RoutedEventArgs e) =>
        await Launcher.LaunchUriAsync(new Uri("https://github.com/Kkwans/Fileway"));

    private async void OpenLicense_Click(object sender, RoutedEventArgs e) =>
        await Launcher.LaunchUriAsync(new Uri("https://github.com/Kkwans/Fileway/blob/main/clients/windows/LICENSE"));

    private void Close_Click(object sender, RoutedEventArgs e) => CloseRequested?.Invoke(this, EventArgs.Empty);
}
