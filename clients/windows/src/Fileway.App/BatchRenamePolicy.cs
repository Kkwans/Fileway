using System.Globalization;
using System.Text;
using Fileway.Core.Contracts;

namespace Fileway.App;

internal enum RenameRule { Prefix, Suffix, Replace, Number }

internal sealed record RenameOptions(RenameRule Rule, string Text, string Search, string Start, string Padding, bool KeepExtension)
{
    public override string ToString() => Rule.ToString();
}

internal sealed record RenameChange(RemoteResourceRef Source, string Name, string? Error)
{
    internal bool Changed => Source.DisplayName != Name;
    public override string ToString() => "RenameChange (private names redacted)";
}

internal static class BatchRenamePolicy
{
    private static readonly UTF8Encoding StrictUtf8 = new(false, true);

    internal static RenameChange[] Preview(IReadOnlyList<RemoteFile> files, RenameOptions options,
        IReadOnlyDictionary<int, string> overrides)
    {
        var changes = new RenameChange[files.Count];
        var startValid = int.TryParse(options.Start, NumberStyles.None, CultureInfo.InvariantCulture, out int start) && start <= 999999999;
        var paddingValid = int.TryParse(options.Padding, NumberStyles.None, CultureInfo.InvariantCulture, out int padding) && padding is >= 1 and <= 8;
        var targets = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var duplicates = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        for (int i = 0; i < files.Count; i++)
        {
            var file = files[i];
            string old = file.Resource.DisplayName;
            int dot = file.IsDirectory || !options.KeepExtension ? -1 : old.LastIndexOf('.');
            string stem = dot > 0 ? old[..dot] : old;
            string extension = dot > 0 ? old[dot..] : "";
            string? error = null;
            if (!overrides.TryGetValue(i, out var name))
            {
                if (options.Rule == RenameRule.Number && (!startValid || !paddingValid))
                    error = "起始序号应为 0–999999999，位数应为 1–8";
                name = options.Rule switch
                {
                    RenameRule.Prefix => options.Text + old,
                    RenameRule.Suffix => stem + options.Text + extension,
                    RenameRule.Replace when options.Search.Length != 0 =>
                        stem.Replace(options.Search, options.Text, StringComparison.Ordinal) + extension,
                    RenameRule.Number when error is null => options.Text +
                        (start + i).ToString("D" + padding.ToString(CultureInfo.InvariantCulture), CultureInfo.InvariantCulture) + extension,
                    _ => old,
                };
                if (name != old && old.Contains('\uFFFD') && name.Contains('\uFFFD')) error = "原名有无法识别的字符，请手动修正";
            }
            if (name != old) error ??= Validate(name);
            if (!targets.Add(name)) duplicates.Add(name);
            changes[i] = new(file.Resource, name, error);
        }
        for (int i = 0; i < changes.Length; i++)
            if (changes[i].Changed && changes[i].Error is null && duplicates.Contains(changes[i].Name))
                changes[i] = changes[i] with { Error = "与其他目标重名（忽略大小写）" };
        return changes;
    }

    private static string? Validate(string name)
    {
        if (string.IsNullOrWhiteSpace(name) || name is "." or "..") return "名称不能为空、. 或 ..";
        if (name != name.Trim()) return "请移除首尾空格";
        if (name.Any(c => c is '/' or '\\' || char.IsControl(c))) return "名称含路径分隔符或控制字符";
        if (name.Length > 255) return "名称超过 255 个字符";
        try { _ = StrictUtf8.GetByteCount(name); return null; }
        catch (EncoderFallbackException) { return "名称含无效字符"; }
    }
}
