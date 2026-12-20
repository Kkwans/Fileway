# Fileway Windows

- Develop Windows, Android, TV and the shared server on `main`. Use `clients/windows` in the same checkout as `server`. Keep shared server changes compatible with both Linux and Windows and validate affected clients before deployment.
- Preserve Android application/module IDs and shared Go module IDs. Do not edit Android files or control its running tasks.
- The main agent owns public .NET contracts, project/lock files, root build and CI integration. Shared core/server/Host changes have one core owner. UI, media, persistence, transfers and tests have separate assigned owners; request interface changes through the main agent.
- Follow the user's current model policy (2026-10-24): no Luna models. Subagents are currently disabled; the main agent continues the work. If the user later permits delegation, use GPT-6.1 Sol / medium by default, low for clear implementation, and high for difficult or important decisions. Subagents may not use max or other models unless explicitly specified by the user. This supersedes the older Sol/max team setup in R1. Verify actual runtime records; never claim a requested model/effort was activated without evidence. Keep integration validation concentrated on complete slices.
- Keep build output, toolchains, caches, databases, private fixtures and execution evidence outside Git. Use the Windows environment script. Do not alter global PATH or other platforms' toolchains.
- IPC follows `docs/ipc-v1.md`. UI never handles NAS credentials or constructs server URLs. Remote wire paths are opaque and distinct from local paths.
- Visual direction approval and real native representative slice acceptance are required before expanding the UI. Technical probe windows do not constitute product acceptance.
- Use the shared frameless window chrome for application windows, retaining native move/resize/maximize/system-close semantics. The accepted playback host and its borderless owned surfaces keep their dedicated integration. New pages inherit their application's window chrome.
- File-browser direction A (clear Fluent) is selected. Keep visual experiment selectors out of the product flow; the native representative slice still requires user acceptance.
- Windows 页面通过布局、图标、字段名和明确的操作表达用途。普通页标题只写页名或当前对象名，在标题栏单行垂直居中。不要加功能介绍副标题、宣传文案、常驻操作教程、重复空态提示或为已隐藏内容保留空行。
- 路径、选中对象和计数跟随对应控件，次要操作提示放在工具提示和无障碍说明。保留真实进度、权限限制、失败原因、恢复入口和未确认结果。涉及删除、共享、覆盖或本机副本的影响，在用户做决定的操作和确认处写清楚。
- Windows branding uses the Android-authored mark/colors with desktop optical sizing and rounded transparent corners. Export existing vector geometry with eng/Export-Branding.py; do not alter Android launcher resources for a Windows adjustment.
- Read/write operations with an unknown result must be reconciled; never blindly replay a mutation. Explicitly request trash deletion semantics.
- Commit only independently verified slices. No push, main merge, production/NAS change, paid service, signing identity replacement or public release without explicit authorization.
- Keep temporary plans, capability receipts and test evidence in the external artifact directory. Commit maintained product, architecture, API and build documentation only.
