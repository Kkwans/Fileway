#requires -Version 7.2
[CmdletBinding()]
param(
    [string] $AppPath,
    [string] $MediaPath,
    [Parameter(Mandatory)][string] $WinAppPath,
    [Parameter(Mandatory)][string] $OutputRoot,
    [switch] $PreflightOnly,
    [switch] $CaptureShutdownStack,
    [ValidateSet('Full', 'MinimalPlayback', 'MainWithOpenPlayer')]
    [string] $ShutdownScenario = 'Full'
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

# Commands and JSON shapes are pinned to the actual v0.7.1 documentation:
# https://github.com/microsoft/winappCli/blob/v0.7.1/docs/ui-automation.md
# https://github.com/microsoft/winappCli/blob/v0.7.1/plugins/winapp/skills/winapp-ui-automation/references/ui-json-envelope.md
# Raw CLI output, UIA trees, application stdout, paths and exception messages are
# deliberately not retained. The output directory is a fixed PNG/JSON allowlist.
$allowedArtifacts = @('report.json', 'events.jsonl', 'preflight.png', 'preflight-smoke.png',
    'moving-1.png', 'moving-2.png', 'settings-1.png', 'settings-2.png', 'settings-3.png',
    'paused-1.png', 'paused-2.png', 'resumed-1.png', 'resumed-2.png', 'fullscreen.png', 'windowed.png',
    'player-responsiveness.json')
$script:root = $null
$script:process = $null
$script:probe = $null
$script:privateRoot = $null
$script:fixtureStream = $null
$script:shutdownDebugger = $null
$script:shutdownDebuggerOutput = $null
$script:shutdownDebuggerError = $null
$script:cdbPath = $null
$script:ntdllPath = $null
$script:appStartTicks = 0L
$script:shutdownDebuggerAttached = $false
$script:debuggerAttachPhase = 0
$script:responsivenessTimingsRecorded = $false
$script:shutdownWindows = @{ main = [IntPtr]::Zero; player = [IntPtr]::Zero; hud = [IntPtr]::Zero }
$script:hosts = [System.Collections.Generic.List[System.Diagnostics.Process]]::new()
$script:seenSettingsWindows = [System.Collections.Generic.HashSet[IntPtr]]::new()
$script:stage = 'output-validation'
$script:completed = [System.Collections.Generic.List[string]]::new()
$script:commands = [System.Collections.Generic.List[object]]::new()
$script:clock = [System.Diagnostics.Stopwatch]::StartNew()
$script:checks = [ordered]@{ interactiveDesktop = $false; uia = $false; capture = $false; actualVideoPixels = $false }
$script:oldWorkflow = $env:WINAPP_UI_WORKFLOW_ID
$script:oldTelemetry = $env:WINAPP_CLI_TELEMETRY_OPTOUT

function Stop-Smoke([string] $Code, [switch] $EnvironmentBlocked) {
    $errorObject = [System.InvalidOperationException]::new($Code)
    $errorObject.Data['smokeCode'] = $Code
    $errorObject.Data['smokeStatus'] = $(if ($EnvironmentBlocked) { 'environment-blocked' } else { 'failed' })
    throw $errorObject
}

function Assert-ExternalPath([string] $Value) {
    if (-not [System.IO.Path]::IsPathFullyQualified($Value)) { Stop-Smoke 'absolute_path_required' }
    $path = [System.IO.Path]::GetFullPath($Value)
    $item = [System.IO.DirectoryInfo]::new($path)
    while ($null -ne $item) {
        if ($item.Exists -and ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) { Stop-Smoke 'reparse_path_rejected' }
        $marker = Join-Path $item.FullName '.git'
        if ([System.IO.File]::Exists($marker) -or [System.IO.File]::Exists((Join-Path $marker 'HEAD'))) { Stop-Smoke 'private_output_inside_git' }
        $item = $item.Parent
    }
    return $path
}

function Artifact-Path([string] $Name) {
    if ($Name -notin $allowedArtifacts) { Stop-Smoke 'artifact_name_not_allowed' }
    if ($Name.EndsWith('.png', [StringComparison]::Ordinal)) { return Join-Path (Join-Path $script:root 'screenshots') $Name }
    return Join-Path $script:root $Name
}

function Write-Json([string] $Name, $Value) {
    $text = $Value | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Artifact-Path $Name), $text + "`n", [System.Text.UTF8Encoding]::new($false))
}

function Complete-Step([string] $Name, $Details = @{}) {
    $script:completed.Add($Name)
    $entry = [ordered]@{ kind = 'step'; step = $Name; elapsedMilliseconds = $script:clock.ElapsedMilliseconds; status = 'passed'; details = $Details }
    [System.IO.File]::AppendAllText((Artifact-Path 'events.jsonl'), (($entry | ConvertTo-Json -Depth 4 -Compress) + "`n"), [System.Text.UTF8Encoding]::new($false))
}

function Record-Observation([string] $Name, $Details) {
    $entry = [ordered]@{ kind = 'observation'; observation = $Name; elapsedMilliseconds = $script:clock.ElapsedMilliseconds; details = $Details }
    [System.IO.File]::AppendAllText((Artifact-Path 'events.jsonl'), (($entry | ConvertTo-Json -Depth 4 -Compress) + "`n"), [System.Text.UTF8Encoding]::new($false))
}

function Invoke-WinApp([string[]] $Arguments, [switch] $PlainText) {
    $start = [System.Diagnostics.ProcessStartInfo]::new($WinAppPath)
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    foreach ($argument in $Arguments) { $start.ArgumentList.Add($argument) }
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $command = [System.Diagnostics.Process]::Start($start)
    try {
        $stdout = $command.StandardOutput.ReadToEndAsync()
        $stderr = $command.StandardError.ReadToEndAsync()
        if (-not $command.WaitForExit(15000)) {
            $command.Kill($true)
            Stop-Smoke 'winapp_command_timeout'
        }
        $raw = $stdout.GetAwaiter().GetResult()
        $errorText = $stderr.GetAwaiter().GetResult()
        $code = 'ok'
        if ($command.ExitCode -ne 0) {
            $code = 'winapp_command_failed'
            try {
                $envelope = $errorText | ConvertFrom-Json -AsHashtable
                if ($envelope.error.code -match '^[a-z_]{1,64}$') { $code = $envelope.error.code }
            } catch { }
        }
        $verb = if ($Arguments[0] -eq 'ui' -and $Arguments.Count -gt 1) { $Arguments[1] } else { 'version' }
        $entry = [ordered]@{ kind = 'command'; stage = $script:stage; verb = $verb; durationMilliseconds = $watch.ElapsedMilliseconds; exitCode = $command.ExitCode; code = $code }
        $script:commands.Add($entry)
        [System.IO.File]::AppendAllText((Artifact-Path 'events.jsonl'), (($entry | ConvertTo-Json -Compress) + "`n"), [System.Text.UTF8Encoding]::new($false))
        if ($command.ExitCode -ne 0) {
            $environmentCodes = @('no_interactive_desktop', 'foreground_not_target', 'desktop_coordination_unavailable', 'capture_failed', 'no_target')
            Stop-Smoke $code -EnvironmentBlocked:($code -in $environmentCodes -or $script:stage -eq 'preflight')
        }
        if ($raw.Length -gt 1048576 -or $errorText.Length -gt 1048576) { Stop-Smoke 'winapp_output_too_large' }
        if ($PlainText) { return $raw }
        try { return ($raw | ConvertFrom-Json -AsHashtable) } catch { Stop-Smoke 'winapp_json_contract_mismatch' }
    }
    finally { $command.Dispose() }
}

function Wait-Condition([scriptblock] $Predicate, [string] $Code, [int] $TimeoutMilliseconds = 8000) {
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    while ($watch.ElapsedMilliseconds -lt $TimeoutMilliseconds) {
        $value = & $Predicate
        if ($value) { return $value }
        if ($script:process -and $script:process.HasExited) { Stop-Smoke 'app_exited_early' }
        Start-Sleep -Milliseconds 100
    }
    Stop-Smoke $Code
}

# In-memory P/Invoke helper, PNG encoding and pixel decoder. No extra assembly,
# installed capture package, persistent desktop hook, or application patch.
$nativeSource = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace Fileway.PlayerSmoke {
    [StructLayout(LayoutKind.Sequential)] public struct Bounds {
        public int Left, Top, Right, Bottom;
        public int Width { get { return Right - Left; } }
        public int Height { get { return Bottom - Top; } }
    }
    [StructLayout(LayoutKind.Sequential)] struct BitmapInfo {
        public uint Size; public int Width, Height; public ushort Planes, BitCount;
        public uint Compression, SizeImage; public int XPels, YPels; public uint Used, Important;
    }
    [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] struct WindowClass {
        public uint Style; public IntPtr Procedure; public int ClassExtra, WindowExtra;
        public IntPtr Instance, Icon, Cursor, Background;
        public string MenuName, ClassName;
    }
    [StructLayout(LayoutKind.Sequential)] struct Message {
        public IntPtr Window; public uint Id; public UIntPtr WParam; public IntPtr LParam;
        public uint Time; public int X, Y; public uint Private;
    }
    [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] struct ProcessEntry {
        public uint Size,Usage,ProcessId; public UIntPtr DefaultHeap; public uint ModuleId,Threads,ParentProcessId;
        public int Priority; public uint Flags;
        [MarshalAs(UnmanagedType.ByValTStr,SizeConst=260)] public string Executable;
    }
    delegate bool EnumProc(IntPtr window, IntPtr argument);
    delegate IntPtr WindowProc(IntPtr window, uint message, UIntPtr wParam, IntPtr lParam);

    public sealed class ShutdownStage {
        public readonly int SchemaVersion=1, Stage, UiThread;
        internal ShutdownStage(int stage,int uiThread) { Stage=stage; UiThread=uiThread; }
    }

    // This is deliberately a narrow reader for the app's fixed numeric JSONL
    // contract, not a general JSON parser. Validate the whole bounded file
    // before returning any records; never return raw bytes, text, or paths.
    public static class ShutdownEvidence {
        const int MaximumBytes=4096, MaximumLines=16, MaximumLineLength=256;
        static InvalidDataException Invalid() { return new InvalidDataException("shutdown_evidence_invalid"); }
        public static ShutdownStage[] Read(string dataRoot) {
            if(string.IsNullOrEmpty(dataRoot)||!Path.IsPathFullyQualified(dataRoot)) throw Invalid();
            string directory=Path.Combine(dataRoot,"diagnostics");
            string path=Path.Combine(directory,"shutdown.jsonl");
            if(!File.Exists(path)) return Array.Empty<ShutdownStage>();
            for(var parent=new DirectoryInfo(directory);parent!=null;parent=parent.Parent)
                if((parent.Attributes&FileAttributes.ReparsePoint)!=0) throw Invalid();
            if((File.GetAttributes(path)&FileAttributes.ReparsePoint)!=0) throw Invalid();
            byte[] bytes=new byte[MaximumBytes+1]; int count=0;
            using(var stream=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.ReadWrite)) {
                if(stream.Length>MaximumBytes) throw Invalid();
                while(count<bytes.Length) {
                    int read=stream.Read(bytes,count,bytes.Length-count);
                    if(read==0) break;
                    count+=read;
                }
            }
            if(count==0||count>MaximumBytes||bytes[count-1]!=(byte)'\n') throw Invalid();
            string[] lines=new UTF8Encoding(false,true).GetString(bytes,0,count).Split('\n');
            if(lines.Length-1>MaximumLines) throw Invalid();
            var records=new List<ShutdownStage>();
            for(int index=0;index<lines.Length-1;index++) {
                string line=lines[index];
                if(line.EndsWith("\r",StringComparison.Ordinal)) line=line.Substring(0,line.Length-1);
                if(line.Length>MaximumLineLength) throw Invalid();
                line=line.Trim(' ','\t');
                if(line.Length<2||line[0]!='{'||line[line.Length-1]!='}') throw Invalid();
                string[] fields=line.Substring(1,line.Length-2).Split(',');
                if(fields.Length!=3) throw Invalid();
                var values=new Dictionary<string,int>(StringComparer.Ordinal);
                foreach(string field in fields) {
                    string[] pair=field.Split(':');
                    if(pair.Length!=2) throw Invalid();
                    string key=pair[0].Trim(' ','\t'), value=pair[1].Trim(' ','\t');
                    if(key!="\"schemaVersion\""&&key!="\"stage\""&&key!="\"uiThread\"") throw Invalid();
                    if(values.ContainsKey(key)||value.Length<1||value.Length>2||(value.Length==2&&value[0]=='0')) throw Invalid();
                    int number=0;
                    foreach(char digit in value) {
                        if(digit<'0'||digit>'9') throw Invalid();
                        number=number*10+digit-'0';
                    }
                    values.Add(key,number);
                }
                int schema=values["\"schemaVersion\""], stage=values["\"stage\""], uiThread=values["\"uiThread\""];
                if(schema!=1||stage<1||stage>13||uiThread>1) throw Invalid();
                records.Add(new ShutdownStage(stage,uiThread));
            }
            return records.ToArray();
        }
    }

    public sealed class InternalTiming {
        public readonly int Metric, StartEvent;
        public readonly long Value, StartSequence, EndSequence, DurationMicroseconds;
        internal InternalTiming(int metric,int startEvent,long value,long start,long end,long duration) {
            Metric=metric; StartEvent=startEvent; Value=value; StartSequence=start; EndSequence=end; DurationMicroseconds=duration;
        }
    }
    public static class ResponsivenessEvidence {
        // Existing app-handler/presenter events only: never physical input-to-pixel
        // latency. A missing or ambiguous endpoint cannot produce a measurement.
        // The numeric report is also consumed from a packaged app without its
        // sources. The offline contract compares every name/ID with the app.
        enum AppEvent : long {
            CaptureStarted, PointerPressed, FullscreenInput, SettingsInput, SettingsPresentBegin,
            NativeFullscreenInput, FullscreenUiEntered, FullscreenPresenterBegin, FullscreenPresenterEnd,
            SettingsCreateBegin, SettingsCreateEnd, SettingsMeasureBegin, SettingsMeasureEnd,
            SettingsShowBegin, SettingsShowEnd, SettingsLayoutBegin, SettingsLayoutEnd,
            SettingsActivateBegin, SettingsActivateEnd, HitTestDuration, SnapshotApplyDuration,
            BoundsDuration, OverlayActivation, SettingsActivation, OverlayVisibility, UiProbeQueued,
            UiProbeCompleted, UiProbeRejected, UiProbePending, SubtitlePickerConstructionFailed,
            SubtitlePickerConfigurationFailed, SubtitlePickerOpenFailed, SubtitleFileInspectFailed,
            SubtitleLoadFailed, SeekDispatched, SeekCommandAccepted, SeekPositionObserved,
            HudMoveDuration, HudResizeDuration, VideoChildResizeDuration, OverlaySyncDuration,
            SettingsCreateStage, FullscreenTransitionFailure
        }

        static bool ValidValue(AppEvent kind,long value) {
            switch(kind) {
                case AppEvent.CaptureStarted: case AppEvent.PointerPressed: case AppEvent.FullscreenInput:
                case AppEvent.SettingsPresentBegin: case AppEvent.NativeFullscreenInput:
                case AppEvent.SettingsCreateBegin: case AppEvent.SettingsCreateEnd:
                case AppEvent.SettingsMeasureBegin: case AppEvent.SettingsMeasureEnd:
                case AppEvent.SettingsShowBegin: case AppEvent.SettingsShowEnd:
                case AppEvent.SettingsActivateBegin: case AppEvent.SettingsActivateEnd:
                    return value==0;
                case AppEvent.SettingsInput: return value>=1 && value<=8;
                case AppEvent.FullscreenUiEntered: case AppEvent.FullscreenPresenterBegin:
                case AppEvent.FullscreenPresenterEnd: case AppEvent.OverlayVisibility:
                    return value==0 || value==1;
                case AppEvent.SettingsLayoutBegin: case AppEvent.SettingsLayoutEnd:
                    return value==1 || value==2;
                case AppEvent.OverlayActivation: case AppEvent.SettingsActivation:
                    return value>=0 && value<=2;
                case AppEvent.HitTestDuration: case AppEvent.SnapshotApplyDuration: case AppEvent.BoundsDuration:
                case AppEvent.UiProbeCompleted: case AppEvent.UiProbePending: case AppEvent.HudMoveDuration:
                case AppEvent.HudResizeDuration: case AppEvent.VideoChildResizeDuration: case AppEvent.OverlaySyncDuration:
                    return value>=0;
                case AppEvent.UiProbeQueued: case AppEvent.UiProbeRejected:
                case AppEvent.SeekDispatched: case AppEvent.SeekCommandAccepted: case AppEvent.SeekPositionObserved:
                    return value>0;
                case AppEvent.SubtitlePickerConstructionFailed: case AppEvent.SubtitlePickerConfigurationFailed:
                case AppEvent.SubtitlePickerOpenFailed: case AppEvent.SubtitleFileInspectFailed: case AppEvent.SubtitleLoadFailed:
                    return value>=int.MinValue && value<=int.MaxValue; // signed HRESULT, not a duration
                case AppEvent.SettingsCreateStage: return value>=1 && value<=6;
                case AppEvent.FullscreenTransitionFailure: return value>=0 && value<=5;
                default: return false;
            }
        }

        // Older recordings have no stage markers. New recordings must have a
        // complete cold (1..5) or reused (6) chain to produce creation samples.
        sealed class Creation {
            readonly long[][] marks = new long[6][];
            int stage;
            public void Reset() { stage=0; marks[0]=null; }
            public void Begin(long[] row) {
                if(marks[0]!=null) { stage=-1; return; }
                marks[0]=row; stage=0;
            }
            public void Mark(long[] row) {
                if(marks[0]==null || stage<0) return;
                var next=(int)row[3];
                if(next==6 && stage==0 && row[1]>=marks[0][1]) { marks[1]=row; stage=6; return; }
                if(next!=stage+1 || next>5 || row[1]<marks[stage][1]) { stage=-1; return; }
                marks[next]=row; stage=next;
            }
            public void End(List<InternalTiming> result,long[] row) {
                var first=marks[0];
                if(first!=null && (stage==0 || stage==5 || stage==6) && row[1]>=marks[stage==6?1:stage][1]) {
                    result.Add(new InternalTiming(4,(int)first[2],stage==0?0:stage==5?1:2,first[0],row[0],row[1]-first[1]));
                    if(stage==5) for(int i=1;i<=5;i++) {
                        var start=marks[i-1]; var end=marks[i];
                        result.Add(new InternalTiming(5,(int)start[2],i,start[0],end[0],end[1]-start[1]));
                    }
                }
                Reset();
            }
        }

        sealed class Seek {
            long[] dispatch,accepted,observed;
            bool ambiguous;
            public void Add(long[] row) {
                switch((AppEvent)row[2]) {
                    case AppEvent.SeekDispatched:
                        if(dispatch!=null) ambiguous=true;
                        dispatch=row; break;
                    case AppEvent.SeekCommandAccepted:
                        if(dispatch==null || accepted!=null) ambiguous=true;
                        accepted=row; break;
                    case AppEvent.SeekPositionObserved:
                        if(dispatch==null || observed!=null) ambiguous=true;
                        observed=row; break;
                }
            }
            public void Emit(List<InternalTiming> result) {
                if(ambiguous || dispatch==null) return;
                AddInterval(result,accepted,6);
                AddInterval(result,observed,7);
            }
            void AddInterval(List<InternalTiming> result,long[] end,int metric) {
                if(end==null || end[1]<dispatch[1]) return;
                result.Add(new InternalTiming(metric,(int)dispatch[2],dispatch[3],dispatch[0],end[0],end[1]-dispatch[1]));
            }
        }

        static void FlushSeeks(List<InternalTiming> result,Dictionary<long,Seek> seeks) {
            foreach(var seek in seeks.Values) seek.Emit(result);
            seeks.Clear();
        }

        sealed class Pending {
            internal int State, Event, Value;
            internal long Sequence, Time;
            internal void Begin(long[] row) {
                if(State!=0) { State=-1; return; }
                State=1; Sequence=row[0]; Time=row[1]; Event=(int)row[2]; Value=(int)row[3];
            }
            internal void End(List<InternalTiming> result,long[] row,int metric,bool matchValue) {
                if(State==1&&row[1]>=Time&&(!matchValue||Value==row[3]))
                    result.Add(new InternalTiming(metric,Event,metric==1?Value:(int)row[3],Sequence,row[0],row[1]-Time));
                State=0;
            }
        }
        public static InternalTiming[] Pair(long[][] rows) {
            if(rows==null||rows.Length>512) throw new InvalidDataException("timing_rows_invalid");
            long previous=0;
            // Validate everything before deriving records, so invalid suffixes
            // cannot leave an apparently valid prefix in exported evidence.
            foreach(var row in rows) {
                if(row==null||row.Length!=4||row[0]<=previous||row[1]<0)
                    throw new InvalidDataException("timing_row_invalid");
                if(!ValidValue((AppEvent)row[2],row[3])) throw new InvalidDataException("timing_event_value_invalid");
                previous=row[0];
            }
            previous=0; var settings=new Pending(); var fullscreenInput=new Pending(); var fullscreenUi=new Pending();
            var result=new List<InternalTiming>();
            var creation=new Creation();
            var seeks=new Dictionary<long,Seek>();
            foreach(var row in rows) {
                if(previous!=0&&row[0]-previous!=1) {
                    settings.State=fullscreenInput.State=fullscreenUi.State=0;
                    creation.Reset();
                    FlushSeeks(result,seeks);
                }
                previous=row[0];
                switch((AppEvent)row[2]) {
                    case AppEvent.SettingsInput: settings.Begin(row); creation.Reset(); break;
                    case AppEvent.SettingsActivateEnd: settings.End(result,row,1,false); creation.Reset(); break;
                    case AppEvent.SettingsCreateBegin: creation.Begin(row); break;
                    case AppEvent.SettingsCreateStage: creation.Mark(row); break;
                    case AppEvent.SettingsCreateEnd: creation.End(result,row); break;
                    case AppEvent.SeekDispatched: case AppEvent.SeekCommandAccepted: case AppEvent.SeekPositionObserved:
                        Seek seek;
                        if(!seeks.TryGetValue(row[3],out seek)) seeks.Add(row[3],seek=new Seek());
                        seek.Add(row);
                        break;
                    case AppEvent.FullscreenInput: case AppEvent.NativeFullscreenInput:
                        fullscreenInput.Begin(row);
                        if(fullscreenInput.State==1) fullscreenInput.Value=-1;
                        break;
                    case AppEvent.FullscreenUiEntered:
                        if(fullscreenUi.State!=0) fullscreenInput.State=-1;
                        else if(fullscreenInput.State==1) fullscreenInput.Value=(int)row[3];
                        fullscreenUi.Begin(row); break;
                    case AppEvent.FullscreenTransitionFailure:
                        fullscreenInput.State=fullscreenUi.State=0;
                        break;
                    case AppEvent.FullscreenPresenterEnd:
                        fullscreenInput.End(result,row,2,true);
                        fullscreenUi.End(result,row,3,true);
                        break;
                }
            }
            FlushSeeks(result,seeks);
            return result.ToArray();
        }
    }

    public sealed class DebuggerFrame {
        public readonly int Index, OffsetKind;
        public readonly string Module, Symbol;
        public readonly ulong Offset;
        internal DebuggerFrame(int index,string module,string symbol,ulong offset,int offsetKind) {
            Index=index; Module=module; Symbol=symbol; Offset=offset; OffsetKind=offsetKind;
        }
    }
    public sealed class DebuggerParameter {
        public readonly int Index, Mapping, Classification;
        public readonly string Module;
        public readonly ulong Offset;
        internal DebuggerParameter(int index,int mapping,string module,ulong offset,int classification) { Index=index; Mapping=mapping; Module=module; Offset=offset; Classification=classification; }
    }
    public sealed class DebuggerInstruction {
        public readonly int Index, Decoded, FirstKind, SecondKind, FirstDisplacement, SecondDisplacement;
        public readonly ulong Offset, TargetOffset;
        public readonly string Opcode, FirstRegister, SecondRegister, TargetSymbol;
        internal readonly bool IsFastFailCode;
        internal DebuggerInstruction(int index,ulong offset,string opcode,int decoded,int firstKind,string firstRegister,int firstDisplacement,
            int secondKind,string secondRegister,int secondDisplacement,string targetSymbol,ulong targetOffset,bool isFastFailCode) {
            Index=index; Offset=offset; Opcode=opcode; Decoded=decoded;
            FirstKind=firstKind; FirstRegister=firstRegister; FirstDisplacement=firstDisplacement;
            SecondKind=secondKind; SecondRegister=secondRegister; SecondDisplacement=secondDisplacement;
            TargetSymbol=targetSymbol; TargetOffset=targetOffset; IsFastFailCode=isFastFailCode;
        }
    }
    public sealed class DebuggerFault {
        public readonly uint ExceptionCode;
        public readonly int FastFailSubcode, ParameterCount, HelperStatus, TailStatus;
        public readonly DebuggerFrame[] Frames;
        public readonly DebuggerParameter[] Parameters;
        public readonly DebuggerInstruction[] Instructions, TailInstructions;
        public readonly DebuggerParameter HelperArgument;
        internal readonly ulong NtdllStart, NtdllEnd, HelperAddress, CallerReturnAddress, CallerStackPointer;
        internal readonly Dictionary<string,ulong[]> Ranges;
        internal readonly Dictionary<int,ulong> DispatchPcs;
        internal DebuggerFault(uint code,int subcode,int parameterCount,DebuggerFrame[] frames,DebuggerParameter[] parameters,int helperStatus,DebuggerInstruction[] instructions,int tailStatus,DebuggerInstruction[] tail,DebuggerParameter helperArgument,
            ulong ntdllStart,ulong ntdllEnd,ulong helperAddress,ulong callerReturnAddress,ulong callerStackPointer,
            Dictionary<string,ulong[]> ranges,Dictionary<int,ulong> dispatchPcs) {
            ExceptionCode=code; FastFailSubcode=subcode; ParameterCount=parameterCount; Frames=frames; Parameters=parameters;
            HelperStatus=helperStatus; Instructions=instructions; TailStatus=tailStatus; TailInstructions=tail; HelperArgument=helperArgument;
            NtdllStart=ntdllStart; NtdllEnd=ntdllEnd; HelperAddress=helperAddress; CallerReturnAddress=callerReturnAddress; CallerStackPointer=callerStackPointer;
            Ranges=ranges; DispatchPcs=dispatchPcs;
        }
    }
    public sealed class DebuggerCaller {
        public readonly int Status, PassesRax, HelperSavesRcx;
        public readonly DebuggerInstruction[] Instructions;
        internal DebuggerCaller(int status,int passesRax,int helperSavesRcx,DebuggerInstruction[] instructions) {
            Status=status; PassesRax=passesRax; HelperSavesRcx=helperSavesRcx; Instructions=instructions;
        }
    }
    public sealed class SavedArguments {
        public readonly int Status, TargetMatches, WindowRole, MessageKind;
        internal SavedArguments(int status,int matches=0,int role=0,int message=0) { Status=status; TargetMatches=matches; WindowRole=role; MessageKind=message; }
    }
    public sealed class DispatchIdentity {
        public readonly int ModuleId, Status, PdbLoaded;
        public readonly string GuidHex;
        public readonly uint Age, ImageSize, ImageStamp;
        internal DispatchIdentity(int module,int status,int loaded=0,string guid="",uint age=0,uint size=0,uint stamp=0) {
            ModuleId=module; Status=status; PdbLoaded=loaded; GuidHex=guid; Age=age; ImageSize=size; ImageStamp=stamp;
        }
    }
    public sealed class DispatchFrame {
        public readonly int FrameIndex, Status, SymbolId, ReturnPointMatched;
        public readonly ulong ProbeRva, FunctionBeginRva, FunctionEndRva;
        public readonly DebuggerInstruction[] Instructions;
        internal DispatchFrame(int index,int status,ulong probe,int symbol=0,ulong begin=0,ulong end=0,int matched=0,DebuggerInstruction[] instructions=null) {
            FrameIndex=index; Status=status; ProbeRva=probe; SymbolId=symbol; FunctionBeginRva=begin; FunctionEndRva=end; ReturnPointMatched=matched;
            Instructions=instructions??Array.Empty<DebuggerInstruction>();
        }
    }
    public sealed class DispatchEvidence {
        public readonly DispatchIdentity[] Modules;
        public readonly DispatchFrame[] Frames;
        public readonly int InputCandidateMatches;
        internal DispatchEvidence(DispatchIdentity[] modules,DispatchFrame[] frames,int matches) { Modules=modules; Frames=frames; InputCandidateMatches=matches; }
    }
    public sealed class RegionMetadata {
        public readonly uint State, Type, Protection;
        internal RegionMetadata(uint state,uint type,uint protection) { State=state; Type=type; Protection=protection; }
    }
    public static class SingleRegionEvidence {
        internal static InvalidDataException Invalid(int reason=5) {
            var error=new InvalidDataException("region_evidence_rejected"); error.Data["regionReason"]=reason; return error;
        }
        static readonly Dictionary<string,uint> States=new Dictionary<string,uint>(StringComparer.Ordinal) {
            {"MEM_COMMIT",0x1000},{"MEM_RESERVE",0x2000},{"MEM_FREE",0x10000}
        };
        static readonly Dictionary<string,uint> Types=new Dictionary<string,uint>(StringComparer.Ordinal) {
            {"MEM_PRIVATE",0x20000},{"MEM_MAPPED",0x40000},{"MEM_IMAGE",0x1000000}
        };
        static readonly Dictionary<string,uint> Protections=new Dictionary<string,uint>(StringComparer.Ordinal) {
            {"PAGE_NOACCESS",1},{"PAGE_READONLY",2},{"PAGE_READWRITE",4},{"PAGE_WRITECOPY",8},
            {"PAGE_EXECUTE",0x10},{"PAGE_EXECUTE_READ",0x20},{"PAGE_EXECUTE_READWRITE",0x40},{"PAGE_EXECUTE_WRITECOPY",0x80},
            {"PAGE_GUARD",0x100},{"PAGE_NOCACHE",0x200},{"PAGE_WRITECOMBINE",0x400}
        };
        static uint EnumValue(string value,Dictionary<string,uint> allowed,bool zero=false) {
            if(zero&&System.Text.RegularExpressions.Regex.IsMatch(value,@"^0{1,8}$")) return 0;
            var match=System.Text.RegularExpressions.Regex.Match(value,@"^([0-9a-fA-F]{1,8})[ \t]*([A-Z_]+)$");
            uint numeric,known;
            if(!match.Success||!uint.TryParse(match.Groups[1].Value,System.Globalization.NumberStyles.AllowHexSpecifier,
                System.Globalization.CultureInfo.InvariantCulture,out numeric)||!allowed.TryGetValue(match.Groups[2].Value,out known)||numeric!=known) throw Invalid(7);
            return known;
        }
        static uint ProtectionValue(string value,bool zero) {
            if(zero&&System.Text.RegularExpressions.Regex.IsMatch(value,@"^0{1,8}$")) return 0;
            var match=System.Text.RegularExpressions.Regex.Match(value,@"^([0-9a-fA-F]{1,8})[ \t]*(PAGE_[A-Z_]+(?:[ \t]*\|[ \t]*PAGE_[A-Z_]+)*)$");
            uint numeric;
            if(!match.Success||!uint.TryParse(match.Groups[1].Value,System.Globalization.NumberStyles.AllowHexSpecifier,
                System.Globalization.CultureInfo.InvariantCulture,out numeric)) throw Invalid(7);
            uint combined=0;
            foreach(string raw in match.Groups[2].Value.Split('|')) {
                uint token;
                if(!Protections.TryGetValue(raw.Trim(),out token)||(combined&token)!=0) throw Invalid(7);
                combined|=token;
            }
            uint basic=combined&0xff,modifiers=combined&0x700;
            if(combined!=numeric||basic==0||(basic&(basic-1))!=0||
                ((modifiers&0x100)!=0&&basic==1)||
                ((modifiers&0x200)!=0&&(basic==1||(modifiers&0x500)!=0))||
                ((modifiers&0x400)!=0&&(basic==1||(modifiers&0x300)!=0))) throw Invalid(7);
            return combined;
        }
        static ulong AddressValue(string value) {
            ulong result;
            if(!System.Text.RegularExpressions.Regex.IsMatch(value,@"^(?:[0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})$")||
                !ulong.TryParse(value.Replace("`",""),System.Globalization.NumberStyles.AllowHexSpecifier,System.Globalization.CultureInfo.InvariantCulture,out result)) throw Invalid(6);
            return result;
        }
        public static RegionMetadata Parse(string text,ulong candidate) {
            if(text==null||text.Length>1048576||candidate==0) throw Invalid();
            string[] lines=text.Split('\n');
            if(lines.Length>4096) throw Invalid();
            int begin=-1,end=-1;
            for(int i=0;i<lines.Length;i++) {
                if(lines[i].Length>2048) throw Invalid();
                string line=lines[i].TrimEnd('\r');
                if(line=="FILEWAY_CFG_REGION_BEGIN") { if(begin!=-1) throw Invalid(); begin=i; }
                if(line=="FILEWAY_CFG_REGION_END") { if(end!=-1) throw Invalid(); end=i; }
            }
            if(begin<0||end<=begin||end-begin>65||end==lines.Length-1) throw Invalid();
            var fields=new Dictionary<string,string>(StringComparer.Ordinal);
            for(int i=begin+1;i<end;i++) {
                string line=lines[i].Trim();
                if(line.Length==0) continue;
                int colon=line.IndexOf(':');
                if(colon<1) throw Invalid();
                string key=line.Substring(0,colon).TrimEnd(),value=line.Substring(colon+1).Trim();
                if(key!="BaseAddress"&&key!="AllocationBase"&&key!="AllocationProtect"&&key!="RegionSize"&&
                    key!="State"&&key!="Type"&&key!="Protect") throw Invalid();
                if(value.Length==0||fields.ContainsKey(key)) throw Invalid();
                fields.Add(key,value);
            }
            string stateText,baseText,sizeText,typeText,protectText,allocationBase,allocationProtect;
            if(!fields.TryGetValue("State",out stateText)||!fields.TryGetValue("BaseAddress",out baseText)||!fields.TryGetValue("RegionSize",out sizeText)) throw Invalid();
            uint state=EnumValue(stateText,States),type=0,protection=0;
            ulong low=AddressValue(baseText),size=AddressValue(sizeText);
            if(size==0||low>ulong.MaxValue-size||candidate<low||candidate>=low+size) throw Invalid(6);
            bool hasType=fields.TryGetValue("Type",out typeText),hasProtect=fields.TryGetValue("Protect",out protectText),
                hasAllocationBase=fields.TryGetValue("AllocationBase",out allocationBase),hasAllocationProtect=fields.TryGetValue("AllocationProtect",out allocationProtect);
            // Only fields documented as undefined for this validated state may
            // be absent. A committed record still needs all seven fields.
            if(state!=0x10000&&(!hasType||!hasAllocationBase||!hasAllocationProtect)) throw Invalid();
            if(state==0x1000&&!hasProtect) throw Invalid();
            if(hasAllocationBase) AddressValue(allocationBase);
            if(hasAllocationProtect) ProtectionValue(allocationProtect,true);
            if(hasType) type=EnumValue(typeText,Types,state==0x10000);
            if(hasProtect) protection=ProtectionValue(protectText,state!=0x1000);
            // These fields are explicitly undefined for FREE / RESERVE. Never
            // assign semantic meaning to whatever the debugger printed there.
            if(state==0x10000) type=0;
            if(state!=0x1000) protection=0;
            return new RegionMetadata(state,type,protection);
        }
    }

    public static class DebuggerEvidence {
        // Only shipped application/framework modules. Never retain an arbitrary
        // module name, source path, stack/register address, argument or message.
        static readonly string[] Modules={"Microsoft_UI_Xaml","Microsoft_UI_Input","Microsoft_UI_Windowing_Core",
            "Microsoft_UI_Composition","Microsoft_WindowsAppRuntime","Microsoft_InteractiveExperiences_Projection",
            "CoreMessaging","CoreUIComponents","inputhost","windows_ui","dcomp","twinapi_appcore",
            "combase","ole32","ntdll","KERNELBASE","KERNEL32","USER32","win32u","COMCTL32","ucrtbase","coreclr","Fileway_App",
            "Microsoft_Internal_FrameworkUdk","Microsoft_Internal_FrameworkUdk_System","Microsoft_WinUI",
            "libmpv_2","libwinpthread_1","libgcc_s_seh_1","UIAutomationCore","msctf"};
        // Explicit public names, not a character-class permission to export text.
        // Unlisted symbols retain only a validated module-relative offset from lm.
        static readonly string[] Symbols={"RtlFailFast2","RtlFailFast","RtlReportFatalFailure","RtlReportCriticalFailure",
            "RtlpHandleInvalidUserCallTarget","LdrpValidateUserCallTarget",
            "UserCallWinProcCheckWow","DispatchClientMessage","__fnDWORD",
            "KiUserCallbackDispatcher","KiUserCallbackDispatcherContinue","DefSubclassProc","CallNextSubclassProc",
            "RaiseFailFastException","RaiseException","RoFailFastWithErrorContext","RoFailFastWithErrorContextInternal2",
            "abort","terminate","_invoke_watson","__report_gsfailure","__GSHandlerCheck","DispatchMessageW",
            "DispatchMessageWorker","DestroyWindow","NtUserDestroyWindow","NtUserMessageCall","SendMessageW",
            "CallWindowProcW","DefWindowProcW","BaseThreadInitThunk","RtlUserThreadStart",
            "DirectUI::DesktopWindowImpl::CloseImpl","DirectUI::DesktopWindowImpl::PrepareToClose",
            "DirectUI::DesktopWindowImpl::Shutdown","DirectUI::Window::Close","DirectUI::Window::CloseImpl",
            "DirectUI::Window::RaiseClosed","DirectUI::DXamlCore::Deinitialize","DirectUI::DXamlCore::Shutdown",
            "DirectUI::ErrorHelper::ProcessUnhandledError","DirectUI::ErrorHelper::OriginateError",
            "Microsoft::WRL::Details::RaiseException","wil::details::ReportFailure","wil::details::FailFast_Unexpected",
            "wil::details::WilFailFast","wil::details::ReportFailure_FailFast"};
        static bool Hex(string text,out ulong value) {
            value=0;
            if(text.Length<1||text.Length>16) return false;
            foreach(char digit in text) if(!((digit>='0'&&digit<='9')||(digit>='a'&&digit<='f')||(digit>='A'&&digit<='F'))) return false;
            return ulong.TryParse(text,System.Globalization.NumberStyles.AllowHexSpecifier,System.Globalization.CultureInfo.InvariantCulture,out value);
        }
        static bool Address(string text,out ulong value) { return Hex(text.Replace("`",""),out value); }
        static bool SymbolToken(string name) {
            if(name.Length<1||name.Length>200) return false;
            foreach(char c in name) if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||"_:<>,.~$@".IndexOf(c)>=0)) return false;
            return true;
        }
        static readonly Dictionary<string,string> ModuleFiles=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase) {
            {"Microsoft.UI.Xaml.dll","Microsoft_UI_Xaml"}, {"Microsoft.UI.Input.dll","Microsoft_UI_Input"},
            {"Microsoft.UI.Windowing.Core.dll","Microsoft_UI_Windowing_Core"}, {"Microsoft.UI.Composition.dll","Microsoft_UI_Composition"},
            {"Microsoft.WindowsAppRuntime.dll","Microsoft_WindowsAppRuntime"}, {"Microsoft.InteractiveExperiences.Projection.dll","Microsoft_InteractiveExperiences_Projection"},
            {"Microsoft.Internal.FrameworkUdk.dll","Microsoft_Internal_FrameworkUdk"}, {"Microsoft.Internal.FrameworkUdk.System.dll","Microsoft_Internal_FrameworkUdk_System"},
            {"Microsoft.WinUI.dll","Microsoft_WinUI"}, {"Fileway.App.exe","Fileway_App"},
            {"libmpv-2.dll","libmpv_2"}, {"libwinpthread-1.dll","libwinpthread_1"}, {"libgcc_s_seh-1.dll","libgcc_s_seh_1"},
            {"UIAutomationCore.dll","UIAutomationCore"}, {"msctf.dll","msctf"},
            {"ntdll.dll","ntdll"}, {"user32.dll","USER32"}, {"kernel32.dll","KERNEL32"}, {"kernelbase.dll","KERNELBASE"},
            {"win32u.dll","win32u"}, {"comctl32.dll","COMCTL32"}, {"combase.dll","combase"}, {"ole32.dll","ole32"},
            {"coreclr.dll","coreclr"}, {"ucrtbase.dll","ucrtbase"}, {"CoreMessaging.dll","CoreMessaging"},
            {"CoreUIComponents.dll","CoreUIComponents"}, {"inputhost.dll","inputhost"}, {"windows.ui.dll","windows_ui"},
            {"dcomp.dll","dcomp"}, {"twinapi.appcore.dll","twinapi_appcore"}
        };
        static string Module(string name) {
            string module;
            if(ModuleFiles.TryGetValue(name,out module)) return module;
            return Array.Find(Modules,item=>item.Equals(name,StringComparison.OrdinalIgnoreCase));
        }

        // This is a decoder for one public OS helper's code, never a register or
        // memory scan. Keep opcode/register names as fixed enums, not raw tokens.
        static readonly string[] Opcodes={"mov","movzx","movsxd","lea","push","pop","sub","add","and","or","xor","test","cmp",
            "call","jmp","je","jne","jz","jnz","ja","jae","jb","jbe","jg","jge","jl","jle","ret","nop","int","int3"};
        static readonly string[] Registers={"rax","rbx","rcx","rdx","rsi","rdi","rsp","rbp","r8","r9","r10","r11","r12","r13","r14","r15",
            "eax","ebx","ecx","edx","esi","edi","esp","ebp","r8d","r9d","r10d","r11d","r12d","r13d","r14d","r15d",
            "al","bl","cl","dl"};
        static bool Operand(string text,out int kind,out string register,out int displacement) {
            kind=0; register=""; displacement=0;
            string found=Array.Find(Registers,name=>name==text);
            if(found!=null) { kind=1; register=found; return true; }
            var stack=System.Text.RegularExpressions.Regex.Match(text,@"^(?:(?:byte|word|dword|qword) ptr )?\[(rsp|rbp)(?:([+-])([0-9a-fA-F]{1,4})h?)?\]$");
            ulong number;
            if(stack.Success) {
                if(stack.Groups[3].Success&&(!Hex(stack.Groups[3].Value,out number)||number>4096)) return false;
                if(stack.Groups[3].Success) { Hex(stack.Groups[3].Value,out number); displacement=(int)number*(stack.Groups[2].Value=="-"?-1:1); }
                kind=2; register=stack.Groups[1].Value=="rsp"?"rsp":"rbp"; return true;
            }
            // Static immediate operands are identified but their values are never
            // exported; they are unnecessary for establishing target data flow.
            var immediate=System.Text.RegularExpressions.Regex.Match(text,@"^(?:0x)?([0-9a-fA-F]{1,16})h?$");
            if(immediate.Success&&Hex(immediate.Groups[1].Value,out number)) { kind=3; return true; }
            return false;
        }
        static readonly string[] DispatchSymbols={"","UserCallWinProcCheckWow","DispatchClientMessage","__fnDWORD","DispatchHookW","DispatchHookA",
            "CallHookWithSEH","__fnHkINLPCWPSTRUCT","__fnHkINLPCWPRETSTRUCT","__ClientCallWinEventProc","_ClientCallWinEventProc","CallWindowProcW","DefWindowProcW"};
        public static int DispatchSymbolId(string symbol) { return Math.Max(0,Array.IndexOf(DispatchSymbols,symbol)); }
        static DebuggerInstruction[] Helper(string[] lines,Dictionary<string,ulong[]> ranges,out int status,out ulong helperBase,bool tail=false,ulong expectedBase=0,bool caller=false,ulong expectedTarget=0,int dispatchFrame=0) {
            bool dispatch=dispatchFrame>=3&&dispatchFrame<=5;
            status=0; helperBase=0; int begin=-1,end=-1,maximum=dispatch?12:caller?16:tail?4:24;
            string module=dispatch?"USER32":"ntdll";
            string prefix=dispatch?"FILEWAY_DISPATCH_FRAME"+dispatchFrame+"_CODE_":caller?"FILEWAY_CFG_CALLER_":tail?"FILEWAY_CFG_TAIL_":"FILEWAY_CFG_HELPER_";
            for(int i=0;i<lines.Length;i++) {
                string marker=lines[i].TrimEnd('\r');
                if(marker==prefix+"BEGIN") { if(begin!=-1) { status=2; return Array.Empty<DebuggerInstruction>(); } begin=i; }
                if(marker==prefix+"END") { if(end!=-1) { status=2; return Array.Empty<DebuggerInstruction>(); } end=i; }
            }
            if(begin==-1&&end==-1) return Array.Empty<DebuggerInstruction>();
            status=2; ulong[] range;
            if(begin<0||end<=begin||end-begin>maximum+4||!ranges.TryGetValue(module,out range)||(tail&&(expectedBase==0||expectedBase>ulong.MaxValue-0x5d))||
                (caller&&(expectedBase<=range[0]||expectedBase>=range[1]||expectedTarget<range[0]||expectedTarget>=range[1]))||
                (dispatch&&(expectedBase<=range[0]||expectedBase>=range[1]))) return Array.Empty<DebuggerInstruction>();
            var result=new List<DebuggerInstruction>(); bool header=false; ulong first=0,next=0,headerOffset=0;
            for(int i=begin+1;i<end;i++) {
                string line=lines[i].Trim();
                if(line.Length==0) continue;
                if(line.Length>2048) return Array.Empty<DebuggerInstruction>();
                if(!header) {
                    if(dispatch) {
                        if(!System.Text.RegularExpressions.Regex.IsMatch(line,@"^(?:USER32|user32)(?:![A-Za-z_][A-Za-z0-9_]*)?(?:\+0x[0-9a-fA-F]{1,8})?:$")) return Array.Empty<DebuggerInstruction>();
                    } else if(caller) {
                        // An internal ntdll symbol can label this code. Its name is
                        // not exported; instruction addresses must match the bound RVA.
                        if(!System.Text.RegularExpressions.Regex.IsMatch(line,@"^ntdll(?:![A-Za-z_][A-Za-z0-9_]*)?(?:\+0x[0-9a-fA-F]{1,8})?:$")) return Array.Empty<DebuggerInstruction>();
                    } else if(tail) {
                        var label=System.Text.RegularExpressions.Regex.Match(line,@"^ntdll!RtlpHandleInvalidUserCallTarget\+0x([0-9a-fA-F]{1,2}):$");
                        if(!label.Success||!Hex(label.Groups[1].Value,out headerOffset)||headerOffset>=0x5d) return Array.Empty<DebuggerInstruction>();
                    } else if(line!="ntdll!RtlpHandleInvalidUserCallTarget:") return Array.Empty<DebuggerInstruction>();
                    header=true; continue;
                }
                var match=System.Text.RegularExpressions.Regex.Match(line,@"^([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})[ \t]+([0-9a-fA-F]{2,30})[ \t]+([a-z][a-z0-9]*)[ \t]*(.*)$");
                ulong address;
                if(!match.Success||result.Count>=maximum||match.Groups[2].Length%2!=0||!Address(match.Groups[1].Value,out address)||
                    address<range[0]||address>=range[1]||address-range[0]>uint.MaxValue) return Array.Empty<DebuggerInstruction>();
                if(result.Count==0) {
                    first=caller||dispatch?range[0]:tail?expectedBase:address;
                    if(tail&&address!=expectedBase+headerOffset) return Array.Empty<DebuggerInstruction>();
                }
                else if(address!=next) return Array.Empty<DebuggerInstruction>();
                int size=match.Groups[2].Length/2;
                if(address>ulong.MaxValue-(ulong)size||address+(ulong)size>range[1]||((caller||dispatch)&&address+(ulong)size>expectedBase)) return Array.Empty<DebuggerInstruction>();
                next=address+(ulong)size;
                string opcode=Array.Find(Opcodes,name=>name==match.Groups[3].Value)??"";
                string operands=match.Groups[4].Value.Trim(),r1="",r2="",target=""; int kind1=0,kind2=0,d1=0,d2=0,decoded=0; ulong targetOffset=0;
                if(opcode.Length!=0) {
                    if(operands.Length==0&&(opcode=="ret"||opcode=="nop"||opcode=="int3")) decoded=1;
                    else if(opcode=="call"||opcode.StartsWith("j",StringComparison.Ordinal)) {
                        var call=System.Text.RegularExpressions.Regex.Match(operands,"^"+(dispatch?"(?:USER32|user32)":module)+@"!([A-Za-z0-9_]+)(?:\+0x([0-9a-fA-F]{1,8}))? \(([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})\)$");
                        ulong destination,delta=0;
                        if(call.Success&&Address(call.Groups[3].Value,out destination)&&destination>=range[0]&&destination<range[1]&&
                            (!call.Groups[2].Success||Hex(call.Groups[2].Value,out delta))&&delta<=destination-range[0]) {
                            string known=dispatch?Array.Find(DispatchSymbols,name=>name.Length!=0&&name==call.Groups[1].Value):Array.Find(Symbols,name=>name==call.Groups[1].Value);
                            if((dispatch||known!=null)&&(!caller||known!="RtlpHandleInvalidUserCallTarget"||(delta==0&&destination==expectedTarget))) {
                                // Dispatch targets retain a validated module RVA even
                                // for an unlisted public name; no raw label escapes.
                                decoded=1; kind1=4; target=known??""; targetOffset=dispatch?destination-range[0]:delta;
                            }
                        } else if(Operand(operands,out kind1,out r1,out d1)&&kind1==1) decoded=1;
                    } else {
                        string[] values=operands.Split(',');
                        if(values.Length==1&&(opcode=="push"||opcode=="pop"||opcode=="int"||opcode=="ret")&&Operand(values[0].Trim(),out kind1,out r1,out d1)) decoded=1;
                        else if(values.Length==2&&Operand(values[0].Trim(),out kind1,out r1,out d1)&&Operand(values[1].Trim(),out kind2,out r2,out d2)) decoded=1;
                    }
                }
                if(decoded==0) { kind1=kind2=d1=d2=0; r1=r2=target=""; targetOffset=0; }
                bool failFastCode=false; ulong immediate;
                var code=System.Text.RegularExpressions.Regex.Match(operands,@"^ecx,[ \t]*(?:0x)?([0-9a-fA-F]{1,8})h?$");
                if(opcode=="mov"&&decoded==1&&code.Success&&Hex(code.Groups[1].Value,out immediate)&&immediate==10) failFastCode=true;
                result.Add(new DebuggerInstruction(result.Count,address-first,opcode,decoded,kind1,r1,d1,kind2,r2,d2,target,targetOffset,failFastCode));
            }
            if(!header||result.Count==0||(tail&&(result.Count!=4||next!=expectedBase+0x5d))||((caller||dispatch)&&next!=expectedBase)) return Array.Empty<DebuggerInstruction>();
            helperBase=first; status=1; return result.ToArray();
        }

        static DebuggerParameter MapAddress(int index,ulong value,Dictionary<string,ulong[]> ranges,List<KeyValuePair<string,ulong[]>> unloaded,List<ulong[]> anonymous) {
            int mapping=0,matches=0,classification=6; string module=""; ulong offset=0;
            foreach(var range in ranges) if(value>=range.Value[0]&&value<range.Value[1]&&value-range.Value[0]<=uint.MaxValue) {
                matches++; mapping=1; classification=2; module=range.Key; offset=value-range.Value[0];
            }
            foreach(var range in unloaded) if(value>=range.Value[0]&&value<range.Value[1]&&value-range.Value[0]<=uint.MaxValue) {
                matches++; mapping=2; classification=3; module=range.Key; offset=value-range.Value[0];
            }
            foreach(var range in anonymous) if(value>=range[0]&&value<range[1]) { matches++; classification=range[2]==1?4:5; }
            if(value==0) { classification=1; mapping=0; module=""; offset=0; }
            else if(matches!=1) { classification=matches==0?6:0; mapping=0; module=""; offset=0; }
            return new DebuggerParameter(index,mapping,module,offset,classification);
        }
        static bool FrameIs(DebuggerFrame frame,int index,string symbol,ulong offset) {
            return frame.Index==index&&frame.Module=="ntdll"&&frame.Symbol==symbol&&frame.Offset==offset&&frame.OffsetKind==2;
        }
        static bool TailHasArgumentFlow(DebuggerInstruction[] tail) {
            if(tail.Length!=4) return false;
            var move=tail[1]; var code=tail[2]; var call=tail[3];
            return move.Decoded==1&&move.Offset==0x50&&move.Opcode=="mov"&&move.FirstKind==1&&move.FirstRegister=="rdx"&&move.SecondKind==1&&move.SecondRegister=="rbx"&&
                code.Decoded==1&&code.Offset==0x53&&code.Opcode=="mov"&&code.FirstKind==1&&code.FirstRegister=="ecx"&&code.SecondKind==3&&code.IsFastFailCode&&
                call.Decoded==1&&call.Offset==0x58&&call.Opcode=="call"&&call.FirstKind==4&&call.TargetSymbol=="RtlFailFast2"&&call.TargetOffset==0;
        }
        static bool ContextArgument(string[] lines,out ulong value) {
            value=0; int begin=-1,end=-1,count=0; ulong candidate=0;
            for(int i=0;i<lines.Length;i++) {
                string line=lines[i].TrimEnd('\r');
                if(line=="FILEWAY_CFG_CONTEXT_BEGIN") { if(begin!=-1) return false; begin=i; }
                if(line=="FILEWAY_CFG_CONTEXT_END") { if(end!=-1) return false; end=i; }
            }
            if(begin<0||end<=begin||end-begin>24) return false;
            for(int i=begin+1;i<end;i++) {
                string line=lines[i].Trim();
                if(line.Length>2048) return false;
                if(!line.StartsWith("rdx=",StringComparison.Ordinal)) continue;
                var match=System.Text.RegularExpressions.Regex.Match(line,@"^rdx=([0-9a-fA-F]{16})[ \t]+rsi=[0-9a-fA-F]{16}[ \t]+rdi=[0-9a-fA-F]{16}$");
                if(!match.Success||!Hex(match.Groups[1].Value,out candidate)||++count!=1) return false;
            }
            if(count!=1) return false;
            value=candidate; return true;
        }

        public static bool HasReadyMarker(string path) {
            string text=ReadBounded(path,FileShare.ReadWrite);
            string[] lines=text.Split('\n');
            for(int index=0;index<lines.Length-1;index++) if(lines[index].TrimEnd('\r')=="FILEWAY_SHUTDOWN_DEBUGGER_READY") return true;
            return false;
        }
        public static DebuggerFault Read(string path) { return Parse(ReadBounded(path,FileShare.Read)); }
        static InvalidDataException DispatchInvalid() { return new InvalidDataException("dispatch_evidence_rejected"); }
        static string[] DispatchBlock(string[] lines,string prefix,int maximum=128) {
            int begin=-1,end=-1;
            for(int i=0;i<lines.Length;i++) {
                string line=lines[i].TrimEnd('\r');
                if(line==prefix+"BEGIN") { if(begin!=-1) throw DispatchInvalid(); begin=i; }
                if(line==prefix+"END") { if(end!=-1) throw DispatchInvalid(); end=i; }
            }
            if(begin==-1&&end==-1) return null;
            if(begin<0||end<=begin||end-begin>maximum||end==lines.Length-1) throw DispatchInvalid();
            var result=new List<string>();
            for(int i=begin+1;i<end;i++) { if(lines[i].Length>2048) throw DispatchInvalid(); result.Add(lines[i].TrimEnd('\r')); }
            return result.ToArray();
        }
        static System.Text.RegularExpressions.Match DispatchField(string[] lines,string key,string pattern) {
            System.Text.RegularExpressions.Match found=null;
            foreach(string line in lines) {
                if(!System.Text.RegularExpressions.Regex.IsMatch(line,@"^\s*"+System.Text.RegularExpressions.Regex.Escape(key)+@"\b",
                    System.Text.RegularExpressions.RegexOptions.IgnoreCase)) continue;
                var match=System.Text.RegularExpressions.Regex.Match(line,pattern,System.Text.RegularExpressions.RegexOptions.IgnoreCase);
                // A second malformed field is still a duplicate, rather than
                // being silently skipped in favour of the first valid field.
                if(!match.Success||found!=null) throw DispatchInvalid(); found=match;
            }
            if(found==null) throw DispatchInvalid(); return found;
        }
        static DispatchIdentity DispatchModule(string[] lines,DebuggerFault fault,int id) {
            string module=id==1?"USER32":"Microsoft_UI_Input",label=id==1?"user32":"Microsoft.UI.Input";
            string[] block=DispatchBlock(lines,id==1?"FILEWAY_DISPATCH_USER32_ID_":"FILEWAY_DISPATCH_INPUT_ID_");
            ulong[] range;
            if(block==null) return new DispatchIdentity(id,0);
            if(!fault.Ranges.TryGetValue(module,out range)) throw DispatchInvalid();
            var named=DispatchField(block,"Module",@"^\s*Module:\s*(\S+)\s*$");
            if(!string.Equals(named.Groups[1].Value,label,StringComparison.OrdinalIgnoreCase)) throw DispatchInvalid();
            ulong low,size,stamp;
            if(!Address(DispatchField(block,"Base Address",@"^\s*Base Address:\s*([0-9a-f]{1,16}|[0-9a-f]{8}`[0-9a-f]{8})\s*$").Groups[1].Value,out low)||low!=range[0]||
                !Hex(DispatchField(block,"Size",@"^\s*Size:\s*([0-9a-f]{1,8})\s*$").Groups[1].Value,out size)||size==0||size!=range[1]-range[0]||
                !Hex(DispatchField(block,"Time Stamp",@"^\s*Time Stamp:\s*([0-9a-f]{1,8})(?:\s.*)?$").Groups[1].Value,out stamp)) throw DispatchInvalid();
            var signature=DispatchField(block,"CODEVIEW",@"^\s*CODEVIEW\s+.*\bRSDS - GUID:\s*\{([0-9a-f-]{36})\}\s*$");
            Guid guid;
            if(!Guid.TryParseExact(signature.Groups[1].Value,"D",out guid)||guid==Guid.Empty) throw DispatchInvalid();
            uint age;
            if(!uint.TryParse(DispatchField(block,"Age",@"^\s*Age:\s*([0-9]{1,10}),\s*Pdb:.*$").Groups[1].Value,
                System.Globalization.NumberStyles.None,System.Globalization.CultureInfo.InvariantCulture,out age)) throw DispatchInvalid();
            string type=DispatchField(block,"Symbol Type",@"^\s*Symbol Type:\s*([A-Z]+)(?:\s.*)?$").Groups[1].Value;
            return new DispatchIdentity(id,1,type.Equals("PDB",StringComparison.OrdinalIgnoreCase)?1:0,guid.ToString("N").ToUpperInvariant(),age,(uint)size,(uint)stamp);
        }
        public static string DispatchQuery(string stackPath) {
            var fault=Read(stackPath); ulong[] range;
            if(CallerQuery(stackPath)==null||fault.DispatchPcs.Count!=3||!fault.Ranges.TryGetValue("USER32",out range)) return null;
            var commands=new List<string> { ".symopt+0x400", ".reload /f user32.dll", ".reload /f Microsoft.UI.Input.dll",
                ".echo FILEWAY_DISPATCH_USER32_ID_BEGIN", "!lmi USER32", ".echo FILEWAY_DISPATCH_USER32_ID_END",
                ".echo FILEWAY_DISPATCH_INPUT_ID_BEGIN", "!lmi Microsoft_UI_Input", ".echo FILEWAY_DISPATCH_INPUT_ID_END" };
            for(int index=3;index<=5;index++) {
                ulong pc;
                if(!fault.DispatchPcs.TryGetValue(index,out pc)||pc<=range[0]||pc>=range[1]||pc-range[0]>uint.MaxValue) return null;
                string target="USER32+0x"+(pc-range[0]).ToString("x",System.Globalization.CultureInfo.InvariantCulture);
                string prefix="FILEWAY_DISPATCH_FRAME"+index;
                commands.Add(".echo "+prefix+"_BEGIN"); commands.Add("ln "+target); commands.Add(".fnent "+target);
                commands.Add(".echo "+prefix+"_CODE_BEGIN"); commands.Add("ub "+target+" L0n12");
                commands.Add(".echo "+prefix+"_CODE_END"); commands.Add(".echo "+prefix+"_END");
            }
            return string.Join("; ",commands);
        }
        static DispatchFrame ReadDispatchFrame(string[] lines,DebuggerFault fault,DispatchIdentity identity,int index) {
            ulong[] range=fault.Ranges["USER32"]; ulong pc=fault.DispatchPcs[index],probe=pc-range[0];
            string[] block=DispatchBlock(lines,"FILEWAY_DISPATCH_FRAME"+index+"_");
            if(block==null||identity.Status!=1||identity.PdbLoaded!=1) return new DispatchFrame(index,0,probe);
            ulong begin,end;
            if(!Hex(DispatchField(block,"BeginAddress",@"^\s*BeginAddress\s*=\s*([0-9a-f]{1,16}|[0-9a-f]{8}`[0-9a-f]{8})\s*$").Groups[1].Value.Replace("`",""),out begin)||
                !Hex(DispatchField(block,"EndAddress",@"^\s*EndAddress\s*=\s*([0-9a-f]{1,16}|[0-9a-f]{8}`[0-9a-f]{8})\s*$").Groups[1].Value.Replace("`",""),out end)||
                begin>=end||end>identity.ImageSize||probe<begin||probe>=end) throw DispatchInvalid();
            bool found=false; string symbol=""; ulong symbolAddress=0,displacement=0;
            foreach(string line in block) {
                string nearest=line.Trim();
                if(!nearest.StartsWith("(",StringComparison.Ordinal)) continue;
                var match=System.Text.RegularExpressions.Regex.Match(nearest,@"^\(([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})\)[ \t]+(?:USER32|user32)!([^\s+|]+)(?:\+0x([0-9a-fA-F]{1,8}))?[ \t]*\|");
                if(!match.Success) throw DispatchInvalid();
                ulong address,delta=0;
                if(!Address(match.Groups[1].Value,out address)||!SymbolToken(match.Groups[2].Value)||
                    (match.Groups[3].Success&&!Hex(match.Groups[3].Value,out delta))) throw DispatchInvalid();
                if(found&&(symbolAddress!=address||displacement!=delta||symbol!=match.Groups[2].Value)) throw DispatchInvalid();
                found=true; symbolAddress=address; displacement=delta; symbol=match.Groups[2].Value;
            }
            if(!found) return new DispatchFrame(index,0,probe);
            if(symbolAddress!=range[0]+begin||displacement!=probe-begin) throw DispatchInvalid();
            int status; ulong ignored;
            var rows=Helper(lines,fault.Ranges,out status,out ignored,false,pc,false,0,index);
            if(status!=1||rows.Length==0||rows[rows.Length-1].Opcode!="call"||Array.Exists(rows,row=>row.Offset<begin||row.Offset>=end))
                throw DispatchInvalid();
            return new DispatchFrame(index,1,probe,DispatchSymbolId(symbol),begin,end,1,rows);
        }
        public static DispatchEvidence ReadDispatch(string stackPath,string dispatchPath) {
            if(DispatchQuery(stackPath)==null) throw DispatchInvalid();
            // Reuse the existing same-directory, exception, helper-code, stack
            // and restored-target binding; no symbol section can replace it.
            var caller=ReadCaller(stackPath,dispatchPath);
            if(caller.Status!=1||caller.PassesRax!=1||caller.HelperSavesRcx!=1) throw DispatchInvalid();
            var saved=ReadSavedArguments(stackPath,dispatchPath,dispatchPath,0,0,0);
            if(saved.Status!=1||saved.TargetMatches!=1) throw DispatchInvalid();
            var fault=Read(stackPath); var query=Read(dispatchPath);
            foreach(string module in new[]{"USER32","Microsoft_UI_Input"}) {
                ulong[] originalRange,queryRange;
                bool original=fault.Ranges.TryGetValue(module,out originalRange),queried=query.Ranges.TryGetValue(module,out queryRange);
                if(original!=queried||(original&&(originalRange[0]!=queryRange[0]||originalRange[1]!=queryRange[1]))) throw DispatchInvalid();
            }
            for(int index=3;index<=5;index++) {
                ulong pc;
                if(!query.DispatchPcs.TryGetValue(index,out pc)||pc!=fault.DispatchPcs[index]) throw DispatchInvalid();
            }
            string[] lines=ReadBounded(dispatchPath,FileShare.Read).Split('\n');
            var user32=DispatchModule(lines,fault,1); var input=DispatchModule(lines,fault,2);
            var frames=new List<DispatchFrame>();
            for(int index=3;index<=5;index++) frames.Add(ReadDispatchFrame(lines,fault,user32,index));
            int matches=input.Status==1&&input.PdbLoaded==1&&input.GuidHex=="A5B1A2FA1416A17D718AF294946ACE1A"&&input.Age==1&&input.ImageSize==0x186000&&input.ImageStamp==0x726624e6?1:0;
            return new DispatchEvidence(new[]{user32,input},frames.ToArray(),matches);
        }
        static bool SameInstructions(DebuggerInstruction[] left,DebuggerInstruction[] right) {
            if(left.Length!=right.Length) return false;
            for(int index=0;index<left.Length;index++) {
                var a=left[index]; var b=right[index];
                if(a.Index!=b.Index||a.Offset!=b.Offset||a.Opcode!=b.Opcode||a.Decoded!=b.Decoded||
                    a.FirstKind!=b.FirstKind||a.FirstRegister!=b.FirstRegister||a.FirstDisplacement!=b.FirstDisplacement||
                    a.SecondKind!=b.SecondKind||a.SecondRegister!=b.SecondRegister||a.SecondDisplacement!=b.SecondDisplacement||
                    a.TargetSymbol!=b.TargetSymbol||a.TargetOffset!=b.TargetOffset||a.IsFastFailCode!=b.IsFastFailCode) return false;
            }
            return true;
        }
        public static string CallerQuery(string stackPath) {
            var fault=Read(stackPath);
            if(fault.FastFailSubcode!=10||fault.HelperArgument==null||fault.HelperStatus!=1||fault.TailStatus!=1||
                fault.CallerReturnAddress<=fault.NtdllStart||fault.CallerReturnAddress>=fault.NtdllEnd||
                fault.CallerReturnAddress-fault.NtdllStart>uint.MaxValue) return null;
            // Only a stack-verified module RVA becomes debugger command text.
            return ".echo FILEWAY_CFG_CALLER_BEGIN; ub ntdll+0x"+
                (fault.CallerReturnAddress-fault.NtdllStart).ToString("x",System.Globalization.CultureInfo.InvariantCulture)+
                " L0n16; .echo FILEWAY_CFG_CALLER_END";
        }
        public static DebuggerCaller ReadCaller(string stackPath,string callerPath) {
            string directory=Path.GetDirectoryName(Path.GetFullPath(stackPath));
            if(!string.Equals(directory,Path.GetDirectoryName(Path.GetFullPath(callerPath)),StringComparison.OrdinalIgnoreCase)||CallerQuery(stackPath)==null)
                throw new InvalidDataException("caller_evidence_rejected");
            string original=ReadBounded(stackPath,FileShare.Read),query=ReadBounded(callerPath,FileShare.Read);
            var fault=Parse(original); var queried=Parse(query); ulong candidate,queriedCandidate;
            if(queried.FastFailSubcode!=10||queried.HelperArgument==null||queried.HelperStatus!=1||queried.TailStatus!=1||
                fault.ParameterCount!=queried.ParameterCount||!SameInstructions(fault.Instructions,queried.Instructions)||!SameInstructions(fault.TailInstructions,queried.TailInstructions)||
                fault.NtdllStart!=queried.NtdllStart||fault.NtdllEnd!=queried.NtdllEnd||fault.HelperAddress!=queried.HelperAddress||
                fault.CallerReturnAddress!=queried.CallerReturnAddress||fault.CallerStackPointer!=queried.CallerStackPointer||!ContextArgument(original.Split('\n'),out candidate)||
                !ContextArgument(query.Split('\n'),out queriedCandidate)||candidate!=queriedCandidate)
                throw new InvalidDataException("caller_evidence_rejected");
            var ranges=new Dictionary<string,ulong[]>(StringComparer.Ordinal) { {"ntdll",new ulong[]{fault.NtdllStart,fault.NtdllEnd}} };
            int status; ulong ignored;
            var rows=Helper(query.Split('\n'),ranges,out status,out ignored,false,fault.CallerReturnAddress,true,fault.HelperAddress);
            int passesRax=0,savesRcx=0;
            if(status==1&&rows.Length>=2) {
                var move=rows[rows.Length-2]; var call=rows[rows.Length-1];
                // This proves only the immediate caller's RAX -> RCX input.
                // It does not relabel late RDX/MEM_FREE as the original target.
                if(move.Decoded==1&&move.Opcode=="mov"&&move.FirstKind==1&&move.FirstRegister=="rcx"&&move.SecondKind==1&&move.SecondRegister=="rax"&&
                    call.Decoded==1&&call.Opcode=="call"&&call.FirstKind==4&&call.TargetSymbol=="RtlpHandleInvalidUserCallTarget"&&call.TargetOffset==0) passesRax=1;
                if(fault.Instructions.Length>=4) {
                    var push=fault.Instructions[0]; var reserve=fault.Instructions[1]; var compare=fault.Instructions[2]; var save=fault.Instructions[3];
                    if(push.Offset==0&&push.Decoded==1&&push.Opcode=="push"&&push.FirstRegister=="rbx"&&
                        reserve.Offset==2&&reserve.Decoded==1&&reserve.Opcode=="sub"&&reserve.FirstRegister=="rsp"&&reserve.SecondKind==3&&
                        compare.Offset==6&&compare.Opcode=="cmp"&&save.Offset==13&&save.Decoded==1&&save.Opcode=="mov"&&
                        save.FirstKind==1&&save.FirstRegister=="rbx"&&save.SecondKind==1&&save.SecondRegister=="rcx") savesRcx=1;
                }
            }
            return new DebuggerCaller(status,passesRax,savesRcx,rows);
        }
        static ulong SavedArgumentBase(string stackPath,string callerPath) {
            var caller=ReadCaller(stackPath,callerPath); var fault=Read(stackPath);
            if(caller.Status!=1||caller.PassesRax!=1||caller.HelperSavesRcx!=1||caller.Instructions.Length!=16||
                fault.CallerStackPointer<0x10000||fault.CallerStackPointer>0x7fffffffffffUL||fault.CallerStackPointer%16!=0) return 0;
            string[] lines=ReadBounded(callerPath,FileShare.Read).Split('\n');
            var code=new List<System.Text.RegularExpressions.Match>(); bool inside=false;
            foreach(string raw in lines) {
                string line=raw.TrimEnd('\r');
                if(line=="FILEWAY_CFG_CALLER_BEGIN") { inside=true; continue; }
                if(line=="FILEWAY_CFG_CALLER_END") { inside=false; continue; }
                if(!inside) continue;
                var match=System.Text.RegularExpressions.Regex.Match(line.Trim(),@"^([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})[ \t]+([0-9a-fA-F]{2,30})[ \t]+([a-z][a-z0-9]*)[ \t]*(.*)$");
                if(match.Success) code.Add(match);
            }
            if(code.Count!=16) return 0;
            string[] pushes={"4153","4152","4151","4150","51","52","50"};
            for(int i=0;i<7;i++) if(code[i].Groups[2].Value.ToLowerInvariant()!=pushes[i]) return 0;
            var reserve=System.Text.RegularExpressions.Regex.Match(code[7].Groups[4].Value.Trim(),@"^rsp,[ \t]*(?:0x)?([0-9a-fA-F]{1,8})h?$");
            ulong allocation;
            if(code[7].Groups[3].Value!="sub"||!reserve.Success||!Hex(reserve.Groups[1].Value,out allocation)||allocation<0x80||allocation>4096||allocation%16!=0) return 0;
            string encoded=code[7].Groups[2].Value.ToLowerInvariant(); ulong encodedValue=0,part;
            if(encoded.Length!=14||!encoded.StartsWith("4881ec",StringComparison.Ordinal)) return 0;
            for(int i=0;i<4;i++) { if(!Hex(encoded.Substring(6+i*2,2),out part)) return 0; encodedValue|=part<<(i*8); }
            if(encodedValue!=allocation) return 0;
            // These six exact stores preserve the saved integer arguments. No
            // undecoded instruction is allowed to modify RAX or the saved slots.
            for(int i=0;i<6;i++) {
                var save=code[8+i]; string opcode=save.Groups[3].Value;
                var operands=System.Text.RegularExpressions.Regex.Match(save.Groups[4].Value.Trim(),@"^xmmword ptr \[rsp\+([0-9a-fA-F]{1,3})h?\],[ \t]*xmm([0-5])$");
                ulong displacement; int register;
                if((opcode!="movaps"&&opcode!="movups")||!operands.Success||!Hex(operands.Groups[1].Value,out displacement)||
                    !int.TryParse(operands.Groups[2].Value,out register)||register!=i||displacement!=(ulong)(0x20+i*16)||displacement+16>allocation) return 0;
                string bytes=(opcode=="movaps"?"0f29":"0f11")+(0x44+i*8).ToString("x2",System.Globalization.CultureInfo.InvariantCulture)+"24"+displacement.ToString("x2",System.Globalization.CultureInfo.InvariantCulture);
                if(!string.Equals(save.Groups[2].Value,bytes,StringComparison.OrdinalIgnoreCase)) return 0;
            }
            if(code[14].Groups[2].Value.ToLowerInvariant()!="488bc8"||fault.CallerStackPointer>0x7fffffffffffUL-allocation-24) return 0;
            return fault.CallerStackPointer+allocation;
        }
        public static string SavedArgumentsQuery(string stackPath,string callerPath) {
            ulong low=SavedArgumentBase(stackPath,callerPath);
            return low==0?null:".echo FILEWAY_CFG_SAVED_ARGS_BEGIN; dq "+low.ToString("x",System.Globalization.CultureInfo.InvariantCulture)+" L0n3; .echo FILEWAY_CFG_SAVED_ARGS_END";
        }
        public static SavedArguments ReadSavedArguments(string stackPath,string callerPath,string tuplePath,long main,long player,long hud) {
            string directory=Path.GetDirectoryName(Path.GetFullPath(stackPath));
            if(!string.Equals(directory,Path.GetDirectoryName(Path.GetFullPath(tuplePath)),StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException("saved_arguments_evidence_rejected");
            ulong low=SavedArgumentBase(stackPath,callerPath);
            if(low==0) return new SavedArguments(0);
            // The tuple query repeats the same dump context, code and stack frame.
            if(SavedArgumentBase(stackPath,tuplePath)!=low) throw new InvalidDataException("saved_arguments_evidence_rejected");
            string text=ReadBounded(tuplePath,FileShare.Read); string[] lines=text.Split('\n'); int begin=-1,end=-1;
            for(int i=0;i<lines.Length;i++) {
                if(lines[i].TrimEnd('\r')=="FILEWAY_CFG_SAVED_ARGS_BEGIN") { if(begin!=-1) throw new InvalidDataException("saved_arguments_evidence_rejected"); begin=i; }
                if(lines[i].TrimEnd('\r')=="FILEWAY_CFG_SAVED_ARGS_END") { if(end!=-1) throw new InvalidDataException("saved_arguments_evidence_rejected"); end=i; }
            }
            if(begin<0||end<=begin||end-begin>5||end==lines.Length-1) throw new InvalidDataException("saved_arguments_evidence_rejected");
            var values=new List<ulong>();
            for(int i=begin+1;i<end;i++) {
                if(lines[i].Length>2048) throw new InvalidDataException("saved_arguments_evidence_rejected");
                string[] fields=lines[i].Trim().Split((char[])null,StringSplitOptions.RemoveEmptyEntries); ulong address,value;
                if(fields.Length<2||fields.Length>3||!Address(fields[0],out address)||address!=low+(ulong)values.Count*8) throw new InvalidDataException("saved_arguments_evidence_rejected");
                for(int field=1;field<fields.Length;field++) {
                    if(values.Count>=3||!Address(fields[field],out value)) throw new InvalidDataException("saved_arguments_evidence_rejected");
                    values.Add(value);
                }
            }
            ulong candidate;
            if(values.Count!=3||!ContextArgument(text.Split('\n'),out candidate)) throw new InvalidDataException("saved_arguments_evidence_rejected");
            if(values[0]!=candidate) return new SavedArguments(0);
            ulong[] windows={unchecked((ulong)main),unchecked((ulong)player),unchecked((ulong)hud)}; int role=0,matches=0;
            for(int i=0;i<windows.Length;i++) if(windows[i]!=0&&windows[i]==values[2]) { matches++; role=i+1; }
            if(matches!=1) role=0;
            // 0=other/unknown; 1=WM_DESTROY; 2=WM_NCDESTROY; 3=WM_CLOSE.
            int message=values[1]==2?1:values[1]==0x82?2:values[1]==0x10?3:0;
            return new SavedArguments(1,1,role,message);
        }
        public static int RegionProgress(string path) {
            // Existing exact marker lines only; never retain command/log text.
            string text=ReadBounded(path,FileShare.ReadWrite); string[] lines=text.Split('\n');
            if(lines.Length>4096||Array.Exists(lines,line=>line.Length>2048)) return 0;
            string[] markers={"FILEWAY_CFG_CONTEXT_BEGIN","FILEWAY_CFG_CONTEXT_END","FILEWAY_CFG_TAIL_BEGIN",
                "FILEWAY_CFG_TAIL_END","FILEWAY_CFG_REGION_BEGIN","FILEWAY_CFG_REGION_END"};
            int next=0;
            for(int i=0;i<lines.Length-1;i++) {
                int index=Array.IndexOf(markers,lines[i].TrimEnd('\r'));
                if(index<0) continue;
                if(index!=next) return 0;
                next++;
            }
            return next;
        }
        static InvalidDataException PreCloseFailure(int reason) {
            var error=new InvalidDataException("pre_close_evidence_rejected"); error.Data["preCloseReason"]=reason; return error;
        }
        public static DebuggerParameter ReadPreCloseMapping(string stackPath,string regionPath,string snapshotPath) {
            string directory=Path.GetDirectoryName(Path.GetFullPath(stackPath));
            if(!string.Equals(directory,Path.GetDirectoryName(Path.GetFullPath(regionPath)),StringComparison.OrdinalIgnoreCase)||
                !string.Equals(directory,Path.GetDirectoryName(Path.GetFullPath(snapshotPath)),StringComparison.OrdinalIgnoreCase))
                throw PreCloseFailure(1);
            // Revalidate the same candidate and actual FREE state before using
            // pre-close metadata. Its semantic role is still only an argument.
            if(ReadCandidateRegion(stackPath,regionPath).State!=0x10000) throw PreCloseFailure(2);
            ulong candidate;
            if(!ContextArgument(ReadBounded(stackPath,FileShare.Read).Split('\n'),out candidate)) throw PreCloseFailure(2);
            return PreCloseMapping(ReadBounded(snapshotPath,FileShare.Read),candidate);
        }
        static DebuggerParameter PreCloseMapping(string text,ulong candidate) {
            string[] lines=text.Split('\n');
            if(lines.Length>4096||Array.Exists(lines,line=>line.Length>2048)) throw PreCloseFailure(3);
            int begin=-1,end=-1;
            for(int i=0;i<lines.Length;i++) {
                string line=lines[i].TrimEnd('\r');
                if(line=="FILEWAY_CFG_PRE_CLOSE_MODULES_BEGIN") { if(begin!=-1) throw PreCloseFailure(4); begin=i; }
                if(line=="FILEWAY_CFG_PRE_CLOSE_MODULES_END") { if(end!=-1) throw PreCloseFailure(4); end=i; }
            }
            if(begin<0||end<=begin||end-begin>1024||end==lines.Length-1) throw PreCloseFailure(4);
            var ranges=new Dictionary<string,ulong[]>(StringComparer.Ordinal); var anonymous=new List<ulong[]>();
            bool header=false; int rows=0;
            for(int i=begin+1;i<end;i++) {
                string line=lines[i].Trim();
                if(line.Length==0) continue;
                if(System.Text.RegularExpressions.Regex.IsMatch(line,@"^start[ \t]+end[ \t]+module name$")) {
                    if(header||rows!=0) throw PreCloseFailure(5); header=true; continue;
                }
                var row=System.Text.RegularExpressions.Regex.Match(line,@"^([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})[ \t]+([0-9a-fA-F]{1,16}|[0-9a-fA-F]{8}`[0-9a-fA-F]{8})[ \t]+(\S+)(?:[ \t]+.*)?$");
                ulong low,high;
                if(!header||!row.Success||!Address(row.Groups[1].Value,out low)||!Address(row.Groups[2].Value,out high)||low>=high||high-low>uint.MaxValue)
                    throw PreCloseFailure(6);
                rows++; string known=Module(row.Groups[3].Value);
                if(known==null) {
                    if(anonymous.Count>=512) throw PreCloseFailure(7);
                    anonymous.Add(new ulong[]{low,high,1});
                } else {
                    if(ranges.ContainsKey(known)) throw PreCloseFailure(8);
                    ranges.Add(known,new ulong[]{low,high});
                }
            }
            if(rows==0) throw PreCloseFailure(9);
            return MapAddress(0,candidate,ranges,new List<KeyValuePair<string,ulong[]>>(),anonymous);
        }
        public static RegionMetadata ReadCandidateRegion(string stackPath,string regionPath) {
            string stack=ReadBounded(stackPath,FileShare.Read); DebuggerFault fault;
            try { fault=Parse(stack); } catch(InvalidDataException) { throw SingleRegionEvidence.Invalid(2); }
            ulong candidate,queryCandidate;
            if(fault.HelperArgument==null||fault.HelperArgument.Classification!=6||!ContextArgument(stack.Split('\n'),out candidate))
                throw SingleRegionEvidence.Invalid(2);
            string region=ReadBounded(regionPath,FileShare.Read); DebuggerFault queriedFault;
            try { queriedFault=Parse(region); } catch(InvalidDataException) { throw SingleRegionEvidence.Invalid(3); }
            if(!ContextArgument(region.Split('\n'),out queryCandidate)||queryCandidate!=candidate)
                throw SingleRegionEvidence.Invalid(4);
            if(queriedFault.HelperArgument==null||queriedFault.HelperArgument.Classification!=6) throw SingleRegionEvidence.Invalid(3);
            return SingleRegionEvidence.Parse(region,candidate);
        }

        static string ReadBounded(string path,FileShare share) {
            byte[] bytes=new byte[1048577]; int count=0;
            using(var stream=new FileStream(path,FileMode.Open,FileAccess.Read,share)) {
                if(stream.Length>1048576) throw new InvalidDataException("debugger_evidence_too_large");
                while(count<bytes.Length) { int read=stream.Read(bytes,count,bytes.Length-count); if(read==0) break; count+=read; }
            }
            if(count>1048576) throw new InvalidDataException("debugger_evidence_too_large");
            return new UTF8Encoding(false,true).GetString(bytes,0,count);
        }
        public static DebuggerFault Parse(string text) {
            if(text==null||text.Length>1048576) throw new InvalidDataException("debugger_evidence_too_large");
            string[] lines=text.Split('\n');
            if(lines.Length>4096) throw new InvalidDataException("debugger_evidence_too_many_lines");
            uint code=0; int subcode=-1,codeCount=0,parameterCount=-1; ulong faultAddress=0;
            var ranges=new Dictionary<string,ulong[]>(StringComparer.Ordinal);
            var unloadedRanges=new List<KeyValuePair<string,ulong[]>>(); bool unloaded=false;
            var anonymousRanges=new List<ulong[]>(); int unloadedCount=0,modulesBegin=-1,modulesEnd=-1;
            for(int i=0;i<lines.Length;i++) {
                string marker=lines[i].TrimEnd('\r');
                if(marker=="FILEWAY_CFG_MODULES_BEGIN") {
                    if(modulesBegin!=-1) throw new InvalidDataException("debugger_module_section_invalid"); modulesBegin=i;
                }
                if(marker=="FILEWAY_CFG_MODULES_END") {
                    if(modulesEnd!=-1) throw new InvalidDataException("debugger_module_section_invalid"); modulesEnd=i;
                }
            }
            if((modulesBegin>=0||modulesEnd>=0)&&(modulesBegin<0||modulesEnd<=modulesBegin||modulesEnd-modulesBegin>1024))
                throw new InvalidDataException("debugger_module_section_invalid");
            var parameters=new Dictionary<int,ulong>();
            for(int lineIndex=0;lineIndex<lines.Length;lineIndex++) {
                string raw=lines[lineIndex];
                if(raw.Length>2048) continue;
                string line=raw.Trim();
                string[] parts=line.Split((char[])null,StringSplitOptions.RemoveEmptyEntries);
                ulong number,end;
                if(line.StartsWith("ExceptionCode:",StringComparison.Ordinal)) {
                    if(parts.Length<2||!Hex(parts[1],out number)||number!=0xc0000409||++codeCount!=1)
                        throw new InvalidDataException("debugger_exception_not_expected");
                    code=(uint)number;
                }
                else if(line.StartsWith("NumberParameters:",StringComparison.Ordinal)) {
                    int count;
                    if(parameterCount!=-1||parts.Length!=2||!int.TryParse(parts[1],System.Globalization.NumberStyles.None,System.Globalization.CultureInfo.InvariantCulture,out count)||count<0||count>15)
                        throw new InvalidDataException("debugger_invalid_parameter_count");
                    parameterCount=count;
                }
                else if(line.StartsWith("Parameter[",StringComparison.Ordinal)) {
                    var match=System.Text.RegularExpressions.Regex.Match(line,@"^Parameter\[([0-9]|1[0-4])\]:[ \t]+([0-9a-fA-F]{1,16})$");
                    int index;
                    if(!match.Success||!int.TryParse(match.Groups[1].Value,out index)||!Hex(match.Groups[2].Value,out number)||parameters.ContainsKey(index))
                        throw new InvalidDataException("debugger_invalid_parameter");
                    parameters.Add(index,number);
                    if(index==0&&number<=65535) subcode=(int)number;
                }
                else if(line.StartsWith("ExceptionAddress:",StringComparison.Ordinal)) {
                    if(parts.Length>=2&&Address(parts[1],out number)) faultAddress=number;
                }
                bool moduleScope=modulesBegin<0||(lineIndex>modulesBegin&&lineIndex<modulesEnd);
                if(moduleScope&&line=="Unloaded modules:") unloaded=true;
                if(moduleScope&&parts.Length>=3&&Address(parts[0],out number)&&Address(parts[1],out end)&&number<end) {
                    string module=Module(parts[2]);
                    // Current logs delimit lm so instruction bytes/operands can
                    // never masquerade as an anonymous module range. Legacy logs
                    // admit only lm-shaped unknown rows, never retain their names.
                    bool moduleRow=module!=null||modulesBegin>=0||(!unloaded&&parts.Length>=4&&parts[3].StartsWith("(",StringComparison.Ordinal))||(unloaded&&parts.Length==3);
                    if(moduleRow&&unloaded&&++unloadedCount>64) throw new InvalidDataException("debugger_unloaded_modules_exceeded");
                    if(module==null&&moduleRow) {
                        if(anonymousRanges.Count>=512) throw new InvalidDataException("debugger_anonymous_modules_exceeded");
                        anonymousRanges.Add(new ulong[]{number,end,unloaded?2UL:1UL});
                    } else if(module!=null) {
                        if(unloaded) {
                            unloadedRanges.Add(new KeyValuePair<string,ulong[]>(module,new ulong[]{number,end}));
                        } else {
                            if(ranges.ContainsKey(module)) throw new InvalidDataException("debugger_duplicate_module");
                            ranges.Add(module,new ulong[]{number,end});
                        }
                    }
                }
            }
            if(code!=0xc0000409) throw new InvalidDataException("debugger_exception_not_expected");
            var frames=new List<DebuggerFrame>(); var dispatchPcs=new Dictionary<int,ulong>(); int nextIndex=0; ulong instruction=faultAddress,callerReturnAddress=0,callerStackPointer=0;
            foreach(string raw in lines) {
                if(raw.Length>2048) continue;
                string[] parts=raw.Trim().Split((char[])null,StringSplitOptions.RemoveEmptyEntries);
                ulong index,ignored,returnAddress;
                if(parts.Length!=4||!Hex(parts[0],out index)||index>23||index<(ulong)nextIndex||(nextIndex==0&&index!=0)||
                    !Address(parts[1],out ignored)||!Address(parts[2],out returnAddress)) continue;
                ulong currentInstruction=index==(ulong)nextIndex?instruction:0;
                nextIndex=(int)index+1; instruction=returnAddress;
                string target=parts[3]; int bang=target.IndexOf('!'), plus=target.LastIndexOf("+0x",StringComparison.Ordinal);
                if(plus>=0&&bang>=plus) continue;
                string module=bang>=0?target.Substring(0,bang):plus>=0?target.Substring(0,plus):target;
                string known=Module(module);
                if(known==null) continue;
                string symbol=bang>=0?target.Substring(bang+1,(plus>=0?plus:target.Length)-bang-1):"";
                if(bang>=0&&!SymbolToken(symbol)) continue;
                ulong offset=0;
                if(plus>=0&&(!Hex(target.Substring(plus+3),out offset)||offset>uint.MaxValue)) continue;
                if(bang<0&&plus<0) continue;
                int kind=bang>=0?2:1;
                if(bang>=0&&!Array.Exists(Symbols,name=>name.Equals(symbol,StringComparison.Ordinal))) {
                    symbol=""; offset=0; kind=0;
                    ulong[] range;
                    if(ranges.TryGetValue(known,out range)&&currentInstruction>=range[0]&&currentInstruction<range[1]&&currentInstruction-range[0]<=uint.MaxValue) {
                        offset=currentInstruction-range[0]; kind=1;
                    }
                }
                ulong[] callerRange;
                if(index==2&&known=="ntdll"&&kind==1&&ranges.TryGetValue("ntdll",out callerRange)&&
                    currentInstruction>=callerRange[0]&&currentInstruction<callerRange[1]&&currentInstruction-callerRange[0]==offset)
                { callerReturnAddress=currentInstruction; callerStackPointer=ignored; }
                if(index>=3&&index<=5&&known=="USER32"&&ranges.TryGetValue("USER32",out callerRange)&&
                    currentInstruction>=callerRange[0]&&currentInstruction<callerRange[1]&&currentInstruction-callerRange[0]<=uint.MaxValue&&
                    (kind!=1||offset==currentInstruction-callerRange[0])) dispatchPcs.Add((int)index,currentInstruction);
                frames.Add(new DebuggerFrame((int)index,known,symbol,offset,kind));
            }
            if(parameterCount>=0) {
                if(parameters.Count!=parameterCount) throw new InvalidDataException("debugger_parameter_count_mismatch");
                foreach(int index in parameters.Keys) if(index>=parameterCount) throw new InvalidDataException("debugger_parameter_count_mismatch");
            }
            var mapped=new List<DebuggerParameter>();
            for(int parameterIndex=1;parameterIndex<15;parameterIndex++) {
                ulong parameterValue;
                if(parameterCount<0||!parameters.TryGetValue(parameterIndex,out parameterValue)) continue;
                mapped.Add(MapAddress(parameterIndex,parameterValue,ranges,unloadedRanges,anonymousRanges));
            }
            int helperStatus,tailStatus; ulong helperBase,unusedBase;
            var instructions=Helper(lines,ranges,out helperStatus,out helperBase);
            var tail=Helper(lines,ranges,out tailStatus,out unusedBase,true,helperBase);
            DebuggerParameter argument=null; ulong candidate;
            if(subcode==10&&parameterCount>=1&&frames.Count>=2&&FrameIs(frames[0],0,"RtlFailFast2",0)&&
                FrameIs(frames[1],1,"RtlpHandleInvalidUserCallTarget",0x5d)&&TailHasArgumentFlow(tail)&&ContextArgument(lines,out candidate))
                argument=MapAddress(0,candidate,ranges,unloadedRanges,anonymousRanges);
            ulong[] ntdllRange; ranges.TryGetValue("ntdll",out ntdllRange);
            return new DebuggerFault(code,subcode,parameterCount,frames.ToArray(),mapped.ToArray(),helperStatus,instructions,tailStatus,tail,argument,
                ntdllRange==null?0:ntdllRange[0],ntdllRange==null?0:ntdllRange[1],helperBase,callerReturnAddress,callerStackPointer,ranges,dispatchPcs);
        }
    }

    public sealed class Image {
        public readonly int Width, Height; public readonly byte[] Pixels;
        public Image(int width, int height, byte[] pixels) {
            if (width < 1 || height < 1 || width > 8192 || height > 8192 || (long)width * height > 16777216 || pixels.Length != width * height * 4)
                throw new InvalidOperationException("capture_bounds_invalid");
            Width=width; Height=height; Pixels=pixels;
        }
        bool Color(double x, double y, int r, int g, int b, int tolerance) {
            int px=Math.Min(Width-1, Math.Max(0, (int)x)), py=Math.Min(Height-1, Math.Max(0, (int)y));
            int offset=(py*Width+px)*4;
            return Math.Abs(Pixels[offset+2]-r)<=tolerance && Math.Abs(Pixels[offset+1]-g)<=tolerance && Math.Abs(Pixels[offset]-b)<=tolerance;
        }
        public int DecodeFrame(int frameCount) {
            double scale=Math.Min(Width/160.0, Height/90.0);
            double x=(Width-160*scale)/2, y=(Height-90*scale)/2;
            if (scale<2 || !Color(x+20*scale,y+37*scale,240,48,48,48)
                || !Color(x+140*scale,y+37*scale,48,232,72,48)
                || !Color(x+20*scale,y+52*scale,56,80,240,48)
                || !Color(x+140*scale,y+52*scale,240,224,48,48)) return -1;
            int counter=0;
            for(int bit=0;bit<16;bit++) {
                double sx=x+(50+bit*4)*scale, sy=y+45*scale;
                if(Color(sx,sy,240,240,240,48)) counter|=1<<bit;
                else if(!Color(sx,sy,24,24,24,32)) return -1;
            }
            if(counter>=frameCount) return -1;
            // Hue, not brightness: the HUD gradient may dim the lower marker.
            int mx=Math.Min(Width-1,(int)(x+(16+counter%128)*scale)), my=Math.Min(Height-1,(int)(y+65*scale));
            int offset=(my*Width+mx)*4;
            if(Pixels[offset+2]-Pixels[offset+1]<55 || Pixels[offset]-Pixels[offset+1]<55) return -1;
            return counter;
        }
        static void BigEndian(Stream stream, uint value) {
            stream.WriteByte((byte)(value>>24)); stream.WriteByte((byte)(value>>16)); stream.WriteByte((byte)(value>>8)); stream.WriteByte((byte)value);
        }
        static void PngChunk(Stream stream, string type, byte[] bytes) {
            BigEndian(stream,(uint)bytes.Length);
            byte[] kind=Encoding.ASCII.GetBytes(type); stream.Write(kind,0,4); stream.Write(bytes,0,bytes.Length);
            uint crc=0xffffffff;
            foreach(byte value in kind) { crc^=value; for(int i=0;i<8;i++) crc=(crc>>1)^((crc&1)!=0?0xedb88320u:0); }
            foreach(byte value in bytes) { crc^=value; for(int i=0;i<8;i++) crc=(crc>>1)^((crc&1)!=0?0xedb88320u:0); }
            BigEndian(stream,crc^0xffffffff);
        }
        public void SavePng(string path) {
            using(var output=new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None)) {
                output.Write(new byte[]{137,80,78,71,13,10,26,10},0,8);
                using(var header=new MemoryStream()) {
                    BigEndian(header,(uint)Width); BigEndian(header,(uint)Height);
                    header.Write(new byte[]{8,2,0,0,0},0,5); PngChunk(output,"IHDR",header.ToArray());
                }
                using(var compressed=new MemoryStream()) {
                    using(var zlib=new ZLibStream(compressed,CompressionLevel.Fastest,true)) {
                        byte[] row=new byte[1+Width*3];
                        for(int y=0;y<Height;y++) {
                            for(int x=0;x<Width;x++) { int src=(y*Width+x)*4, dst=1+x*3; row[dst]=Pixels[src+2]; row[dst+1]=Pixels[src+1]; row[dst+2]=Pixels[src]; }
                            zlib.Write(row,0,row.Length);
                        }
                    }
                    PngChunk(output,"IDAT",compressed.ToArray());
                }
                PngChunk(output,"IEND",Array.Empty<byte>());
            }
        }
    }

    public static class Native {
        [DllImport("user32.dll")] static extern IntPtr OpenInputDesktop(uint flags,bool inherit,uint access);
        [DllImport("user32.dll")] static extern bool CloseDesktop(IntPtr desktop);
        [DllImport("user32.dll",CharSet=CharSet.Unicode)] static extern bool GetUserObjectInformationW(IntPtr handle,int index,StringBuilder value,uint length,out uint needed);
        [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc callback,IntPtr argument);
        [DllImport("user32.dll")] public static extern bool IsWindow(IntPtr window);
        [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr window);
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr window,out uint process);
        [DllImport("user32.dll")] public static extern IntPtr GetWindow(IntPtr window,uint command);
        [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr window,uint flags);
        [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window,out Bounds rectangle);
        [DllImport("user32.dll",CharSet=CharSet.Unicode)] static extern int GetWindowTextW(IntPtr window,StringBuilder text,int size);
        [DllImport("user32.dll",CharSet=CharSet.Unicode)] public static extern IntPtr FindWindowExW(IntPtr parent,IntPtr after,string className,string title);
        [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr window);
        [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr window,IntPtr dc);
        [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleDC(IntPtr dc);
        [DllImport("gdi32.dll")] static extern IntPtr CreateDIBSection(IntPtr dc,ref BitmapInfo info,uint usage,out IntPtr bits,IntPtr section,uint offset);
        [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr dc,IntPtr item);
        [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr item);
        [DllImport("gdi32.dll")] static extern bool DeleteDC(IntPtr dc);
        [DllImport("gdi32.dll")] static extern bool BitBlt(IntPtr dc,int x,int y,int width,int height,IntPtr source,int sourceX,int sourceY,uint operation);
        [DllImport("gdi32.dll")] static extern bool GdiFlush();
        [DllImport("dwmapi.dll")] static extern int DwmFlush();
        [DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr window,uint message,UIntPtr wParam,IntPtr lParam);
        [DllImport("user32.dll")] static extern IntPtr MonitorFromWindow(IntPtr window,uint flags);
        [StructLayout(LayoutKind.Sequential)] struct MonitorInfo { public uint Size; public Bounds Monitor,Work; public uint Flags; }
        [DllImport("user32.dll")] static extern bool GetMonitorInfoW(IntPtr monitor,ref MonitorInfo info);
        [DllImport("kernel32.dll")] static extern IntPtr CreateToolhelp32Snapshot(uint flags,uint process);
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern bool Process32FirstW(IntPtr snapshot,ref ProcessEntry entry);
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern bool Process32NextW(IntPtr snapshot,ref ProcessEntry entry);
        [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);

        public static string DesktopBlocker() {
            if(!Environment.UserInteractive || System.Diagnostics.Process.GetCurrentProcess().SessionId==0) return "noninteractive_session";
            IntPtr desktop=OpenInputDesktop(0,false,1);
            if(desktop==IntPtr.Zero) return "input_desktop_unavailable";
            try {
                var name=new StringBuilder(256); uint needed;
                if(!GetUserObjectInformationW(desktop,2,name,512,out needed)) return "input_desktop_query_failed";
                return name.ToString().Equals("Default",StringComparison.OrdinalIgnoreCase)?null:"locked_or_secure_desktop";
            } finally { CloseDesktop(desktop); }
        }
        public static uint ProcessId(IntPtr window) { uint process; GetWindowThreadProcessId(window,out process); return process; }
        public static int[] ChildHosts(int parent) {
            IntPtr snapshot=CreateToolhelp32Snapshot(2,0);
            if(snapshot==new IntPtr(-1)) throw new InvalidOperationException("process_snapshot_unavailable");
            try {
                var result=new List<int>(); var entry=new ProcessEntry { Size=(uint)Marshal.SizeOf<ProcessEntry>() };
                if(!Process32FirstW(snapshot,ref entry)) throw new InvalidOperationException("process_snapshot_unavailable");
                do { if(entry.ParentProcessId==parent&&entry.Executable.Equals("fileway-host.exe",StringComparison.OrdinalIgnoreCase)) result.Add((int)entry.ProcessId); }
                while(Process32NextW(snapshot,ref entry));
                return result.ToArray();
            } finally { CloseHandle(snapshot); }
        }
        public static IntPtr[] Windows(int process) {
            var windows=new List<IntPtr>();
            EnumWindows((window,argument)=>{ if(ProcessId(window)==process && IsWindowVisible(window)) windows.Add(window); return true; },IntPtr.Zero);
            return windows.ToArray();
        }
        public static string Title(IntPtr window) { var text=new StringBuilder(512); GetWindowTextW(window,text,512); return text.ToString(); }
        public static Bounds Rectangle(IntPtr window) {
            Bounds value; if(!GetWindowRect(window,out value)||value.Width<1||value.Height<1) throw new InvalidOperationException("window_bounds_unavailable"); return value;
        }
        public static IntPtr Player(int process) {
            IntPtr found=IntPtr.Zero;
            foreach(var window in Windows(process)) if(FindWindowExW(window,IntPtr.Zero,"STATIC","Fileway video")!=IntPtr.Zero) {
                if(found!=IntPtr.Zero) throw new InvalidOperationException("player_window_ambiguous"); found=window;
            }
            return found;
        }
        public static IntPtr MainApplicationWindow(int process) {
            IntPtr found=IntPtr.Zero;
            foreach(var window in Windows(process)) {
                string title=Title(window);
                if(ProcessId(window)!=(uint)process||!IsMainApplicationCandidate(title,GetWindow(window,4)!=IntPtr.Zero,
                    FindWindowExW(window,IntPtr.Zero,"STATIC","Fileway video")!=IntPtr.Zero)) continue;
                if(found!=IntPtr.Zero) throw new InvalidOperationException("main_window_ambiguous");
                found=window;
            }
            return found;
        }
        public static bool IsMainApplicationCandidate(string title,bool owned,bool hasVideo) {
            return !owned&&!hasVideo&&(title=="Fileway"||title=="栖卷");
        }
        public static IntPtr Surface(int process,string suffix) {
            IntPtr found=IntPtr.Zero;
            foreach(var window in Windows(process)) if(Title(window).EndsWith(suffix,StringComparison.OrdinalIgnoreCase)) {
                if(found!=IntPtr.Zero) throw new InvalidOperationException("surface_window_ambiguous"); found=window;
            }
            return found;
        }
        public static bool InFamily(IntPtr foreground,IntPtr owner) {
            for(int i=0;i<32 && foreground!=IntPtr.Zero;i++) {
                IntPtr root=GetAncestor(foreground,2);
                if(foreground==owner||root==owner) return true;
                foreground=GetWindow(root==IntPtr.Zero?foreground:root,4);
            }
            return false;
        }
        public static void AssertCaptureSafe(IntPtr target,Bounds rectangle) {
            string blocker=DesktopBlocker(); if(blocker!=null) throw new InvalidOperationException(blocker);
            if(!InFamily(GetForegroundWindow(),target)) throw new InvalidOperationException("foreground_outside_test_app");
            uint process=ProcessId(target); bool obscured=false;
            // EnumWindows visits top-level windows in z-order. Never retain a
            // screen region obscured by another process, even a topmost prompt.
            EnumWindows((window,argument)=> {
                if(window==target) return false;
                Bounds other;
                if(IsWindowVisible(window)&&ProcessId(window)!=process&&GetWindowRect(window,out other)
                    &&other.Left<rectangle.Right&&other.Right>rectangle.Left&&other.Top<rectangle.Bottom&&other.Bottom>rectangle.Top) { obscured=true; return false; }
                return true;
            },IntPtr.Zero);
            if(obscured) throw new InvalidOperationException("foreign_window_obscures_capture");
        }
        public static Image Capture(IntPtr target) {
            Bounds rectangle=Rectangle(target); AssertCaptureSafe(target,rectangle);
            int width=rectangle.Width,height=rectangle.Height;
            if(width>8192||height>8192||(long)width*height>16777216) throw new InvalidOperationException("capture_bounds_invalid");
            IntPtr screen=GetDC(IntPtr.Zero),memory=IntPtr.Zero,bitmap=IntPtr.Zero,previous=IntPtr.Zero;
            try {
                if(screen==IntPtr.Zero) throw new InvalidOperationException("screen_dc_unavailable");
                memory=CreateCompatibleDC(screen); var info=new BitmapInfo { Size=40,Width=width,Height=-height,Planes=1,BitCount=32 };
                IntPtr bits; bitmap=CreateDIBSection(screen,ref info,0,out bits,IntPtr.Zero,0);
                if(memory==IntPtr.Zero||bitmap==IntPtr.Zero||bits==IntPtr.Zero) throw new InvalidOperationException("capture_surface_unavailable");
                previous=SelectObject(memory,bitmap); DwmFlush();
                if(!BitBlt(memory,0,0,width,height,screen,rectangle.Left,rectangle.Top,0x40cc0020)) throw new InvalidOperationException("screen_capture_failed");
                GdiFlush(); var pixels=new byte[checked(width*height*4)]; Marshal.Copy(bits,pixels,0,pixels.Length);
                AssertCaptureSafe(target,rectangle);
                return new Image(width,height,pixels);
            } finally {
                if(previous!=IntPtr.Zero) SelectObject(memory,previous);
                if(bitmap!=IntPtr.Zero) DeleteObject(bitmap);
                if(memory!=IntPtr.Zero) DeleteDC(memory);
                if(screen!=IntPtr.Zero) ReleaseDC(IntPtr.Zero,screen);
            }
        }
        public static bool IsFullscreen(IntPtr window) {
            var info=new MonitorInfo { Size=(uint)Marshal.SizeOf<MonitorInfo>() };
            if(!GetMonitorInfoW(MonitorFromWindow(window,2),ref info)) throw new InvalidOperationException("monitor_bounds_unavailable");
            Bounds bounds=Rectangle(window);
            return Math.Abs(bounds.Left-info.Monitor.Left)<=1&&Math.Abs(bounds.Top-info.Monitor.Top)<=1
                &&Math.Abs(bounds.Right-info.Monitor.Right)<=1&&Math.Abs(bounds.Bottom-info.Monitor.Bottom)<=1;
        }
    }

    public sealed class Probe : IDisposable {
        readonly ManualResetEvent ready=new ManualResetEvent(false); readonly Thread thread;
        readonly WindowProc procedure; public IntPtr Window { get; private set; }
        [DllImport("user32.dll",CharSet=CharSet.Unicode)] static extern ushort RegisterClassW(ref WindowClass windowClass);
        [DllImport("user32.dll",CharSet=CharSet.Unicode)] static extern IntPtr CreateWindowExW(uint extended,string className,string title,uint style,int x,int y,int width,int height,IntPtr parent,IntPtr menu,IntPtr instance,IntPtr parameter);
        [DllImport("user32.dll")] static extern IntPtr DefWindowProcW(IntPtr window,uint message,UIntPtr wParam,IntPtr lParam);
        [DllImport("user32.dll")] static extern int GetMessageW(out Message message,IntPtr window,uint minimum,uint maximum);
        [DllImport("user32.dll")] static extern bool TranslateMessage(ref Message message);
        [DllImport("user32.dll")] static extern IntPtr DispatchMessageW(ref Message message);
        [DllImport("user32.dll")] static extern void PostQuitMessage(int code);
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr window);
        [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr window);
        [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr window,IntPtr dc);
        [DllImport("user32.dll")] static extern int FillRect(IntPtr dc,ref Bounds bounds,IntPtr brush);
        [DllImport("user32.dll")] static extern bool ValidateRect(IntPtr window,IntPtr rectangle);
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern IntPtr GetModuleHandleW(string name);
        [DllImport("gdi32.dll")] static extern IntPtr CreateSolidBrush(uint color);
        [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr item);
        public Probe() {
            procedure=Procedure; thread=new Thread(Run); thread.IsBackground=true; thread.SetApartmentState(ApartmentState.STA); thread.Start();
            if(!ready.WaitOne(5000)||Window==IntPtr.Zero) throw new InvalidOperationException("desktop_probe_unavailable");
        }
        void Run() {
            try {
                string name="FilewaySmokeProbe"+Guid.NewGuid().ToString("N"); IntPtr instance=GetModuleHandleW(null);
                var windowClass=new WindowClass { Procedure=Marshal.GetFunctionPointerForDelegate(procedure),ClassName=name,Instance=instance };
                if(RegisterClassW(ref windowClass)==0) { ready.Set(); return; }
                Window=CreateWindowExW(0x88,name,"Fileway synthetic capture preflight",0x90000000,32,32,144,96,IntPtr.Zero,IntPtr.Zero,instance,IntPtr.Zero);
                if(Window!=IntPtr.Zero) { Paint(Window); SetForegroundWindow(Window); }
                ready.Set(); Message message;
                if(Window!=IntPtr.Zero) while(GetMessageW(out message,IntPtr.Zero,0,0)>0) { TranslateMessage(ref message); DispatchMessageW(ref message); }
            } catch { Window=IntPtr.Zero; ready.Set(); }
        }
        void Paint(IntPtr window) {
            IntPtr dc=GetDC(window);
            try { uint[] colors={0x3030f0,0x48e830,0xf05038};
                for(int i=0;i<3;i++) { var rectangle=new Bounds { Left=i*48,Top=0,Right=(i+1)*48,Bottom=96 }; IntPtr brush=CreateSolidBrush(colors[i]);
                    try { FillRect(dc,ref rectangle,brush); } finally { DeleteObject(brush); }
                }
            } finally { ReleaseDC(window,dc); ValidateRect(window,IntPtr.Zero); }
        }
        IntPtr Procedure(IntPtr window,uint message,UIntPtr wParam,IntPtr lParam) {
            if(message==0x0f) { Paint(window); return IntPtr.Zero; }
            if(message==0x14) return new IntPtr(1);
            if(message==2) { PostQuitMessage(0); return IntPtr.Zero; }
            return DefWindowProcW(window,message,wParam,lParam);
        }
        public void Dispose() { if(Window!=IntPtr.Zero) Native.PostMessageW(Window,0x10,UIntPtr.Zero,IntPtr.Zero); thread.Join(3000); ready.Dispose(); }
    }
}
'@

function Remember-ShutdownSurface([string] $Role, [IntPtr] $Window) {
    if ($CaptureShutdownStack -and $Role -in @('player', 'hud') -and $Window -ne [IntPtr]::Zero -and
        $script:process.StartTime.ToUniversalTime().Ticks -eq $script:appStartTicks -and
        [Fileway.PlayerSmoke.Native]::IsWindow($Window) -and [Fileway.PlayerSmoke.Native]::ProcessId($Window) -eq $script:process.Id) {
        $script:shutdownWindows[$Role] = $Window
    }
}
function Get-Surface([string] $Role) {
    $processId = $script:process.Id
    if ($Role -eq 'player') {
        $window = [Fileway.PlayerSmoke.Native]::Player($processId)
        Remember-ShutdownSurface $Role $window
        return $window
    }
    $suffixes = if ($Role -eq 'settings') { @(' 播放设置', ' playback settings') } else { @(' 播放控制', ' playback controls') }
    foreach ($suffix in $suffixes) {
        $window = [Fileway.PlayerSmoke.Native]::Surface($processId, $suffix)
        if ($window -ne [IntPtr]::Zero) { Remember-ShutdownSurface $Role $window; return $window }
    }
    return [IntPtr]::Zero
}

function Find-Elements($Value) {
    if ($Value -is [System.Collections.IDictionary]) {
        if ($Value.Contains('selector') -and $Value.Contains('type')) { $Value }
        foreach ($child in $Value.Values) { Find-Elements $child }
    } elseif ($Value -is [System.Collections.IEnumerable] -and $Value -isnot [string]) {
        foreach ($child in $Value) { Find-Elements $child }
    }
}

function Find-Control([IntPtr] $Window, [string] $NamePattern, [string] $Type = 'Button', [switch] $Optional) {
    $tree = Invoke-WinApp @('ui', 'inspect', '-w', $Window.ToInt64().ToString(), '--depth', '12', '--json')
    if (-not $tree.Contains('windows')) { Stop-Smoke 'inspect_windows_contract_missing' }
    $elements = @(Find-Elements $tree | Where-Object { $_.type -eq $Type -and $_.name -match $NamePattern -and $_.isEnabled -and -not $_.isOffscreen })
    if ($elements.Count -eq 0 -and $Optional) { return $null }
    if ($elements.Count -ne 1) { Stop-Smoke 'control_missing_or_ambiguous' }
    return $elements[0]
}

function Wait-Control([IntPtr] $Window, [string] $NamePattern, [string] $Type = 'Button') {
    return Wait-Condition { Find-Control $Window $NamePattern $Type -Optional } 'expected_control_state_not_observed'
}

function Invoke-Control([IntPtr] $Window, [string] $NamePattern, [string] $Type = 'Button') {
    $element = Wait-Control $Window $NamePattern $Type
    $result = Invoke-WinApp @('ui', 'invoke', $element.selector, '-w', $Window.ToInt64().ToString(), '--action', 'invoke', '--json')
    if ($result.performedAction -ne 'invoke' -or $result.hwnd -ne $Window.ToInt64()) { Stop-Smoke 'invoke_effect_contract_mismatch' }
}

function Send-Key([IntPtr] $Window, [string] $Key) {
    $null = Invoke-WinApp @('ui', 'send-keys', $Key, '-w', $Window.ToInt64().ToString(), '--via', 'send-input', '--json')
}

function Show-Hud([IntPtr] $Player) {
    Send-Key $Player 'f10'
    $null = Wait-Condition { $window = Get-Surface 'hud'; if ($window -ne [IntPtr]::Zero) { $window } } 'hud_not_visible'
}

function Capture-Frame([IntPtr] $Player, [int] $FrameCount) {
    $image = [Fileway.PlayerSmoke.Native]::Capture($Player)
    $number = $image.DecodeFrame($FrameCount)
    if ($number -lt 0) { return $null }
    return @{ image = $image; frame = $number }
}

function Save-Frame([IntPtr] $Player, [int] $FrameCount, [string] $Name) {
    $frame = Wait-Condition { Capture-Frame $Player $FrameCount } 'actual_video_pixels_not_decodable' 5000
    $frame.image.SavePng((Artifact-Path $Name))
    return $frame.frame
}

function Validate-Fixture([string] $Path) {
    $path = Assert-ExternalPath $Path
    if ([System.IO.Path]::GetExtension($path) -ine '.avi') { Stop-Smoke 'synthetic_avi_required' }
    $manifestPath = "$path.fixture.json"
    if (-not [System.IO.File]::Exists($path) -or -not [System.IO.File]::Exists($manifestPath)) { Stop-Smoke 'synthetic_fixture_manifest_missing' }
    if ((Get-Item -LiteralPath $path).Attributes -band [System.IO.FileAttributes]::ReparsePoint) { Stop-Smoke 'reparse_fixture_rejected' }
    if ((Get-Item -LiteralPath $manifestPath).Attributes -band [System.IO.FileAttributes]::ReparsePoint) { Stop-Smoke 'reparse_manifest_rejected' }
    if ((Get-Item -LiteralPath $manifestPath).Length -gt 4096) { Stop-Smoke 'fixture_manifest_too_large' }
    $manifest = Get-Content -Raw -LiteralPath $manifestPath | ConvertFrom-Json -AsHashtable
    $keys = @('schemaVersion', 'fixtureId', 'width', 'height', 'framesPerSecond', 'frameCount', 'byteLength', 'sha256')
    if ($manifest.Count -ne $keys.Count -or @($manifest.Keys | Where-Object { $_ -notin $keys }).Count -ne 0) { Stop-Smoke 'fixture_manifest_schema_mismatch' }
    # A caller-authored manifest alone is not provenance. Pin the deterministic
    # 180-second byte hash as well, so arbitrary local media cannot be admitted.
    if ($manifest.schemaVersion -ne 1 -or $manifest.fixtureId -ne 'fileway-player-smoke-v1' -or $manifest.width -ne 160 -or $manifest.height -ne 90 -or $manifest.framesPerSecond -ne 12 -or
        $manifest.frameCount -ne 2160 -or $manifest.byteLength -ne 93364072 -or
        $manifest.sha256 -cne '6549098053b18f0b25d8aad3119b37464f3e955cc1b12c553671555bbcc4593e') { Stop-Smoke 'fixture_contract_mismatch' }
    # Keep a read-share-only handle open through playback: another writer cannot
    # replace verified bytes between hashing and the native engine's open.
    $script:fixtureStream = [System.IO.FileStream]::new($path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::Read)
    if ((Get-Item -LiteralPath $path).Length -ne $manifest.byteLength -or (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash -ine $manifest.sha256) { Stop-Smoke 'fixture_hash_mismatch' }
    return @{ path = $path; frameCount = [int]$manifest.frameCount }
}

function Copy-SafeDiagnostics {
    $path = Join-Path $script:privateRoot 'diagnostics\player-responsiveness.json'
    if (-not [System.IO.File]::Exists($path)) { return $false }
    if ((Get-Item -LiteralPath $path).Length -gt 262144) { Stop-Smoke 'diagnostic_report_too_large' }
    $report = Get-Content -Raw -LiteralPath $path | ConvertFrom-Json -AsHashtable
    $allowed = @('Format', 'EventsRecorded', 'ContendedWrites', 'HitTests', 'SnapshotApplications', 'ProbePending', 'ProbeAgeMicroseconds', 'Entries')
    if ($report.Count -ne $allowed.Count -or @($report.Keys | Where-Object { $_ -notin $allowed }).Count -ne 0 -or $report.Format -ne 1 -or $report.Entries.Count -gt 512) { Stop-Smoke 'diagnostic_schema_mismatch' }
    foreach ($key in $allowed | Where-Object { $_ -ne 'Entries' }) {
        if ($report[$key] -isnot [long] -and $report[$key] -isnot [int] -and $report[$key] -isnot [bool]) { Stop-Smoke 'diagnostic_nonnumeric_data' }
    }
    foreach ($entry in $report.Entries) {
        if ($entry.Count -ne 4 -or @($entry.Keys | Where-Object { $_ -notin @('Sequence', 'ElapsedMicroseconds', 'Event', 'Value') }).Count -ne 0) { Stop-Smoke 'diagnostic_entry_schema_mismatch' }
        foreach ($value in $entry.Values) { if ($value -isnot [long] -and $value -isnot [int]) { Stop-Smoke 'diagnostic_nonnumeric_entry' } }
    }
    Write-Json 'player-responsiveness.json' $report
    if (-not $script:responsivenessTimingsRecorded) {
        $script:responsivenessTimingsRecorded = $true
        try {
            $rows = [System.Collections.Generic.List[long[]]]::new()
            foreach ($entry in $report.Entries) {
                $rows.Add([long[]]@([long]$entry.Sequence, [long]$entry.ElapsedMicroseconds, [long]$entry.Event, [long]$entry.Value))
            }
            $timings = @([Fileway.PlayerSmoke.ResponsivenessEvidence]::Pair($rows.ToArray()))
            foreach ($timing in $timings) {
                Record-Observation 'player-internal-timing' @{
                    metric = [int]$timing.Metric; startEvent = [int]$timing.StartEvent; value = [long]$timing.Value
                    startSequence = [long]$timing.StartSequence; endSequence = [long]$timing.EndSequence; durationMicroseconds = [long]$timing.DurationMicroseconds
                }
            }
            Record-Observation 'player-internal-timing-result' @{ status = 1; count = [int]$timings.Length }
        } catch { Record-Observation 'player-internal-timing-result' @{ status = 2; count = 0 } }
    }
    return $true
}

function Assert-SdkDebugger {
    $candidate = Join-Path ${env:ProgramFiles(x86)} 'Windows Kits\10\Debuggers\x64\cdb.exe'
    if (-not [IO.File]::Exists($candidate)) { Stop-Smoke 'installed_sdk_debugger_missing' -EnvironmentBlocked }
    $signature = Get-AuthenticodeSignature -LiteralPath $candidate
    if ($signature.Status -ne 'Valid' -or $null -eq $signature.SignerCertificate -or
        $signature.SignerCertificate.Subject -notmatch '(^|,\s*)O=Microsoft Corporation(,|$)') {
        Stop-Smoke 'sdk_debugger_signature_invalid' -EnvironmentBlocked
    }
    $script:cdbPath = $candidate
    $script:ntdllPath = Join-Path ([Environment]::SystemDirectory) 'ntdll.dll'
    $signature = Get-AuthenticodeSignature -LiteralPath $script:ntdllPath
    if ($signature.Status -ne 'Valid' -or $null -eq $signature.SignerCertificate -or
        $signature.SignerCertificate.Subject -notmatch '(^|,\s*)O=Microsoft Corporation(,|$)') {
        Stop-Smoke 'system_ntdll_signature_invalid' -EnvironmentBlocked
    }
}

function Start-ShutdownDebugger {
    if (-not $CaptureShutdownStack) { return }
    $script:debuggerAttachPhase = 1
    $script:process.Refresh()
    if ($script:process.HasExited -or $script:process.StartTime.ToUniversalTime().Ticks -ne $script:appStartTicks -or
        -not [string]::Equals($script:process.MainModule.FileName, [IO.Path]::GetFullPath($AppPath), [StringComparison]::OrdinalIgnoreCase)) {
        Stop-Smoke 'debugger_app_identity_mismatch'
    }
    $ntdllModules = @($script:process.Modules | Where-Object { $_.ModuleName -ieq 'ntdll.dll' })
    if ($ntdllModules.Count -ne 1 -or
        -not [string]::Equals($ntdllModules[0].FileName, $script:ntdllPath, [StringComparison]::OrdinalIgnoreCase)) {
        Stop-Smoke 'debugger_system_module_identity_mismatch'
    }
    $script:debuggerAttachPhase = 2
    $main = [Fileway.PlayerSmoke.Native]::MainApplicationWindow($script:process.Id)
    if ($main -ne [IntPtr]::Zero -and [Fileway.PlayerSmoke.Native]::IsWindow($main) -and
        [Fileway.PlayerSmoke.Native]::ProcessId($main) -eq $script:process.Id) { $script:shutdownWindows.main = $main }
    foreach ($role in @('player', 'hud')) {
        $known = $script:shutdownWindows[$role]
        if ($known -ne [IntPtr]::Zero -and [Fileway.PlayerSmoke.Native]::IsWindow($known) -and
            [Fileway.PlayerSmoke.Native]::ProcessId($known) -ne $script:process.Id) { $script:shutdownWindows[$role] = [IntPtr]::Zero }
    }
    # Relative dump name is interpreted only in the fresh private working directory.
    # gn preserves NOT HANDLED semantics. -pd prevents debugger cleanup from killing
    # the app. Neither WER nor any system-wide debugger/security setting is changed.
    $commands = 'sxe -c ".dump /muF /o shutdown.dmp; gn" -c2 ".dump /muF /o shutdown.dmp; gn" 0xc0000409' + "`n" +
        '.echo FILEWAY_CFG_PRE_CLOSE_MODULES_BEGIN; lm o; .echo FILEWAY_CFG_PRE_CLOSE_MODULES_END' + "`n" +
        '.echo FILEWAY_SHUTDOWN_DEBUGGER_READY' + "`n" + 'g' + "`n"
    $commandFile = Join-Path $script:privateRoot 'shutdown-debugger.cmd'
    $log = Join-Path $script:privateRoot 'shutdown-debugger.log'
    [IO.File]::WriteAllText($commandFile, $commands, [Text.UTF8Encoding]::new($false))
    $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.WorkingDirectory = $script:privateRoot
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    foreach ($argument in @('-p', $script:process.Id.ToString(), '-pd', '-G', '-sins', '-noshell', '-y', $script:privateRoot,
        '-logo', $log, '-cf', $commandFile)) { $start.ArgumentList.Add($argument) }
    $script:debuggerAttachPhase = 3
    $script:shutdownDebugger = [Diagnostics.Process]::Start($start)
    $script:shutdownDebuggerOutput = $script:shutdownDebugger.StandardOutput.ReadToEndAsync()
    $script:shutdownDebuggerError = $script:shutdownDebugger.StandardError.ReadToEndAsync()
    $script:debuggerAttachPhase = 4
    $watch = [Diagnostics.Stopwatch]::StartNew()
    while ($watch.ElapsedMilliseconds -lt 10000) {
        if ($script:shutdownDebugger.HasExited -or $script:process.HasExited) { Stop-Smoke 'debugger_attach_failed' }
        if ([IO.File]::Exists($log)) {
            $size = (Get-Item -LiteralPath $log).Length
            if ($size -gt 1048576) { Stop-Smoke 'debugger_attach_output_too_large' }
            $ready = $false
            if ($size -gt 0) {
                try { $ready = [Fileway.PlayerSmoke.DebuggerEvidence]::HasReadyMarker($log) }
                catch {
                    $errorObject = $_.Exception
                    while ($errorObject.InnerException) { $errorObject = $errorObject.InnerException }
                    # Log creation may briefly deny sharing. Retry only these
                    # exact Win32 conditions under the original attach deadline.
                    if ($errorObject.HResult -notin @(-2147024864, -2147024863)) { throw }
                }
            }
            if ($ready) {
                $script:debuggerAttachPhase = 5
                $script:process.Refresh()
                if ($script:process.HasExited -or $script:process.StartTime.ToUniversalTime().Ticks -ne $script:appStartTicks -or
                    -not [string]::Equals($script:process.MainModule.FileName, [IO.Path]::GetFullPath($AppPath), [StringComparison]::OrdinalIgnoreCase)) {
                    Stop-Smoke 'debugger_app_identity_changed'
                }
                $script:shutdownDebuggerAttached = $true
                Record-Observation 'shutdown-debugger' @{ tool = 'microsoft-sdk-cdb-x64'; attached = 1 }
                return
            }
        }
        Start-Sleep -Milliseconds 100
    }
    Stop-Smoke 'debugger_attach_timeout'
}

function Stop-ShutdownDebugger {
    if ($script:shutdownDebugger) {
        try {
            if (-not $script:shutdownDebugger.WaitForExit(5000)) { $script:shutdownDebugger.Kill($true); $null = $script:shutdownDebugger.WaitForExit(5000) }
        } catch { }
        try { $script:shutdownDebugger.Dispose() } catch { }
        $script:shutdownDebugger = $null
    }
}

function Record-SafeCandidateRegion([string] $Dump, [string] $StackLog, [string] $Symbols, [Diagnostics.Stopwatch] $Budget) {
    # Only the already verified, outside-module candidate can reach this function.
    # @rdx is evaluated in the same dump exception context. Query only its
    # basic protection metadata, never enumerate/search memory pages.
    $remaining = 120000 - $Budget.ElapsedMilliseconds
    if ($remaining -le 0) { Record-Observation 'shutdown-cfg-region-result' @{ status = 3 }; return }
    $log = Join-Path $script:privateRoot 'shutdown-region.log'
    $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.WorkingDirectory = $script:privateRoot
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    foreach ($argument in @('-z', $Dump, '-sins', '-noshell', '-y', "srv*$Symbols*https://msdl.microsoft.com/download/symbols",
        '-logo', $log, '-c', '.echo FILEWAY_CFG_CONTEXT_BEGIN; .ecxr; .echo FILEWAY_CFG_CONTEXT_END; .exr -1; kn 0n24; .echo FILEWAY_CFG_MODULES_BEGIN; lm; .echo FILEWAY_CFG_MODULES_END; .echo FILEWAY_CFG_HELPER_BEGIN; u ntdll!RtlpHandleInvalidUserCallTarget L0n24; .echo FILEWAY_CFG_HELPER_END; .echo FILEWAY_CFG_TAIL_BEGIN; ub ntdll!RtlpHandleInvalidUserCallTarget+0x5d L0n4; .echo FILEWAY_CFG_TAIL_END; .echo FILEWAY_CFG_REGION_BEGIN; !vprot @rdx; .echo FILEWAY_CFG_REGION_END; q')) { $start.ArgumentList.Add($argument) }
    $regionProcess = $null
    try {
        $regionProcess = [Diagnostics.Process]::Start($start)
        $stdout = $regionProcess.StandardOutput.ReadToEndAsync(); $stderr = $regionProcess.StandardError.ReadToEndAsync()
        $remaining = [Math]::Min(30000, [Math]::Max(0, 120000 - $Budget.ElapsedMilliseconds))
        if (-not $regionProcess.WaitForExit([int]$remaining)) {
            $regionProcess.Kill($true); $null = $regionProcess.WaitForExit(5000)
            $phase = 0
            try { $phase = [Fileway.PlayerSmoke.DebuggerEvidence]::RegionProgress($log) } catch { }
            Record-Observation 'shutdown-cfg-region-result' @{ status = 3; phase = [int]$phase }; return
        }
        if ($regionProcess.ExitCode -ne 0) { Record-Observation 'shutdown-cfg-region-result' @{ status = 2; reason = 1 }; return }
        $region = [Fileway.PlayerSmoke.DebuggerEvidence]::ReadCandidateRegion($StackLog, $log)
        Record-Observation 'shutdown-cfg-region' @{ state = [uint32]$region.State; type = [uint32]$region.Type; protection = [uint32]$region.Protection }
        if ($region.State -eq 65536) {
            try {
                $snapshot = Join-Path $script:privateRoot 'shutdown-debugger.log'
                $mapped = [Fileway.PlayerSmoke.DebuggerEvidence]::ReadPreCloseMapping($StackLog, $log, $snapshot)
                Record-Observation 'shutdown-cfg-pre-close-module' @{ mapping = [int]$mapped.Mapping; module = [string]$mapped.Module; offset = [uint64]$mapped.Offset }
            } catch {
                $snapshotError = $_.Exception
                while ($snapshotError.InnerException) { $snapshotError = $snapshotError.InnerException }
                $snapshotReason = 0
                if ($snapshotError.Data.Contains('preCloseReason') -and $snapshotError.Data['preCloseReason'] -is [int] -and
                    $snapshotError.Data['preCloseReason'] -ge 1 -and $snapshotError.Data['preCloseReason'] -le 9) { $snapshotReason = $snapshotError.Data['preCloseReason'] }
                Record-Observation 'shutdown-cfg-pre-close-module-result' @{ status = 2; reason = [int]$snapshotReason }
            }
        }
    } catch {
        $regionError = $_.Exception
        while ($regionError.InnerException) { $regionError = $regionError.InnerException }
        $reason = 0
        if ($regionError.Data.Contains('regionReason') -and $regionError.Data['regionReason'] -is [int] -and
            $regionError.Data['regionReason'] -ge 2 -and $regionError.Data['regionReason'] -le 7) { $reason = $regionError.Data['regionReason'] }
        Record-Observation 'shutdown-cfg-region-result' @{ status = 2; reason = [int]$reason }
    }
    finally { if ($null -ne $regionProcess) { $regionProcess.Dispose() } }
}

function Record-SafeSavedArguments([string] $Dump, [string] $StackLog, [string] $CallerLog, [string] $Symbols, [Diagnostics.Stopwatch] $Budget) {
    $tupleProcess = $null
    try {
        $query = [Fileway.PlayerSmoke.DebuggerEvidence]::SavedArgumentsQuery($StackLog, $CallerLog)
        if ($null -eq $query) { Record-Observation 'shutdown-cfg-saved-arguments' @{ status = 0; targetMatches = 0; windowRole = 0; messageKind = 0 }; return }
        $remaining = [Math]::Min(30000, [Math]::Max(0, 120000 - $Budget.ElapsedMilliseconds))
        if ($remaining -le 0) { Record-Observation 'shutdown-cfg-saved-arguments-result' @{ status = 3 }; return }
        $callerQuery = [Fileway.PlayerSmoke.DebuggerEvidence]::CallerQuery($StackLog)
        $commands = '.echo FILEWAY_CFG_CONTEXT_BEGIN; .ecxr; .echo FILEWAY_CFG_CONTEXT_END; .exr -1; kn 0n24; .echo FILEWAY_CFG_MODULES_BEGIN; lm; .echo FILEWAY_CFG_MODULES_END; .echo FILEWAY_CFG_HELPER_BEGIN; u ntdll!RtlpHandleInvalidUserCallTarget L0n24; .echo FILEWAY_CFG_HELPER_END; .echo FILEWAY_CFG_TAIL_BEGIN; ub ntdll!RtlpHandleInvalidUserCallTarget+0x5d L0n4; .echo FILEWAY_CFG_TAIL_END; ' + $callerQuery + '; ' + $query + '; q'
        $log = Join-Path $script:privateRoot 'shutdown-saved-arguments.log'
        $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
        $start.UseShellExecute = $false; $start.CreateNoWindow = $true; $start.WorkingDirectory = $script:privateRoot
        $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
        foreach ($argument in @('-z', $Dump, '-sins', '-noshell', '-y', "srv*$Symbols*https://msdl.microsoft.com/download/symbols", '-logo', $log, '-c', $commands)) { $start.ArgumentList.Add($argument) }
        $tupleProcess = [Diagnostics.Process]::Start($start)
        $stdout = $tupleProcess.StandardOutput.ReadToEndAsync(); $stderr = $tupleProcess.StandardError.ReadToEndAsync()
        if (-not $tupleProcess.WaitForExit([int]$remaining)) {
            $tupleProcess.Kill($true); $null = $tupleProcess.WaitForExit(5000)
            Record-Observation 'shutdown-cfg-saved-arguments-result' @{ status = 3 }; return
        }
        if ($tupleProcess.ExitCode -ne 0) { Record-Observation 'shutdown-cfg-saved-arguments-result' @{ status = 2 }; return }
        $tuple = [Fileway.PlayerSmoke.DebuggerEvidence]::ReadSavedArguments($StackLog, $CallerLog, $log,
            $script:shutdownWindows.main.ToInt64(), $script:shutdownWindows.player.ToInt64(), $script:shutdownWindows.hud.ToInt64())
        Record-Observation 'shutdown-cfg-saved-arguments' @{ status = [int]$tuple.Status; targetMatches = [int]$tuple.TargetMatches; windowRole = [int]$tuple.WindowRole; messageKind = [int]$tuple.MessageKind }
    } catch { Record-Observation 'shutdown-cfg-saved-arguments-result' @{ status = 2 } }
    finally { if ($null -ne $tupleProcess) { $tupleProcess.Dispose() } }
}

function Record-SafeCallerEvidence([string] $Dump, [string] $StackLog, [string] $Symbols, [Diagnostics.Stopwatch] $Budget) {
    try {
        $query = [Fileway.PlayerSmoke.DebuggerEvidence]::CallerQuery($StackLog)
        if ($null -eq $query) { Record-Observation 'shutdown-cfg-caller' @{ status = 0; instructionCount = 0; passesRax = 0; helperSavesRcx = 0 }; return }
        $remaining = [Math]::Min(30000, [Math]::Max(0, 120000 - $Budget.ElapsedMilliseconds))
        if ($remaining -le 0) { Record-Observation 'shutdown-cfg-caller-result' @{ status = 3 }; return }
        $log = Join-Path $script:privateRoot 'shutdown-caller.log'
        $commands = '.echo FILEWAY_CFG_CONTEXT_BEGIN; .ecxr; .echo FILEWAY_CFG_CONTEXT_END; .exr -1; kn 0n24; .echo FILEWAY_CFG_MODULES_BEGIN; lm; .echo FILEWAY_CFG_MODULES_END; .echo FILEWAY_CFG_HELPER_BEGIN; u ntdll!RtlpHandleInvalidUserCallTarget L0n24; .echo FILEWAY_CFG_HELPER_END; .echo FILEWAY_CFG_TAIL_BEGIN; ub ntdll!RtlpHandleInvalidUserCallTarget+0x5d L0n4; .echo FILEWAY_CFG_TAIL_END; ' + $query + '; q'
        $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
        $start.UseShellExecute = $false; $start.CreateNoWindow = $true
        $start.WorkingDirectory = $script:privateRoot
        $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
        foreach ($argument in @('-z', $Dump, '-sins', '-noshell', '-y', "srv*$Symbols*https://msdl.microsoft.com/download/symbols", '-logo', $log, '-c', $commands)) { $start.ArgumentList.Add($argument) }
        $callerProcess = $null
        try {
            $callerProcess = [Diagnostics.Process]::Start($start)
            $stdout = $callerProcess.StandardOutput.ReadToEndAsync(); $stderr = $callerProcess.StandardError.ReadToEndAsync()
            if (-not $callerProcess.WaitForExit([int]$remaining)) {
                $callerProcess.Kill($true); $null = $callerProcess.WaitForExit(5000)
                Record-Observation 'shutdown-cfg-caller-result' @{ status = 3 }; return
            }
            if ($callerProcess.ExitCode -ne 0) { Record-Observation 'shutdown-cfg-caller-result' @{ status = 2 }; return }
            $caller = [Fileway.PlayerSmoke.DebuggerEvidence]::ReadCaller($StackLog, $log)
            Record-Observation 'shutdown-cfg-caller' @{ status = [int]$caller.Status; instructionCount = [int]$caller.Instructions.Length; passesRax = [int]$caller.PassesRax; helperSavesRcx = [int]$caller.HelperSavesRcx }
            foreach ($instruction in $caller.Instructions) {
                Record-Observation 'shutdown-cfg-caller-instruction' @{
                    index = [int]$instruction.Index; offset = [uint64]$instruction.Offset; opcode = [string]$instruction.Opcode; decoded = [int]$instruction.Decoded
                    firstKind = [int]$instruction.FirstKind; firstRegister = [string]$instruction.FirstRegister; firstDisplacement = [int]$instruction.FirstDisplacement
                    secondKind = [int]$instruction.SecondKind; secondRegister = [string]$instruction.SecondRegister; secondDisplacement = [int]$instruction.SecondDisplacement
                    targetSymbol = [string]$instruction.TargetSymbol; targetOffset = [uint64]$instruction.TargetOffset
                }
            }
            Record-SafeSavedArguments $Dump $StackLog $log $Symbols $Budget
        } finally { if ($null -ne $callerProcess) { $callerProcess.Dispose() } }
    } catch { Record-Observation 'shutdown-cfg-caller-result' @{ status = 2 } }
}

function Record-SafeDispatchEvidence([string] $Dump, [string] $StackLog, [string] $Symbols, [Diagnostics.Stopwatch] $Budget) {
    $dispatchProcess = $null
    try {
        $query = [Fileway.PlayerSmoke.DebuggerEvidence]::DispatchQuery($StackLog)
        if ($null -eq $query) { Record-Observation 'shutdown-dispatch-result' @{ status = 0 }; return }
        $callerQuery = [Fileway.PlayerSmoke.DebuggerEvidence]::CallerQuery($StackLog)
        $callerLog = Join-Path $script:privateRoot 'shutdown-caller.log'
        $savedQuery = [Fileway.PlayerSmoke.DebuggerEvidence]::SavedArgumentsQuery($StackLog, $callerLog)
        if ($null -eq $savedQuery) { Record-Observation 'shutdown-dispatch-result' @{ status = 0 }; return }
        $remaining = [Math]::Min(30000, [Math]::Max(0, 120000 - $Budget.ElapsedMilliseconds))
        if ($remaining -le 0) { Record-Observation 'shutdown-dispatch-result' @{ status = 3 }; return }
        $commands = '.echo FILEWAY_CFG_CONTEXT_BEGIN; .ecxr; .echo FILEWAY_CFG_CONTEXT_END; .exr -1; kn 0n24; .echo FILEWAY_CFG_MODULES_BEGIN; lm; .echo FILEWAY_CFG_MODULES_END; .echo FILEWAY_CFG_HELPER_BEGIN; u ntdll!RtlpHandleInvalidUserCallTarget L0n24; .echo FILEWAY_CFG_HELPER_END; .echo FILEWAY_CFG_TAIL_BEGIN; ub ntdll!RtlpHandleInvalidUserCallTarget+0x5d L0n4; .echo FILEWAY_CFG_TAIL_END; ' + $callerQuery + '; ' + $savedQuery + '; ' + $query + '; q'
        $log = Join-Path $script:privateRoot 'shutdown-dispatch.log'
        $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
        $start.UseShellExecute = $false; $start.CreateNoWindow = $true; $start.WorkingDirectory = $script:privateRoot
        $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
        foreach ($argument in @('-z', $Dump, '-sins', '-noshell', '-y', "srv*$Symbols*https://msdl.microsoft.com/download/symbols", '-logo', $log, '-c', $commands)) { $start.ArgumentList.Add($argument) }
        $dispatchProcess = [Diagnostics.Process]::Start($start)
        $stdout = $dispatchProcess.StandardOutput.ReadToEndAsync(); $stderr = $dispatchProcess.StandardError.ReadToEndAsync()
        if (-not $dispatchProcess.WaitForExit([int]$remaining)) {
            $dispatchProcess.Kill($true); $null = $dispatchProcess.WaitForExit(5000)
            Record-Observation 'shutdown-dispatch-result' @{ status = 3 }; return
        }
        if ($dispatchProcess.ExitCode -ne 0) { Record-Observation 'shutdown-dispatch-result' @{ status = 2 }; return }
        $evidence = [Fileway.PlayerSmoke.DebuggerEvidence]::ReadDispatch($StackLog, $log)
        foreach ($module in $evidence.Modules) {
            Record-Observation 'shutdown-dispatch-module' @{ moduleId = [int]$module.ModuleId; status = [int]$module.Status; pdbLoaded = [int]$module.PdbLoaded;
                rsdsGuid = [string]$module.GuidHex; rsdsAge = [uint32]$module.Age; imageSize = [uint32]$module.ImageSize; imageStamp = [uint32]$module.ImageStamp }
        }
        Record-Observation 'shutdown-dispatch-input-candidate' @{ matches = [int]$evidence.InputCandidateMatches }
        foreach ($frame in $evidence.Frames) {
            Record-Observation 'shutdown-dispatch-frame' @{ frameIndex = [int]$frame.FrameIndex; status = [int]$frame.Status; symbolId = [int]$frame.SymbolId;
                probeRva = [uint32]$frame.ProbeRva; functionBeginRva = [uint32]$frame.FunctionBeginRva; functionEndRva = [uint32]$frame.FunctionEndRva; returnPointMatched = [int]$frame.ReturnPointMatched }
            foreach ($instruction in $frame.Instructions) {
                Record-Observation 'shutdown-dispatch-instruction' @{ frameIndex = [int]$frame.FrameIndex; index = [int]$instruction.Index; rva = [uint32]$instruction.Offset;
                    opcode = [string]$instruction.Opcode; decoded = [int]$instruction.Decoded; firstKind = [int]$instruction.FirstKind; firstRegister = [string]$instruction.FirstRegister;
                    firstDisplacement = [int]$instruction.FirstDisplacement; secondKind = [int]$instruction.SecondKind; secondRegister = [string]$instruction.SecondRegister;
                    secondDisplacement = [int]$instruction.SecondDisplacement; targetSymbolId = [Fileway.PlayerSmoke.DebuggerEvidence]::DispatchSymbolId($instruction.TargetSymbol); targetRva = [uint32]$instruction.TargetOffset }
            }
        }
    } catch { Record-Observation 'shutdown-dispatch-result' @{ status = 2 } }
    finally { if ($null -ne $dispatchProcess) { $dispatchProcess.Dispose() } }
}

function Record-SafeDebuggerEvidence {
    if (-not $script:shutdownDebuggerAttached) { return }
    Stop-ShutdownDebugger
    $dump = Join-Path $script:privateRoot 'shutdown.dmp'
    if (-not [IO.File]::Exists($dump)) { Record-Observation 'shutdown-debugger-result' @{ code = 'dump_missing' }; return }
    if ((Get-Item -LiteralPath $dump).Length -gt 67108864) { Record-Observation 'shutdown-debugger-result' @{ code = 'dump_too_large' }; return }
    $log = Join-Path $script:privateRoot 'shutdown-stack.log'
    $symbols = Join-Path $script:privateRoot 'symbols'
    $start = [Diagnostics.ProcessStartInfo]::new($script:cdbPath)
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.WorkingDirectory = $script:privateRoot
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    foreach ($argument in @('-z', $dump, '-sins', '-noshell', '-y', "srv*$symbols*https://msdl.microsoft.com/download/symbols",
        '-logo', $log, '-c', '.echo FILEWAY_CFG_CONTEXT_BEGIN; .ecxr; .echo FILEWAY_CFG_CONTEXT_END; .exr -1; kn 0n24; .echo FILEWAY_CFG_MODULES_BEGIN; lm; .echo FILEWAY_CFG_MODULES_END; .echo FILEWAY_CFG_HELPER_BEGIN; u ntdll!RtlpHandleInvalidUserCallTarget L0n24; .echo FILEWAY_CFG_HELPER_END; .echo FILEWAY_CFG_TAIL_BEGIN; ub ntdll!RtlpHandleInvalidUserCallTarget+0x5d L0n4; .echo FILEWAY_CFG_TAIL_END; q')) { $start.ArgumentList.Add($argument) }
    $analysisBudget = [Diagnostics.Stopwatch]::StartNew()
    $analysis = [Diagnostics.Process]::Start($start)
    try {
        $stdout = $analysis.StandardOutput.ReadToEndAsync(); $stderr = $analysis.StandardError.ReadToEndAsync()
        if (-not $analysis.WaitForExit(120000)) {
            $analysis.Kill($true); $null = $analysis.WaitForExit(5000)
            Record-Observation 'shutdown-debugger-result' @{ code = 'analysis_timeout' }; return
        }
        if ($analysis.ExitCode -ne 0) { Record-Observation 'shutdown-debugger-result' @{ code = 'analysis_failed' }; return }
        $fault = [Fileway.PlayerSmoke.DebuggerEvidence]::Read($log)
        Record-Observation 'shutdown-native-exception' @{ exceptionCode = [uint32]$fault.ExceptionCode; fastFailSubcode = [int]$fault.FastFailSubcode; parameterCount = [int]$fault.ParameterCount }
        foreach ($parameter in $fault.Parameters) {
            Record-Observation 'shutdown-native-parameter' @{ index = [int]$parameter.Index; mapping = [int]$parameter.Mapping; module = [string]$parameter.Module; offset = [uint64]$parameter.Offset }
        }
        foreach ($frame in $fault.Frames) {
            Record-Observation 'shutdown-native-frame' @{
                index = [int]$frame.Index; module = [string]$frame.Module; symbol = [string]$frame.Symbol
                offset = [uint64]$frame.Offset; offsetKind = [int]$frame.OffsetKind
            }
        }
        Record-Observation 'shutdown-cfg-helper' @{ status = [int]$fault.HelperStatus; instructionCount = [int]$fault.Instructions.Length }
        Record-Observation 'shutdown-cfg-tail' @{ status = [int]$fault.TailStatus; instructionCount = [int]$fault.TailInstructions.Length }
        foreach ($part in @(@{ name = 'shutdown-cfg-instruction'; rows = $fault.Instructions }, @{ name = 'shutdown-cfg-tail-instruction'; rows = $fault.TailInstructions })) {
          foreach ($instruction in $part.rows) {
            Record-Observation $part.name @{
                index = [int]$instruction.Index; offset = [uint64]$instruction.Offset; opcode = [string]$instruction.Opcode; decoded = [int]$instruction.Decoded
                firstKind = [int]$instruction.FirstKind; firstRegister = [string]$instruction.FirstRegister; firstDisplacement = [int]$instruction.FirstDisplacement
                secondKind = [int]$instruction.SecondKind; secondRegister = [string]$instruction.SecondRegister; secondDisplacement = [int]$instruction.SecondDisplacement
                targetSymbol = [string]$instruction.TargetSymbol; targetOffset = [uint64]$instruction.TargetOffset
            }
          }
        }
        if ($null -ne $fault.HelperArgument) {
            Record-Observation 'shutdown-cfg-helper-argument' @{ classification = [int]$fault.HelperArgument.Classification; mapping = [int]$fault.HelperArgument.Mapping; module = [string]$fault.HelperArgument.Module; offset = [uint64]$fault.HelperArgument.Offset }
            if ($fault.HelperArgument.Classification -eq 6) { Record-SafeCandidateRegion $dump $log $symbols $analysisBudget }
        }
        Record-SafeCallerEvidence $dump $log $symbols $analysisBudget
        Record-SafeDispatchEvidence $dump $log $symbols $analysisBudget
    } catch { Record-Observation 'shutdown-debugger-result' @{ code = 'analysis_evidence_rejected' } }
    finally { $analysis.Dispose() }
}


function Record-SafeExitEvidence {
    # Only fixed-schema app diagnostics and matching-process numeric Windows
    # fault fields enter the existing allowlist. Never copy messages or paths.
    try { $null = Copy-SafeDiagnostics } catch { }
    try {
        # Reconstruct a numeric-only payload after the entire file validates.
        # A reached stage (including one after a catch) does not prove success.
        foreach ($record in [Fileway.PlayerSmoke.ShutdownEvidence]::Read($script:privateRoot)) {
            Record-Observation 'shutdown-stage' @{
                schemaVersion = [int]$record.SchemaVersion
                stage = [int]$record.Stage
                uiThread = [int]$record.UiThread
            }
        }
    } catch { }
    try {
        $path = Join-Path $script:privateRoot 'diagnostics\startup.log'
        if ([IO.File]::Exists($path) -and (Get-Item -LiteralPath $path).Length -le 32768) {
            $failures = @(Get-Content -Raw -LiteralPath $path | ConvertFrom-Json -AsHashtable)
            foreach ($failure in $failures | Select-Object -First 4) {
                $type = [string]$failure.type
                if ($type.Length -gt 200 -or $type -notmatch '^(Fileway|System|Microsoft)\.[A-Za-z0-9_.+`<>]+$') { continue }
                $methods = @($failure.methods | Where-Object {
                    $_ -is [string] -and $_.Length -le 250 -and $_ -match '^(Fileway|System|Microsoft)\.[A-Za-z0-9_.+`<>]+$'
                } | Select-Object -First 32)
                Record-Observation 'managed-failure' @{ type = $type; hresult = [int]$failure.HResult; methods = $methods }
            }
        }
    } catch { }
    # Windows may publish its fault event shortly after the process has exited.
    # Retry only this read, for at most 20 bounded queries / five seconds; never
    # alter WER settings, retain raw XML, or change the failed exit result.
    $faultWait = [Diagnostics.Stopwatch]::StartNew()
    for ($attempt = 0; $attempt -lt 20 -and $faultWait.ElapsedMilliseconds -lt 5000; $attempt++) {
        $events = @()
        try { $events = @(Get-WinEvent -FilterHashtable @{ LogName = 'Application'; Id = 1000; StartTime = $script:process.StartTime } -MaxEvents 16 -ErrorAction Stop) } catch { }
        $matchedFault = $false
        foreach ($event in $events) {
            try {
                $xml = [xml]$event.ToXml()
                $fields = @{}
                foreach ($datum in $xml.Event.EventData.Data) { $fields[[string]$datum.Name] = [string]$datum.'#text' }
                $processText = [string]$fields.ProcessId
                $observedId = if ($processText.StartsWith('0x', [StringComparison]::OrdinalIgnoreCase)) { [Convert]::ToInt64($processText.Substring(2), 16) } else { [long]$processText }
                if ($observedId -ne $script:process.Id -or $fields.AppName -ne [IO.Path]::GetFileName($AppPath)) { continue }
                $module = [string]$fields.ModuleName
                if ($module.Length -gt 100 -or $module -notmatch '^[A-Za-z0-9_.-]+$') { $module = 'redacted' }
                Record-Observation 'windows-application-fault' @{
                    eventId = 1000; module = $module
                    exceptionCode = [Convert]::ToUInt32(([string]$fields.ExceptionCode -replace '^0x', ''), 16)
                    faultOffset = [Convert]::ToUInt64(([string]$fields.FaultingOffset -replace '^0x', ''), 16)
                }
                $matchedFault = $true
            } catch { }
        }
        if ($matchedFault) { break }
        if ($attempt -lt 19 -and $faultWait.ElapsedMilliseconds -lt 4750) { Start-Sleep -Milliseconds 250 }
    }
    try { Record-SafeDebuggerEvidence } catch { Record-Observation 'shutdown-debugger-result' @{ code = 'capture_failed' } }
}

$exitCode = 1
try {
    $candidateRoot = Assert-ExternalPath $OutputRoot
    $reusePreflight = $false
    if (Test-Path -LiteralPath $candidateRoot) {
        if (-not (Test-Path -LiteralPath $candidateRoot -PathType Container)) { Stop-Smoke 'output_directory_must_be_new_or_empty' }
        $existing = @(Get-ChildItem -Force -Recurse -LiteralPath $candidateRoot)
        if ($existing.Count -ne 0) {
            if ($PreflightOnly) { Stop-Smoke 'output_directory_must_be_new_or_empty' }
            $previousPath = Join-Path $candidateRoot 'report.json'
            $previous = if (Test-Path -LiteralPath $previousPath -PathType Leaf) { Get-Content -Raw -LiteralPath $previousPath | ConvertFrom-Json -AsHashtable } else { @{} }
            $priorNames = @('report.json', 'events.jsonl', 'screenshots', 'screenshots\preflight.png')
            if ($previous.scope -ne 'preflight' -or $previous.status -ne 'environment-ready') { Stop-Smoke 'output_is_not_completed_preflight' }
            foreach ($item in $existing) {
                $relative = [System.IO.Path]::GetRelativePath($candidateRoot, $item.FullName)
                if ($relative -notin $priorNames -or ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) { Stop-Smoke 'output_contains_unexpected_artifact' }
            }
            $reusePreflight = $true
        }
    } else { $null = New-Item -ItemType Directory -Path $candidateRoot }
    $script:root = $candidateRoot
    $null = New-Item -ItemType Directory -Path (Join-Path $script:root 'screenshots') -Force
    $scope = if ($PreflightOnly) { 'preflight' } elseif ($ShutdownScenario -eq 'Full') { 'native-smoke' } else { 'shutdown-diagnostic' }
    Write-Json 'report.json' ([ordered]@{ schemaVersion = 1; scope = $scope; status = 'running'; nativePlaybackVerified = $false; checks = $script:checks })
    if (-not $IsWindows) { Stop-Smoke 'windows_required' -EnvironmentBlocked }
    if ($CaptureShutdownStack) { Assert-SdkDebugger }
    if (-not [System.IO.Path]::IsPathFullyQualified($WinAppPath) -or -not [System.IO.File]::Exists($WinAppPath)) { Stop-Smoke 'pinned_winapp_missing' -EnvironmentBlocked }
    $env:WINAPP_CLI_TELEMETRY_OPTOUT = '1'
    $env:WINAPP_UI_WORKFLOW_ID = [Guid]::NewGuid().ToString('N')
    Add-Type -TypeDefinition $nativeSource
    $script:stage = 'preflight'
    $blocker = [Fileway.PlayerSmoke.Native]::DesktopBlocker()
    if ($blocker) { Stop-Smoke $blocker -EnvironmentBlocked }
    $version = Invoke-WinApp @('--version') -PlainText
    if ($version -notmatch '(?<!\d)0\.7\.1(?!\d)') { Stop-Smoke 'winapp_version_mismatch' -EnvironmentBlocked }
    $script:probe = [Fileway.PlayerSmoke.Probe]::new()
    $probeWindow = $script:probe.Window
    $tree = Invoke-WinApp @('ui', 'inspect', '-w', $probeWindow.ToInt64().ToString(), '--depth', '1', '--json')
    if (-not $tree.Contains('windows') -or @($tree.windows | Where-Object { $_.hwnd -eq $probeWindow.ToInt64() -and $_.elementCount -gt 0 }).Count -ne 1) { Stop-Smoke 'preflight_uia_unavailable' -EnvironmentBlocked }
    $script:checks.uia = $true
    $null = [Fileway.PlayerSmoke.Native]::Capture($probeWindow)
    $probeImage = if ($reusePreflight) { 'preflight-smoke.png' } else { 'preflight.png' }
    $null = Invoke-WinApp @('ui', 'screenshot', '-w', $probeWindow.ToInt64().ToString(), '--capture-screen', '--output', (Artifact-Path $probeImage), '--json')
    Add-Type -AssemblyName System.Drawing.Common
    $bitmap = [System.Drawing.Bitmap]::new((Artifact-Path $probeImage))
    try {
        if ($bitmap.Width -ne 144 -or $bitmap.Height -ne 96) { Stop-Smoke 'preflight_capture_bounds_mismatch' -EnvironmentBlocked }
        $colors = @(@(240,48,48), @(48,232,72), @(56,80,240))
        for ($index = 0; $index -lt 3; $index++) {
            $pixel = $bitmap.GetPixel(24 + $index * 48, 48)
            if ([Math]::Abs($pixel.R - $colors[$index][0]) -gt 16 -or [Math]::Abs($pixel.G - $colors[$index][1]) -gt 16 -or [Math]::Abs($pixel.B - $colors[$index][2]) -gt 16) { Stop-Smoke 'preflight_capture_pixels_mismatch' -EnvironmentBlocked }
        }
    } finally { $bitmap.Dispose() }
    $script:checks.interactiveDesktop = $true
    $script:checks.capture = $true
    $script:probe.Dispose(); $script:probe = $null
    Write-Json 'report.json' ([ordered]@{ schemaVersion = 1; scope = $scope; status = $(if ($PreflightOnly) { 'environment-ready' } else { 'running' }); code = 'preflight_ok'; checks = $script:checks; nativePlaybackVerified = $false })
    if ($PreflightOnly) { $exitCode = 0 }
    else {

    $script:stage = 'launch'
    if (-not $AppPath -or -not [System.IO.Path]::IsPathFullyQualified($AppPath) -or -not [System.IO.File]::Exists($AppPath)) { Stop-Smoke 'built_app_missing' }
    if (-not $MediaPath) { Stop-Smoke 'synthetic_media_path_required' }
    $fixture = Validate-Fixture $MediaPath
    $script:privateRoot = Assert-ExternalPath ([System.IO.Path]::Combine([System.IO.Path]::GetTempPath(), 'FilewayPlayerSmoke-' + [Guid]::NewGuid().ToString('N')))
    $null = New-Item -ItemType Directory -Path $script:privateRoot
    $start = [System.Diagnostics.ProcessStartInfo]::new($AppPath)
    $start.UseShellExecute = $false
    $start.WorkingDirectory = [System.IO.Path]::GetDirectoryName($AppPath)
    $start.ArgumentList.Add($fixture.path)
    $start.Environment['FILEWAY_WINDOWS_DATA_ROOT'] = $script:privateRoot
    $start.Environment['FILEWAY_PLAYER_RESPONSIVENESS_DIAGNOSTICS'] = '1'
    $script:process = [System.Diagnostics.Process]::Start($start)
    $script:appStartTicks = $script:process.StartTime.ToUniversalTime().Ticks
    $player = Wait-Condition { $window = Get-Surface 'player'; if ($window -ne [IntPtr]::Zero) { $window } } 'native_player_not_created' 30000
    $hostIds = @([Fileway.PlayerSmoke.Native]::ChildHosts($script:process.Id))
    if ($hostIds.Count -ne 1) { Stop-Smoke 'owned_host_not_uniquely_observed' }
    $ownedHost = [System.Diagnostics.Process]::GetProcessById($hostIds[0])
    $null = $ownedHost.Handle
    $expectedHost = Join-Path ([System.IO.Path]::GetDirectoryName($AppPath)) 'fileway-host.exe'
    if (-not [System.IO.Path]::GetFullPath($ownedHost.MainModule.FileName).Equals([System.IO.Path]::GetFullPath($expectedHost), [StringComparison]::OrdinalIgnoreCase) -or
        $ownedHost.StartTime -lt $script:process.StartTime) { $ownedHost.Dispose(); Stop-Smoke 'owned_host_identity_mismatch' }
    $script:hosts.Add($ownedHost)
    Complete-Step 'launch'

    $script:stage = 'moving-frame'
    # Bring the test player to the foreground through a documented, HWND-scoped
    # key action, then prove two independently decoded frames advance.
    Show-Hud $player
    $first = Save-Frame $player $fixture.frameCount 'moving-1.png'
    Start-Sleep -Milliseconds 1100
    $second = Save-Frame $player $fixture.frameCount 'moving-2.png'
    if ($second -le $first) { Stop-Smoke 'video_frame_did_not_advance' }
    $script:checks.actualVideoPixels = $true
    Complete-Step 'moving-frame' @{ firstFrame = $first; secondFrame = $second }

    if ($ShutdownScenario -ne 'MinimalPlayback') {
    $script:stage = 'settings'
    for ($iteration = 1; $iteration -le 3; $iteration++) {
        Show-Hud $player
        $hud = Get-Surface 'hud'
        # Narrow windows intentionally move speed into More; follow the real
        # adaptive UI rather than requiring an invisible toolbar button.
        if (Find-Control $hud '^播放速度(?: |$)' -Optional) {
            Invoke-Control $hud '^播放速度(?: |$)'
        } else {
            Invoke-Control $hud '^更多播放选项$'
            $menu = Wait-Condition { $window = Get-Surface 'settings'; if ($window -ne [IntPtr]::Zero) { $window } } 'more_menu_not_opened'
            Invoke-Control $menu '^播放速度 · ' 'MenuItem'
            $null = Wait-Condition { -not [Fileway.PlayerSmoke.Native]::IsWindow($menu) } 'more_menu_not_closed'
        }
        $settings = Wait-Condition { $window = Get-Surface 'settings'; if ($window -ne [IntPtr]::Zero) { $window } } 'settings_window_not_opened'
        $null = $script:seenSettingsWindows.Add($settings)
        $null = Wait-Control $settings '^播放速度$' 'Slider'
        if ([Fileway.PlayerSmoke.Native]::GetForegroundWindow() -ne $settings) { Stop-Smoke 'settings_not_foreground' }
        # Nonactivating screen-DC capture preserves the live settings foreground
        # and its actual layering over video. Never screenshot/foreground player
        # through winapp while this light-dismiss surface is open.
        $image = [Fileway.PlayerSmoke.Native]::Capture($player)
        if (-not [Fileway.PlayerSmoke.Native]::IsWindow($settings) -or [Fileway.PlayerSmoke.Native]::GetForegroundWindow() -ne $settings) { Stop-Smoke 'settings_closed_during_capture' }
        $image.SavePng((Artifact-Path "settings-$iteration.png"))
        Send-Key $settings 'esc'
        # Speed and track panels may park their HWND while hidden; visible dismissal is the user-visible contract.
        $null = Wait-Condition { -not [Fileway.PlayerSmoke.Native]::IsWindowVisible($settings) -and (Get-Surface 'settings') -eq [IntPtr]::Zero } 'settings_window_not_dismissed'
        Complete-Step "settings-cycle-$iteration"
    }

    $script:stage = 'pause'
    Show-Hud $player
    $hud = Get-Surface 'hud'
    Invoke-Control $hud '^暂停播放$'
    $null = Wait-Control $hud '^开始播放$'
    Start-Sleep -Milliseconds 600
    $first = Save-Frame $player $fixture.frameCount 'paused-1.png'
    Start-Sleep -Milliseconds 1100
    $second = Save-Frame $player $fixture.frameCount 'paused-2.png'
    if ($second -ne $first) { Stop-Smoke 'paused_video_still_advancing' }
    Complete-Step 'pause' @{ firstFrame = $first; secondFrame = $second }

    $script:stage = 'resume'
    Invoke-Control $hud '^开始播放$'
    $null = Wait-Control $hud '^暂停播放$'
    $first = Save-Frame $player $fixture.frameCount 'resumed-1.png'
    Start-Sleep -Milliseconds 1100
    $second = Save-Frame $player $fixture.frameCount 'resumed-2.png'
    if ($second -le $first) { Stop-Smoke 'resumed_video_did_not_advance' }
    Complete-Step 'resume' @{ firstFrame = $first; secondFrame = $second }

    $script:stage = 'fullscreen'
    Show-Hud $player
    $hud = Get-Surface 'hud'
    if ([Fileway.PlayerSmoke.Native]::IsFullscreen($player)) { Stop-Smoke 'initial_fullscreen_state_unexpected' }
    Invoke-Control $hud '^全屏$'
    $null = Wait-Condition { [Fileway.PlayerSmoke.Native]::IsFullscreen($player) } 'fullscreen_bounds_not_reached'
    $null = Save-Frame $player $fixture.frameCount 'fullscreen.png'
    Show-Hud $player
    Invoke-Control (Get-Surface 'hud') '^退出全屏$'
    $null = Wait-Condition { -not [Fileway.PlayerSmoke.Native]::IsFullscreen($player) } 'windowed_bounds_not_restored'
    $null = Save-Frame $player $fixture.frameCount 'windowed.png'
    Complete-Step 'fullscreen-button-cycle'
    Send-Key $player 'f11'
    $null = Wait-Condition { [Fileway.PlayerSmoke.Native]::IsFullscreen($player) } 'f11_fullscreen_not_reached'
    Send-Key $player 'f11'
    $null = Wait-Condition { -not [Fileway.PlayerSmoke.Native]::IsFullscreen($player) } 'f11_windowed_not_restored'
    Complete-Step 'fullscreen-key-cycle'
    }

    if ($ShutdownScenario -ne 'MainWithOpenPlayer') {
    $script:stage = 'close'
    Show-Hud $player
    $hud = Get-Surface 'hud'
    Invoke-Control $hud '^关闭视频窗口$'
    $null = Wait-Condition { -not [Fileway.PlayerSmoke.Native]::IsWindow($player) -and -not [Fileway.PlayerSmoke.Native]::IsWindow($hud) -and (Get-Surface 'settings') -eq [IntPtr]::Zero } 'player_surfaces_not_closed' 15000
    # A parked shell may outlive each menu, but may not survive its owning player.
    $null = Wait-Condition { -not @($script:seenSettingsWindows | Where-Object { [Fileway.PlayerSmoke.Native]::IsWindow($_) -and [Fileway.PlayerSmoke.Native]::ProcessId($_) -eq $script:process.Id }).Count } 'parked_settings_window_not_released' 15000
    Complete-Step 'close'
    $null = Copy-SafeDiagnostics
    } else {
        $main = [Fileway.PlayerSmoke.Native]::MainApplicationWindow($script:process.Id)
        if ($main -eq [IntPtr]::Zero -or -not [Fileway.PlayerSmoke.Native]::IsWindow($player)) { Stop-Smoke 'diagnostic_main_or_player_missing' }
        Record-Observation 'shutdown-diagnostic-scenario' @{ scenario = 2; playerWindowOpen = 1 }
    }
    if ($ShutdownScenario -eq 'MinimalPlayback') { Record-Observation 'shutdown-diagnostic-scenario' @{ scenario = 1; playerWindowOpen = 0 } }
    $script:stage = 'application-shutdown'
    try { Start-ShutdownDebugger }
    catch {
        $attachError = $_.Exception
        while ($attachError.InnerException) { $attachError = $attachError.InnerException }
        Record-Observation 'shutdown-debugger-attach-error' @{ phase = [int]$script:debuggerAttachPhase; hresult = [int]$attachError.HResult }
        throw
    }
    $script:process.Refresh()
    if ($ShutdownScenario -eq 'MainWithOpenPlayer') {
        if ([Fileway.PlayerSmoke.Native]::MainApplicationWindow($script:process.Id) -ne $main -or
            [Fileway.PlayerSmoke.Native]::ProcessId($main) -ne [uint32]$script:process.Id -or
            -not [Fileway.PlayerSmoke.Native]::IsWindow($player)) { Stop-Smoke 'diagnostic_window_identity_changed' }
        if (-not [Fileway.PlayerSmoke.Native]::PostMessageW($main, 0x0010, [UIntPtr]::Zero, [IntPtr]::Zero)) { Stop-Smoke 'diagnostic_main_close_not_accepted' }
    } elseif (-not $script:process.CloseMainWindow()) { Stop-Smoke 'application_close_not_delivered' }
    if (-not $script:process.WaitForExit(15000)) { Stop-Smoke 'application_exit_timeout' }
    Record-Observation 'application-exit' @{ exitCode = $script:process.ExitCode }
    if ($script:process.ExitCode -ne 0) {
        Record-SafeExitEvidence
        Stop-Smoke 'application_exit_code_nonzero'
    }
    foreach ($ownedHost in $script:hosts) {
        if (-not $ownedHost.WaitForExit(15000)) { Stop-Smoke 'owned_host_exit_timeout' }
        Record-Observation 'owned-host-exit' @{ exitCode = $ownedHost.ExitCode }
        if ($ownedHost.ExitCode -ne 0) { Stop-Smoke 'owned_host_exit_code_nonzero' }
    }
    Complete-Step 'application-and-host-shutdown' @{ appExitCode = 0; ownedHostCount = $script:hosts.Count; hostExitCode = 0 }
    $hasDiagnostics = Copy-SafeDiagnostics
    if ($ShutdownScenario -eq 'Full') {
        Write-Json 'report.json' ([ordered]@{ schemaVersion = 1; scope = 'native-smoke'; status = 'passed'; code = 'smoke_ok'; checks = $script:checks; completedSteps = @($script:completed); elapsedMilliseconds = $script:clock.ElapsedMilliseconds; nativePlaybackVerified = $true; diagnosticReportPresent = $hasDiagnostics; shutdownDebuggerAttached = $script:shutdownDebuggerAttached; normalShutdownVerified = (-not $script:shutdownDebuggerAttached); latencyMeaning = 'CLI wall-clock and observed effects only; hardware performance is not inferred' })
    } else {
        Write-Json 'report.json' ([ordered]@{ schemaVersion = 1; scope = 'shutdown-diagnostic'; scenario = $ShutdownScenario; status = 'passed'; code = 'shutdown_diagnostic_ok'; fullJourneyVerified = $false; nativePlaybackVerified = $false; checks = $script:checks; completedSteps = @($script:completed); elapsedMilliseconds = $script:clock.ElapsedMilliseconds; diagnosticReportPresent = $hasDiagnostics; shutdownDebuggerAttached = $script:shutdownDebuggerAttached; normalShutdownVerified = (-not $script:shutdownDebuggerAttached) })
    }
    $exitCode = 0
    }
}
catch {
    $status = 'failed'; $code = 'unexpected_harness_error'
    $exception = $_.Exception
    while ($exception -and -not $exception.Data.Contains('smokeCode')) { $exception = $exception.InnerException }
    if ($exception) { $status = $exception.Data['smokeStatus']; $code = $exception.Data['smokeCode'] }
    elseif ($script:stage -eq 'preflight') { $status = 'environment-blocked'; $code = 'preflight_native_unavailable' }
    else {
        $captureCodes = @('noninteractive_session', 'input_desktop_unavailable', 'input_desktop_query_failed', 'locked_or_secure_desktop', 'foreground_outside_test_app', 'foreign_window_obscures_capture', 'screen_dc_unavailable', 'capture_surface_unavailable', 'screen_capture_failed', 'capture_bounds_invalid', 'process_snapshot_unavailable')
        $inner = $_.Exception
        while ($inner) {
            if ($inner.Message -in $captureCodes) { $status = 'environment-blocked'; $code = $inner.Message; break }
            $inner = $inner.InnerException
        }
    }
    if ($script:root -and (Test-Path -LiteralPath $script:root -PathType Container)) {
        Write-Json 'report.json' ([ordered]@{ schemaVersion = 1; scope = $(if ($PreflightOnly) { 'preflight' } elseif ($ShutdownScenario -eq 'Full') { 'native-smoke' } else { 'shutdown-diagnostic' }); scenario = $ShutdownScenario; fullJourneyVerified = $false; status = $status; code = $code; failedStage = $script:stage; checks = $script:checks; nativePlaybackVerified = $false; shutdownDebuggerAttached = $script:shutdownDebuggerAttached; normalShutdownVerified = $false; completedSteps = @($script:completed) })
    }
    Write-Host "Player smoke $status at $($script:stage): $code"
    $exitCode = if ($status -eq 'environment-blocked') { 2 } else { 1 }
}
finally {
    Stop-ShutdownDebugger
    if ($script:probe) { try { $script:probe.Dispose() } catch { } }
    if ($script:process) {
        try {
            if (-not $script:process.HasExited) {
                $script:process.Refresh()
                $null = $script:process.CloseMainWindow()
                if (-not $script:process.WaitForExit(5000)) { $script:process.Kill($true) }
            }
        } catch { }
        try { $script:process.Dispose() } catch { }
    }
    foreach ($ownedHost in $script:hosts) {
        try { if (-not $ownedHost.HasExited) { $ownedHost.Kill() } } catch { }
        try { $ownedHost.Dispose() } catch { }
    }
    if ($script:fixtureStream) { try { $script:fixtureStream.Dispose() } catch { } }
    # Private application state is intentionally separate from the upload root.
    # No database or startup log is copied; leave failed-run state for local review.
    $env:WINAPP_UI_WORKFLOW_ID = $script:oldWorkflow
    $env:WINAPP_CLI_TELEMETRY_OPTOUT = $script:oldTelemetry
}
exit $exitCode
