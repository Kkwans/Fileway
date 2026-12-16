using System.Reflection;
using System.Security.Cryptography;
using System.Text.Json;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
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

    public AboutContent(string? version, IAppUpdateService updates, CancellationToken lifetime)
    {
        _updates = updates;
        _installed = Version.TryParse(version, out var parsed) && parsed.Build >= 0
            ? new Version(parsed.Major, parsed.Minor, parsed.Build) : null;
        _cancellation = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _token = _cancellation.Token;
        InitializeComponent();
        VersionText.Text = _installed?.ToString() ?? "未知";
        var assembly = typeof(AboutContent).Assembly;
        var build = assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        BuildText.Text = $"构建  {build ?? version ?? "未知"}\n模块标识  {assembly.ManifestModule.ModuleVersionId:D}";
        CopyBuild.IsEnabled = false;
        SourceText.Text = "正在核对本机发行清单…";
        _ = LoadOriginAsync(version);
    }

    private async Task LoadOriginAsync(string? version)
    {
        string origin;
        try { origin = await Task.Run(() => PackageOrigin(version), _token); }
        catch (OperationCanceledException) when (_token.IsCancellationRequested) { return; }
        catch (Exception) { origin = "本机发行清单无法读取，来源未确认"; }
        if (_token.IsCancellationRequested) return;
        SourceText.Text = "包来源  " + origin;
        CopyBuild.IsEnabled = true;
    }

    private static string PackageOrigin(string? version)
    {
        var stable = Path.Combine(AppContext.BaseDirectory, "RELEASE-PACKAGE.json");
        var preview = Path.Combine(AppContext.BaseDirectory, "PREVIEW-PACKAGE.json");
        bool official = File.Exists(stable);
        const string unknown = "没有匹配的发行清单，来源未确认";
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
            return "本机构建与发行清单不一致，来源未确认";
        return official ? "正式发行包（清单标注未签名）" : $"本地预览包 {declared}（清单标注未签名）";
    }

    private async void CopyBuild_Click(object sender, RoutedEventArgs e)
    {
        CopyBuild.IsEnabled = false;
        try
        {
            var package = new Windows.ApplicationModel.DataTransfer.DataPackage();
            package.SetText($"栖卷 Fileway Windows x64 {VersionText.Text}\n{BuildText.Text}\n{SourceText.Text}");
            Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(package);
            CopyBuild.Content = "已复制";
        }
        catch (Exception) { CopyBuild.Content = "复制失败，请重试"; }
        try { await Task.Delay(TimeSpan.FromSeconds(2), _token); }
        catch (OperationCanceledException) { return; }
        CopyBuild.Content = "复制构建信息";
        CopyBuild.IsEnabled = true;
    }

    private async void CheckUpdate_Click(object sender, RoutedEventArgs e)
    {
        CheckButton.IsEnabled = false;
        CheckButton.Content = "检查更新";
        ReleaseLink.Visibility = Visibility.Collapsed;
        ReleaseLink.NavigateUri = null;
        UpdateProgress.Visibility = Visibility.Visible;
        UpdateProgress.IsIndeterminate = true;
        UpdateStatus.Text = "正在检查 GitHub 公开发布…";
        try
        {
            var release = await _updates.GetLatestWindowsReleaseAsync(_token);
            if (_token.IsCancellationRequested) return;
            if (release is null)
                UpdateStatus.Text = "已检查公开发布，未找到符合要求的 Windows x64 安装包。";
            else
            {
                string channel = release.Preview ? "预览版" : "正式版";
                UpdateStatus.Text = _installed is null
                    ? $"公开{channel}为 {release.Version}，无法识别本机版本，请手动核对。"
                    : release.Version > _installed
                        ? $"发现{channel} {release.Version}。请在发布页查看说明并手动下载。"
                        : release.Version == _installed
                            ? $"本机与公开{channel}同为 {release.Version}。同版本可能有不同构建，请对照发布说明核对构建标识。"
                            : $"本机版本高于公开目录中的最新{channel} {release.Version}。";
                ReleaseLink.NavigateUri = release.ReleasePage;
                ReleaseLink.Visibility = Visibility.Visible;
            }
        }
        catch (OperationCanceledException) when (_token.IsCancellationRequested) { }
        catch (Exception error)
        {
            if (_token.IsCancellationRequested) return;
            UpdateStatus.Text = error is FilewayException known ? known.Error.Message : "检查更新未完成，请重试。";
            CheckButton.Content = "重试";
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
