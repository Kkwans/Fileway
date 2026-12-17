"""Private, non-input WinUI player probe launcher. Never switches the input desktop."""
from __future__ import annotations

import argparse
import ctypes as ct
from ctypes import wintypes as wt
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import uuid

BUILD_REL = Path("bin/Fileway.App/x64/Debug/net10.0-windows10.0.26100.0/win-x64")
FIXTURE_SHA = "6549098053B18F0B25D8AAD3119B37464F3E955CC1B12C553671555BBCC4593E"


def sha(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest().upper()


class StartupInfo(ct.Structure):
    _fields_ = [
        ("cb", wt.DWORD), ("reserved", wt.LPWSTR), ("desktop", wt.LPWSTR),
        ("title", wt.LPWSTR), ("x", wt.DWORD), ("y", wt.DWORD),
        ("xSize", wt.DWORD), ("ySize", wt.DWORD), ("xChars", wt.DWORD),
        ("yChars", wt.DWORD), ("fill", wt.DWORD), ("flags", wt.DWORD),
        ("showWindow", wt.WORD), ("reserved2", wt.WORD), ("reserved3", ct.c_void_p),
        ("stdin", wt.HANDLE), ("stdout", wt.HANDLE), ("stderr", wt.HANDLE),
    ]


class ProcessInfo(ct.Structure):
    _fields_ = [("process", wt.HANDLE), ("thread", wt.HANDLE), ("pid", wt.DWORD), ("tid", wt.DWORD)]


def launch(evidence: Path, fixture: Path, *, deadline_ms: int = 100_000) -> int:
    if sys.platform != "win32":
        raise RuntimeError("The probe requires Windows.")
    here = Path(__file__).resolve().parent
    receipt = json.loads((evidence / "build-receipt.json").read_text(encoding="utf-8"))
    exe = evidence / BUILD_REL / "Fileway.App.exe"
    expected = {
        "exe": exe, "dll": exe.with_suffix(".dll"), "mpv": exe.parent / "media" / "libmpv-2.dll",
        "source": here / "LocalPlayerProbe.cs",
    }
    if receipt.get("schemaVersion") != 1 or any(
        sha(path) != receipt.get(key) for key, path in expected.items()
    ) or not (
        receipt.get("productionEntrypointDisabled") is True
        and receipt.get("systemMediaDisabled") is True
    ):
        raise RuntimeError("Binary or probe source does not match its isolated build receipt.")
    if any(path.is_symlink() for path in (*expected.values(), fixture, fixture.with_name(fixture.name + ".fixture.json"))):
        raise RuntimeError("The probe does not use symlinked executables or media.")
    if sha(fixture) != FIXTURE_SHA:
        raise RuntimeError("Only the deterministic Fileway synthetic AVI is allowed.")
    output = Path(tempfile.mkdtemp(prefix="native-", dir=evidence))
    print(f"Probe result: {output}", flush=True)
    (output / "data").mkdir()
    (output / "temp").mkdir()
    shutil.copyfile(fixture, output / "fixture.avi")
    shutil.copyfile(fixture.with_name(fixture.name + ".fixture.json"), output / "fixture.avi.fixture.json")
    # Do not carry any application-specific variables from the host into this process.
    for key in list(os.environ):
        if key.upper().startswith(("FILEWAY_", "FB_")):
            del os.environ[key]
    desktop_name = "FwLocalPlayerProbe_" + uuid.uuid4().hex
    os.environ["FILEWAY_PLAYER_PROBE_ROOT"] = str(output)
    os.environ["FILEWAY_PLAYER_PROBE_DESKTOP"] = desktop_name
    os.environ["FILEWAY_WINDOWS_DATA_ROOT"] = str(output / "data")
    os.environ["FILEWAY_PLAYER_RESPONSIVENESS_DIAGNOSTICS"] = "1"
    os.environ["TEMP"] = os.environ["TMP"] = str(output / "temp")
    user = ct.WinDLL("user32", use_last_error=True)
    kernel = ct.WinDLL("kernel32", use_last_error=True)

    def api(lib, name, result, *args):
        f = getattr(lib, name)
        f.restype = result
        f.argtypes = args
        return f

    create_desktop = api(user, "CreateDesktopW", wt.HANDLE, wt.LPCWSTR, ct.c_void_p, ct.c_void_p, wt.DWORD, wt.DWORD, ct.c_void_p)
    close_desktop = api(user, "CloseDesktop", wt.BOOL, wt.HANDLE)
    create_process = api(kernel, "CreateProcessW", wt.BOOL, wt.LPCWSTR, wt.LPWSTR, ct.c_void_p, ct.c_void_p, wt.BOOL, wt.DWORD,
                         ct.c_void_p, wt.LPCWSTR, ct.POINTER(StartupInfo), ct.POINTER(ProcessInfo))
    close_handle = api(kernel, "CloseHandle", wt.BOOL, wt.HANDLE)
    wait = api(kernel, "WaitForSingleObject", wt.DWORD, wt.HANDLE, wt.DWORD)
    process_result = api(kernel, "GetExitCodeProcess", wt.BOOL, wt.HANDLE, ct.POINTER(wt.DWORD))
    terminate = api(kernel, "TerminateProcess", wt.BOOL, wt.HANDLE, wt.UINT)
    startup = StartupInfo()
    startup.cb = ct.sizeof(startup)
    startup.desktop = desktop_name
    owned = ProcessInfo()
    desk = create_desktop(desktop_name, None, None, 0, 0x87, None)
    if not desk:
        raise ct.WinError(ct.get_last_error())
    try:
        if not create_process(str(exe), ct.create_unicode_buffer(f'"{exe}"'), None, None, False,
                              0x08000000, None, str(exe.parent), ct.byref(startup), ct.byref(owned)):
            raise ct.WinError(ct.get_last_error())
        try:
            if wait(owned.process, deadline_ms) != 0:
                terminate(owned.process, 128)
                wait(owned.process, 5000)
                raise RuntimeError("Deadline exceeded; only the owned non-input probe was stopped.")
            code = wt.DWORD()
            if not process_result(owned.process, ct.byref(code)):
                raise ct.WinError(ct.get_last_error())
        finally:
            close_handle(owned.thread)
            close_handle(owned.process)
    finally:
        close_desktop(desk)
    result = output / "observations.json"
    diagnostic = output / "responsiveness-final.json"
    files = {"observations": sha(result)} if result.exists() else {}
    if diagnostic.exists():
        files["responsiveness"] = sha(diagnostic)
    (output / "run-receipt.json").write_text(
        json.dumps({"revision": receipt["commit"], "fixtureSha256": FIXTURE_SHA, "executed": receipt["exe"],
                    "payload": receipt["dll"], "libmpv": receipt["mpv"], "exitCode": code.value, "outputs": files}, indent=2),
        encoding="utf-8",
    )
    print(f"Owned process exit: {code.value:#x}")
    if not result.exists():
        print("No completed app-side observations.")
        return 2
    result_data = json.loads(result.read_text(encoding="utf-8"))
    for item in result_data.get("Checks", []):
        print(f"{item['Check']}: {item['ElapsedMs']:.2f} ms from probe start {item.get('Detail') or ''}")
    if code.value != 0 or result_data.get("Passed") is not True:
        print(f"Probe did not pass: {result_data.get('Failure')}")
        return 3
    return 0


def main() -> int:
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--evidence-root", type=Path, required=True)
    cli.add_argument("--fixture", type=Path, required=True)
    options = cli.parse_args()
    return launch(options.evidence_root.resolve(strict=True), options.fixture.resolve(strict=True))


if __name__ == "__main__":
    raise SystemExit(main())
