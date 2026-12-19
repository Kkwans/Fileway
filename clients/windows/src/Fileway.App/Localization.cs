using System.Globalization;

namespace Fileway.App;

internal enum AppLanguage { FollowSystem = 0, Chinese = 1, English = 2 }

/// <summary>
/// Application language preference and string lookup. The zh-CN dictionary is the source of truth
/// (the product's primary language); English translations cover migrated keys and fall back to
/// Chinese for keys not yet translated — an honest "partially localized" state rather than a
/// fabricated one. New surfaces register their keys here as they migrate.
/// </summary>
internal static class Localization
{
    internal static event Action? CultureChanged;

    private static readonly object LanguageGate = new();
    private static volatile AppLanguage _language = AppLanguage.Chinese;
    private static CultureInfo? _systemUiCulture;
    private static bool _savedChoiceKnown;

    internal static AppLanguage Language => _language;

    internal static bool TrySetLanguage(AppLanguage value)
    {
        if (!Enum.IsDefined(value)) throw new ArgumentOutOfRangeException(nameof(value));
        lock (LanguageGate)
        {
            if (_savedChoiceKnown && _language == value)
            {
                ApplyCurrentCulture();
                return true;
            }
            try
            {
                Microsoft.Win32.Registry.SetValue(Key, "Language", (int)value);
            }
            catch (Exception error) when (PreferenceUnavailable(error))
            {
                _savedChoiceKnown = false;
                return false;
            }
            _savedChoiceKnown = true;
            _language = value;
        }
        ApplyCurrentCulture();
        CultureChanged?.Invoke();
        return true;
    }

    private static bool PreferenceUnavailable(Exception error) =>
        error is UnauthorizedAccessException or System.Security.SecurityException or IOException;

    private const string Key = @"HKEY_CURRENT_USER\Software\Fileway\Preview\Presentation";

    private static int ReadLanguage() => Microsoft.Win32.Registry.GetValue(Key, "Language", 1) is int value ? Math.Clamp(value, 0, 2) : 1;

    // CurrentUICulture flows with ExecutionContext. Capture the launch UI
    // culture before the first override, not when FollowSystem is selected.
    // Reopening the app picks up a changed Windows display language.
    internal static void ApplyCulture()
    {
        bool changed = false;
        lock (LanguageGate)
        {
            _systemUiCulture ??= CultureInfo.CurrentUICulture;
            try
            {
                var saved = (AppLanguage)ReadLanguage();
                changed = _language != saved;
                _language = saved;
                _savedChoiceKnown = true;
            }
            catch (Exception error) when (PreferenceUnavailable(error))
            {
                // Keep the last confirmed language. An explicit choice, even
                // the fallback language, must be able to retry persistence.
                _savedChoiceKnown = false;
            }
        }
        ApplyCurrentCulture();
        if (changed) CultureChanged?.Invoke();
    }

    private static CultureInfo UiCulture => Language switch
    {
        AppLanguage.Chinese => CultureInfo.GetCultureInfo("zh-CN"),
        AppLanguage.English => CultureInfo.GetCultureInfo("en-US"),
        _ => _systemUiCulture ?? CultureInfo.CurrentUICulture,
    };

    internal static bool IsEnglish => !UiCulture.TwoLetterISOLanguageName.Equals("zh", StringComparison.OrdinalIgnoreCase);

    internal static void ApplyCurrentCulture() => CultureInfo.CurrentUICulture = UiCulture;

    /// <summary>Resolves a UI string in the active language; English falls back to the Chinese source when untranslated.</summary>
    internal static string T(string key) => T(key, IsEnglish);

    // Use one display language for all labels in a single page refresh.
    internal static string T(string key, bool english) => !english ? key
        : English.TryGetValue(key, out var value) ? value : key;

    // A filter groups images; a row names one image.
    internal static string ImageKind(bool english) => english ? "Image" : "图片";

    // English dictionary: keys are the Chinese source strings. Keys not present here remain
    // Chinese in the English UI until migrated.
    internal static readonly IReadOnlyDictionary<string, string> English = new Dictionary<string, string>
    {
        // Connection welcome
        ["连接你的文件空间"] = "Connect to your file space",
        ["浏览、整理和播放服务器里的文件。"] = "Browse, organize, and play files from your server.",
        ["部署本地服务端"] = "Set up local server",
        ["打开本地服务端页面"] = "Open local server settings",
        ["在这台电脑上配置和管理共享服务"] = "Set up and manage a file server on this PC.",

        // Menu bar — 文件
        ["新建"] = "New",
        ["文件夹"] = "Folder",
        ["空文件"] = "Empty file",
        ["上传文件"] = "Upload",
        ["选择文件…"] = "Choose file…",
        ["选择文件夹…"] = "Choose folder…",
        ["下载"] = "Download",
        ["下载记录"] = "Download history",
        ["上传记录"] = "Upload history",
        ["详细信息"] = "Details",
        ["收藏"] = "Favorite",
        ["标记"] = "Tag",
        ["上次操作的完整结果"] = "Last operation result",
        // 内置预览。标题栏只显示第一行，大小上限应在标题中可见。
        ["PDF 超过 64 MiB"] = "PDF exceeds 64 MiB",
        ["ZIP 超过 64 MiB"] = "ZIP exceeds 64 MiB",
        ["文本超过 4 MiB"] = "Text exceeds 4 MiB",
        ["预览服务不可用"] = "Preview unavailable",
        ["暂不支持打开此文件"] = "Unsupported format",
        ["可下载后使用本机应用打开。"] = "Download a copy to open in a local app.",
        // 文件工具栏与当前目录搜索
        ["上传"] = "Upload",
        ["上传文件或文件夹"] = "Upload files or folders",
        ["移动还需要创建权限。"] = "Moving files also requires permission to create items.",
        ["下载所选项目"] = "Download selected items",
        ["当前账号没有下载权限。"] = "This account cannot download files.",
        ["下载尚未就绪，请检查当前连接。"] = "Downloads are not ready. Check your connection.",
        ["请先打开一个目录。"] = "Open a folder first.",
        ["目录仍在加载，请稍候。"] = "The folder is still loading. Please wait.",
        ["下载操作进行中，请稍候。"] = "A download operation is in progress. Please wait.",
        ["请先选择要下载的项目。"] = "Select items to download first.",
        ["更多文件操作"] = "More file actions",
        ["取消收藏"] = "Remove from favorites",
        ["返回"] = "Back",
        ["前进"] = "Forward",
        ["上一级"] = "Up one level",
        ["刷新目录"] = "Refresh folder",
        ["目录导航"] = "Folder navigation",
        ["编辑路径"] = "Edit path",
        ["目录路径，按 Enter 导航，Esc 取消"] = "Folder path. Press Enter to go or Esc to cancel.",
        ["输入目录路径"] = "Enter a folder path",
        ["Enter 导航，Esc 取消"] = "Enter to go, Esc to cancel",
        ["搜索文件"] = "Search files",
        ["筛选与搜索文件"] = "Filter and search files",
        ["筛选与搜索文件（已筛选）"] = "Filter and search files (filtered)",
        ["输入文件名"] = "Enter a file name",
        ["输入文件名筛选当前列表"] = "Filter this list by name",
        ["收起"] = "Close",
        ["清除名称筛选"] = "Clear name filter",
        ["清除"] = "Clear",
        ["名称含“{0}”"] = "Name contains “{0}”",
        ["已加载 {0:N0} 项 · 匹配 {1:N0} 项"] = "Loaded: {0:N0} · Matches: {1:N0}",
        ["搜索此处及子目录"] = "Search here and in subfolders",
        ["已加载"] = "Loaded",
        ["当前列表"] = "Current list",
        ["重新加载"] = "Reload",
        ["清除筛选"] = "Clear filters",
        ["没有匹配的文件"] = "No matching files",
        ["这个目录还没有文件"] = "This folder is empty",
        ["清除筛选，查看当前目录的全部项目。"] = "Clear filters to see everything in this folder.",
        ["可以刷新目录，查看服务器上的最新内容。"] = "Refresh to check for new files on the server.",
        ["输入筛选当前列表，按 Enter 搜索当前目录及子目录"] = "Type to filter the list. Press Enter to search this folder and its subfolders.",
        ["关闭文件搜索"] = "Close file search",
        ["名称"] = "Name",
        ["类型"] = "Type",
        ["大小"] = "Size",
        ["修改时间"] = "Modified",
        ["文件列表"] = "File list",
        ["文件排序"] = "Sort files",
        ["排序"] = "Sort by",
        ["升序"] = "ascending",
        ["降序"] = "descending",
        ["文件类型筛选，可多选"] = "Filter by file type, multiple selections allowed",
        ["此目录 · 可多选"] = "This folder · select any",
        ["全部类型"] = "All types",
        ["显示全部类型，可多选"] = "Show all types. Select one or more to filter.",
        ["图片"] = "Images",
        ["音频"] = "Audio",
        ["视频"] = "Video",
        ["配置文件"] = "Config files",
        ["代码文件"] = "Code",
        ["文件布局"] = "File layout",
        ["图标大小"] = "Icon size",
        ["小"] = "Small",
        ["中"] = "Medium",
        ["大"] = "Large",
        ["超大"] = "Extra large",
        ["服务器搜索"] = "Search server",
        ["最近访问"] = "Recent",
        ["传输中心"] = "Transfers",
        ["语言：跟随系统"] = "Language: System default",
        ["语言：简体中文"] = "Language: 简体中文",
        ["语言：英语（部分翻译）"] = "Language: English (partial)",
        ["名称 ↑"] = "Name ↑",
        ["名称 ↓"] = "Name ↓",
        ["修改时间 ↑"] = "Modified ↑",
        ["修改时间 ↓"] = "Modified ↓",
        ["大小 ↑"] = "Size ↑",
        ["大小 ↓"] = "Size ↓",
        ["类型 ↑"] = "Type ↑",
        ["类型 ↓"] = "Type ↓",
        // 文件预览
        ["位置"] = "Location",
        ["文件预览"] = "File preview",
        ["关闭预览"] = "Close preview",
        ["请扩大窗口以使用预览"] = "Widen the window to use preview",
        ["选择一个文件或文件夹"] = "Select a file or folder",
        ["预览仅支持单个项目"] = "Preview is available for one item at a time",
        ["目录加载完毕后可查看预览。"] = "Preview is available once the folder has loaded.",
        ["只保留一个选中项目即可查看。"] = "Select just one item to preview it.",
        ["在左侧选择一项，查看位置、修改时间和可用预览。"] = "Select an item to see its location, modified time, and available preview.",
        ["重试缩略图"] = "Retry thumbnail",
        ["缩略图加载失败，可重试或直接打开图片。"] = "Thumbnail couldn’t load. Retry or open the image.",
        ["没有下载权限，仅显示图片信息。"] = "Download permission is required. Showing image information only.",
        ["没有下载权限，仅显示文件信息。"] = "Download permission is required. Showing file information only.",
        ["此文件类型暂不支持打开，仅显示文件信息。"] = "This file type cannot be opened. Showing file information only.",
        ["当前连接不提供缩略图，可直接打开图片。"] = "This connection doesn’t provide thumbnails. You can still open the image.",
        ["加载缩略图"] = "Load thumbnail",
        ["正在加载缩略图…"] = "Loading thumbnail…",
        ["缩略图暂不可用，可重试。"] = "Thumbnail unavailable. You can retry.",
        ["当前连接无法读取缩略图。"] = "Thumbnails aren’t available for this connection.",
        ["仅显示文件信息。"] = "Showing file information only.",
        ["文件空间"] = "File space",
        ["管理与任务"] = "Tasks & tools",
        // 独立图片查看器
        ["上一张"] = "Previous image",
        ["下一张"] = "Next image",
        ["全屏 (F11)"] = "Fullscreen (F11)",
        ["退出全屏 (F11)"] = "Exit fullscreen (F11)",
        ["全屏切换失败，请重试。"] = "Couldn't switch fullscreen mode. Try again.",
        ["图片列表"] = "Image list",
        ["缩略图大小"] = "Thumbnail size",
        ["重试"] = "Retry",
        // 侧栏与行内类型
        ["我的文件"] = "My files",
        ["我的文件根目录"] = "My files root",
        ["影视中心"] = "Cinema",
        ["在独立窗口打开影视中心"] = "Open Cinema in a separate window",
        ["连接服务器"] = "Connect to server",
        ["切换连接"] = "Switch connection",
        ["本地服务端"] = "Local server",
        ["设置"] = "Settings",
        ["隐藏导航侧栏"] = "Hide sidebar",
        ["显示导航侧栏"] = "Show sidebar",
        ["展开导航侧栏"] = "Expand sidebar",
        ["折叠导航侧栏"] = "Collapse sidebar",
        ["关闭导航侧栏"] = "Close sidebar",
        ["调整导航侧栏宽度，方向键调整"] = "Resize sidebar with the arrow keys",
        ["拖动调整侧栏宽度，或使用左右方向键"] = "Drag or use the left and right arrow keys to resize the sidebar",
        ["当前位置"] = "Current location",
        ["文件网格"] = "File grid",
        ["文本"] = "Text",
        ["{0} 文件"] = "{0} file",
        ["文件任务"] = "File tasks",
        ["存储工具"] = "Storage tools",
        // 应用菜单与文件状态栏
        ["文件"] = "File",
        ["编辑"] = "Edit",
        ["工具"] = "Tools",
        ["应用菜单"] = "Application menu",
        ["已展开"] = "Expanded",
        ["已收起"] = "Collapsed",
        ["连接服务器…"] = "Connect to server…",
        ["切换连接…"] = "Switch connection…",
        ["文件夹…"] = "Folder…",
        ["空文件…"] = "Empty file…",
        ["上传文件…"] = "Upload files…",
        ["退出"] = "Exit",
        ["重命名…"] = "Rename…",
        ["取消选择"] = "Clear selection",
        ["界面主题"] = "Theme",
        ["浅色"] = "Light",
        ["深色"] = "Dark",
        ["外观与交互…"] = "Appearance & interaction…",
        ["打开方式…"] = "Open with…",
        ["关闭窗口后保留在托盘"] = "Keep in system tray when closed",
        ["本地服务端…"] = "Local server…",
        ["分享管理…"] = "Manage shares…",
        ["设置…"] = "Settings…",
        ["管理收藏与标签"] = "Manage favorites & tags",
        ["分享管理"] = "Manage shares",
        ["修改当前账户密码"] = "Change current account password",
        ["缓存与存储设置"] = "Cache & storage settings",
        ["打开设置页"] = "Open settings",
        ["取消加载"] = "Cancel loading",
        ["正在加载目录…"] = "Loading folder…",
        ["尚未连接"] = "Not connected",
        ["{0} 个项目"] = "{0} items",
        ["1 个项目"] = "1 item",
        ["已选择 {0} 个"] = "{0} selected",
        ["双击或按 Enter 打开"] = "Double-click or press Enter to open",
        ["回收站"] = "Trash",
        ["管理收藏与标签…"] = "Manage favorites & tags…",
        ["修改密码…"] = "Change password…",
        ["退出登录"] = "Sign out",
        ["缓存与存储…"] = "Cache & storage…",
        ["帮助"] = "Help",
        ["键盘快捷键"] = "Keyboard shortcuts",
        ["关于"] = "About",
        // 视图
        ["视图"] = "View",
        ["详细网格"] = "Detailed grid",
        ["紧凑网格"] = "Compact grid",
        ["无界网格"] = "Windows icons",
        ["详细列表"] = "Details list",
        ["紧凑列表"] = "Compact list",
        ["粘贴"] = "Paste",
        ["刷新"] = "Refresh",
        ["全选"] = "Select all",
        // 批量/详情
        ["打开"] = "Open",
        ["下载到默认目录…"] = "Download to default folder…",
        ["下载另存为…"] = "Download as…",
        ["下载为 ZIP…"] = "Download as ZIP…",
        ["复制"] = "Copy",
        ["剪切"] = "Cut",
        ["移动到…"] = "Move to…",
        ["复制到…"] = "Copy to…",
        ["重命名"] = "Rename",
        ["批量重命名…"] = "Batch rename…",
        ["移入回收站…"] = "Move to trash…",
        // 语言选择器
        ["语言"] = "Language",
        ["语言未保存"] = "Language not saved",
        ["仍使用原来的语言。请检查设置权限后重试。"] = "Your language is unchanged. Check your permissions and try again.",
        ["跟随系统"] = "Follow system",
        ["简体中文"] = "简体中文",
        ["English"] = "English",
        // 存储/传输常见
        ["暂停"] = "Pause",
        ["继续"] = "Resume",
        ["取消"] = "Cancel",
        ["删除"] = "Delete",
        ["确定"] = "OK",
        ["保存"] = "Save",
        ["关闭"] = "Close",
        ["正在加载…"] = "Loading…",
    };
}
