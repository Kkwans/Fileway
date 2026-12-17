# Local native player probe (non-input desktop)

This opt-in harness runs the production WinUI Screenbox controls and player window against real
libmpv with the repository's deterministic AVI and a generated SRT. It does not start Fileway's
normal entry point, Go Host/server, account/remote providers, persistence service, or Windows
system media transport controls. The harness never switches to its private desktop, and accepts
no remote input, arbitrary media or arbitrary executable. It verifies binary receipts and leaves
a new case directory for each run. No foreground desktop capture or input is used.

The Windows checkout must be a dedicated worktree on a local `native-player-probe` or
`local-player-probe` branch (a prefix/suffix separated by slash, underscore or hyphen is fine).
The product paths must be clean. The build wrapper temporarily overrides four sources and injects
one source into that worktree, and restores the original bytes in `finally`. Do not use a shared
worktree or run another build against it. No generated test output should be committed. Reuse
provisioned locked NuGet packages, Go compile-time dependencies with their receipts, and the
approved media runtime. Do not download them with this harness.

From `clients/windows` in that dedicated worktree, using PowerShell 7.2+ and Python 3.11+:

```powershell
# Replace these variables with existing external locations. $evidence is a fresh local directory.
python .\eng\New-PlayerSmokeFixture.py --output $avi
.\eng\local-player-probe\Build-LocalPlayerProbe.ps1 -WindowsSource $PWD.Path -ToolsRoot $tools `
    -EvidenceRoot $evidence -ProvisionedArtifacts $provisioned -OfflinePackages $offline `
    -MediaRuntime $nativeRuntime
python .\eng\local-player-probe\Run-LocalPlayerProbe.py --evidence-root $evidence --fixture $avi
```

The AVI must be the generator's default 180-second result, verified inside and outside the app.
A successful case has a zero exit code, `observations.json` with `Passed: true`, and exact
runtime/binary SHA-256 attribution in `run-receipt.json`. A failed case is not a successful report
even if the UI process exits gracefully. Reports include:

- Native local playback, enabled seek UIA RangeValue, and three independently engine-confirmed
  seek positions. Match diagnostic request IDs for dispatch, acceptance and observation.
- Eight programmatic moves/resizes with video/HUD/client geometry agreement at physical edges,
  plus activation of the original fullscreen control and restoration of the previous bounds.
- Cold/warm native settings open, replacement of speed and subtitle contents on a single owned
  HWND, Dismiss with no old content retained, and final teardown with no parked popup left.
- Local subtitle selection and acceptance of a subtitle-style command. This does not show text
  reaches video pixels. Also verifies HUD stays visible with an open menu, then hides and reveals.

For comparisons, use the same local AVI and pinned runtime, equal desktop size and DPI, and bounded
A/B/B/A process launches. Treat cold and reused settings separately. A short run has too few
samples for a percentile; use multiple repetitions for a distribution. State/visibility timing is
not end-to-end input latency; it includes polling and dispatcher scheduling. Decoder progress
and a Win32 visibility flag do not establish rendered frames, DWM layering, focus on a real
keyboard input desktop, visual correctness, or displayed FPS. Use the separate native smoke
workflow in a disposable interactive Windows guest for real key, mouse, pointer-capture, system
file picker, and video-pixel evidence. Do not run that old foreground harness on an occupied
physical desktop. NAS streaming, large files, and normal app/Host shutdown need separate checks.
