# 栖卷 Windows 构建与验收推进台账

**源码基准（不含本次文档新增）：** `4ab59179dc81ea1ebbb30423eaa1144233adecf7`。**最近一次完整项目的实际构建尝试：** `3aad32691e951f14a7a6f9ff21936b35c7446cdb`，Windows x64 Debug。本次提交只新增台账，不改变 App、构建或配置。以下状态分别记录输入、编译与验收，不以源码复核代替运行结果。

## 问题与已做工作

| 编号 | 状态 | 证据 / 下一步 |
| --- | --- | --- |
| WIN-B01：NuGet 离线恢复 | 3aad 已验证；4ab 待复跑 | .NET SDK 10.0.401，`--locked-mode`，唯一文件源。App、Core、Infrastructure、Playback 四个实际项目恢复通过。归档 30 个：26 个唯一仓库锁定包，加 Windows SDK NET Ref 10.0.26100.57 和三种 10.0.12 x64 运行时包。检查 NuGet 内容哈希和离线签名/完整性，不代表在线证书和吊销检查。库 Core/Infrastructure/Playback 在 3aad 已实际编译零警告、零错误。 |
| WIN-B02：正式入口 Ace | 阻塞 | `clients/windows/eng/Build-Windows.ps1` 先执行 `Restore-CodePreview.ps1`。前次同一锁定输入的离线恢复缺 `ace-builds@1.44.0`。归档来源仅限已批准的官方 npm Registry；此台账不授权下载、镜像回退、改锁或执行安装生命周期。 |
| WIN-B03：Server Web + Go Server | 阻塞 | 前次同一 Web 源树的离线恢复首先缺 `@chenfengyuan/vue-number-input@2.0.1`。当时 Server Web 98 个必需归档已验、283 个必需归档缺失；另有 1 个 x64 可选归档已验、9 个缺失。独立代码预览缺的 `ace-builds@1.44.0` 是 Web 也必需的同一份归档，已包含在 283 内，两项目合并按完整性哈希去重仍为 283 个必需归档，不是 284。提交树的 `server/backend/frontend/dist` 仅有 README.txt，不含 index.html，不能利用 SkipWebBuild 或占位 HTML。正常冻结依赖、执行 Web 构建和 embed 后，才可生成同提交 Go Server 与清单。 |
| WIN-B04：Go Host | 3aad 已编译；4ab 不复用旧二进制或清单 | Go 1.26.6、Windows/AMD64；`go version -m` 确认 `vcs.revision=3aad32691e951f14a7a6f9ff21936b35c7446cdb`、`vcs.modified=false`。没有运行。4ab 或其后的文档提交若作为实际打包目标，必须按对应提交重编 Host 并复核 provenance，即使 Go 文件完全没变。 |
| WIN-B05：原始 App 项目编译 | 阻塞 | 对 3aad 实跑原始 `dotnet build --no-restore` 与 `dotnet msbuild -t:Compile`，均在 `Fileway.App.csproj:102` 的 `ValidateFilewayGoBinaries` 阶段停止：缺配套 Go Server。未改保护目标、未用 DesignTimeBuild、未混旧 Server，没有生成完整 App DLL。 |
| WIN-B06：Markdown 编辑器、媒体与打包 | 未完整验证 | 正式链还需要 Markdown 编辑器冻结构建和输入摘要。安装包另验完整 App/XBF/PRI、两份 Go 构建清单、媒体锁及许可。仓库媒体锁目前 `redistributionApproved=false`、`sourceArchivesDownloaded=false`；不把控件编译、库编译、Go Host 或历史包称为可发布。 |
| WIN-Q01：实机 | 未启动 | 无本候选完整 App、安装包、新实机截图或运行数据。控件级 WinUI 编译、源码回归与数学模型不验证真实窗口、焦点、系统缩放、播放器输入或效果。获得可信独立 Windows 测试环境和对应产物后才能验收。 |

## 3aad 至 4ab：只复用输入，不继承结果

- Git 比较的是 `3aad3269 → c9ab0a81 → 4ab59179`。净变化是播放器三个 F11 入口的 C# 路由与一个源码测试；App 源码变了，不能引用 3aad 的历史结果证明 4ab 编译或运行。
- 对比两端对象，四个主项目的 .csproj、各自 NuGet 锁、SDK/构建配置和发布配置、Windows 构建/打包脚本、相关 CI 定义均相同。Host 整树及 Go replace 指向的 `clients/shared/core`、Server backend/frontend/scripts、Ace/Markdown 源树和媒体锁逐对象相同。
- 复用已校验的原始 NuGet 归档，前提是归档 SHA-256、项目锁和 SDK 版本匹配。它是离线还原输入，不是跨提交产物认证；文件时间戳不作为判断依据。
- Go Host 和 Server 产物必须从目标提交、目标配置构建，且代码树清洁、清单 commit 与二进制哈希可核对。上述缺包数字是既有 win32-x64 离线勘核的记录，不是当下网络或缓存承诺。复核时按 lock 与归档完整性去重，单独报必要、可选和此前已验证数。

## 缓存到齐后的最短流程

1. 从目标提交创建干净的隔离目录；确定 x64、Debug 或 Release 和 SDK 10.0.401。固定产生物路径，校验可复用归档和输入锁。
2. 使用允许来源取得缺失 npm 归档，依 lock 的 integrity 验证；在隔离环境冻结离线还原 Ace 和 Server Web。正常执行 Vite 构建并 embed，检查真实 index.html；不造占位文件。
3. 为**同一目标提交和配置**构建 Host 与 Server，确认 commit、干净状态和文件哈希。冻结构建 Markdown 编辑器并保存输入摘要。
4. 使用已验证离线文件源恢复四个项目并执行原始 App Build。仅当相应层真实通过才分别标记 App 编译、可打包、实机验收完成；安装包不复用历史媒体或未审许可。
5. 在独立受控 Windows 中验收实物。至少覆盖普通/高对比度、窄/宽窗口、显示缩放和大字号、键盘焦点，以及 F11 长按只变化一次、松手后重新按可再次变化。没有可信运行环境继续保持「未验证」。

**维护规则：** 只在有新证据时更新台账。每次分开记目标提交、构建配置、实际命令、最早错误和未验证范围；需交接时将原始日志、逐包归档哈希和构建清单放在仓库外。
