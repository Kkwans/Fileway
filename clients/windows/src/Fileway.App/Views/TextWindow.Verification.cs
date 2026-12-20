using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Views;

public sealed partial class TextWindow
{
    private enum SaveState { Conflict, Unknown, Confirmed }

    private sealed record PendingSave(string Text, SaveState State)
    {
        public override string ToString() => State.ToString();
    }

    private PendingSave? _pendingSave;
    private readonly Button _verifyButton = new() { Content = "核对服务器", Visibility = Visibility.Collapsed };

    private string DiscardWarning => _pendingSave?.State switch
    {
        SaveState.Unknown => "上一次保存可能已生效。放弃草稿无法撤销服务器上的修改，请先核对或复制草稿。",
        SaveState.Conflict => "服务器拒绝了上一次保存。放弃后将失去本地修改，可先返回编辑并复制草稿。",
        _ => "尚未保存的本地修改将丢失。",
    };

    private async Task VerifySaveAsync()
    {
        if (_pendingSave is not { } pending || _closed || Detached || _saving || _confirmingClose || _switchingMarkdown) return;
        _saving = true;
        _text.IsReadOnly = true;
        UpdateCommands();
        try
        {
            if (_visualEditing && _markdownEditor is { } editor)
            {
                editor.SetEditable(false);
                _visualDraft = await editor.SnapshotAsync(_lifetime.Token);
                _dirty = IsEdited(_visualDraft);
            }
            if (_closed || Detached) return;
            ShowBanner("正在读取服务器版本，不会再次提交…", error: false);
            var current = await _service.OpenAsync(_resource, _remoteLifetime.Token);
            if (_closed || Detached) return;
            if (current.Edit is not null && current.Text == pending.Text && current.EncodingName == _encodingName)
            {
                _rawText = current.Text;
                _lineEndings = TextEditPolicy.LineEndings(_rawText);
                _contentLength = current.DeclaredLength;
                _expectation = _canModify ? current.Edit : null;
                _pendingSave = null;
                _dirty = _editing && _draft != _rawText;
                if (_isTable) _grid = CsvGridParser.Parse(_rawText, CsvGridParser.DetectDelimiter(_rawText, _resource.DisplayName));
                _banner.Visibility = Visibility.Collapsed;
                ShowToast(_dirty ? "服务器与上次提交一致。后续修改仍在草稿中。" : "已核对，服务器与上次提交的内容一致。");
                return;
            }
            var message = current.Edit is null ? "未取得稳定且可无损编辑的服务器版本。"
                : "服务器内容或编码与上次提交不一致。";
            ShowBanner(message + "请复制本地内容，重新打开文件后再合并修改。", error: true);
            var panel = new StackPanel { Spacing = 8, MaxWidth = 460 };
            panel.Children.Add(new TextBlock { Text = message + "本次仅作只读比对。", TextWrapping = TextWrapping.Wrap });
            AddVersion($"服务器 · {current.EncodingName} · {TextEditPolicy.LineEndings(current.Text)}", current.Text);
            var local = _editing ? _draft : _rawText;
            AddVersion($"本地 · {_encodingName} · {TextEditPolicy.LineEndings(local)}", local);
            var dialog = new ContentDialog
            {
                XamlRoot = _text.XamlRoot, RequestedTheme = _text.ActualTheme, Title = "核对保存结果",
                Content = new ScrollViewer { Content = panel, MaxHeight = DialogOrdering.ContentMaxHeight(_root, 440) },
                PrimaryButtonText = _editing ? "复制草稿" : "复制本地内容", CloseButtonText = "关闭",
                DefaultButton = ContentDialogButton.Close,
            };
            if (await ShowRemoteDialogAsync(dialog) == ContentDialogResult.Primary && !_closed && !Detached) CopyAll();

            void AddVersion(string title, string content)
            {
                panel.Children.Add(new TextBlock { Text = title, TextWrapping = TextWrapping.Wrap });
                panel.Children.Add(new TextBox { IsReadOnly = true, AcceptsReturn = true,
                    Text = content, Height = 140, TextWrapping = TextWrapping.Wrap });
            }
        }
        catch (Exception)
        {
            if (!_closed && !Detached) ShowBanner("核对未完成，本地内容已保留。可稍后重新核对或复制本地内容。", error: true);
        }
        finally
        {
            _saving = false;
            if (!_closed) { RestoreEditingInput(); UpdateCommands(); }
        }
    }
}
