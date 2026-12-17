# Windows code preview assets

Windows restores only `ace-builds@1.44.0` for the native code viewer. This tiny
pnpm importer pins the same tarball integrity as the Web lockfile without
depending on its working directory, installed packages, or other dependencies.
The build stages the same curated Ace scripts and license as before, outside the
checkout, and reports a restore error rather than treating stale assets as a
fresh restore. Use a separate artifact directory for each concurrent build.

The normal Windows build invokes this step automatically. For a focused check
with an already seeded pnpm store, using Node.js 24 and Corepack:

```powershell
./eng/Restore-CodePreview.ps1 -ArtifactsRoot <outside-checkout> -Offline -StoreDirectory <pnpm-store>
python -m unittest discover -s eng/tests -p test_code_preview_restore_contract.py -v
```

When intentionally upgrading Ace, update both lockfiles with pnpm, keep the
Windows version and integrity in sync with Web, and verify the selected assets
and license still exist. This is not a redistribution license review.
