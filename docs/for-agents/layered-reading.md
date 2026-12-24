# 在概览中深入一步，再回到原来的边

本次比较以 `codex-cloud/islands-performance` 的 `d5226f0c403e89ac3f2b64554fc0501351f62b2e` 为起点。改动在本地工作区，包括新建的 Kotlin 文件、测试和说明。核对时同时看 `git diff d5226f0` 和 `git status --short`，后者能看到尚未跟踪的文件。以下是依据代码和自动化检查整理的阅读示例，未在外部 IDE 工程里写入演示图。

## 从概览开始

假设读者已经知道“选中入口后可以看子图”，想弄清“怎样保证点回来仍是刚才那条线”。先把本次改造按一次操作串起来。

```mermaid
flowchart TD
    A["选中概览里的连线"] --> B{"这个入口已有子图吗？"}
    B -->|已有| C["从本地读取对应子图"]
    B -->|未生成| D["固定原图版本、连线 ID 和路径，复制请求"]
    D -->|用户粘贴给 Agent| E["核对父图，再保存子图"]
    E -->|版本冲突| F["保留原图，重新核对入口"]
    E -->|点击通知或原入口| C
    C --> G["在独立画布里查看分组与细节"]
    G -->|返回| H["恢复原图视口、已选路径和原边"]
```

原图中两条线可以有相同的起点和终点，例如“同步完成”和“异步排队”。入口按父记录、类型和原始 ID 区分，连线标签、标题和当前排列次序都不参与匹配。保存时的父图版本用来拒绝迟到的写入。修改标题后仍能打开原来的子图。

**可回查的判断**见 [GraphExpansions.kt](../../src/main/kotlin/com/lessplain/storage/records/GraphExpansions.kt) 的 `validateExpansion`。它在取得 SQLite 写锁后重新读取父图并核对版本。即使 Agent 开始分析时父图还是第 1 版，只要在准备期间父图已经变为第 2 版，旧结果也不会被挂上去。

## 深入一步看普通展开和追问

[旧实现第 115 至 130 行](https://github.com/mulehang6/Lessplain/blob/d5226f0c403e89ac3f2b64554fc0501351f62b2e/src/main/kotlin/com/lessplain/core/UnderstandingCore.kt#L115-L130)在 child 路径没有问题 ID 时会构造一条问题，子记录也不能自定义分组。单独指定 parentId 只能表示属于哪张图，不能指出从哪条边进入。

当前的 [UnderstandingCore.present](../../src/main/kotlin/com/lessplain/core/UnderstandingCore.kt) 在普通展开时直接取 expandFrom 的父记录，questionId 为空。原问题的答复仍按问题 ID 提交。两者可以同时存在。问答的文字答复沿用已有机制，带问题 ID 的回答图才进入按问题分组的追问画布。该画布的临时 ID 在操作前还原到具体回答的记录和节点或边。

一个入口只能有一张普通子图。后来又要讨论另一个独立问题时，用 [appendRegion](../../skills/lessplain/references/protocol.md#普通展开) 只交新增分组。新增区域单独通过校验才能合并，旧节点、边、证据和回复不变。新区域不能连到旧答案。合并后还要通过整图 ID 唯一性和容量检查。原来未分组的内容会以原图标题收进一组。布局由现有引擎计算，区域彼此独立，不保证每个像素的位置不变。

## 再看来源为什么不会串到别的文件

[旧锚点校验](https://github.com/mulehang6/Lessplain/blob/d5226f0c403e89ac3f2b64554fc0501351f62b2e/src/main/kotlin/com/lessplain/ide/source/GraphAnchorValidation.kt#L25-L29)只豁免内部占位节点。现在显式 concept 表示已核实的项目行为，可以没有代码位置。普通节点漏传来源仍会收到带字段位置的错误。概念节点不能混入源码引用、证据和细讲，以免点进去跳到无关代码。

选择概念节点会取消上一次定位并清理源码提示。从图内复制展开请求时，[DiagramExpansions](../../src/main/kotlin/com/lessplain/diagram/binding/DiagramExpansions.kt) 固定原记录、版本、入口与阅读路径。切换文件后 Agent 仍用 contextId 取回当时的现场。直接从编辑器提问保留真实选区。按分组箭头只在当前图收放，点空入口只复制，不会自动唤起 Agent。

## 返回和继续阅读

两种画布共用 [层级构建](../../src/main/kotlin/com/lessplain/core/graph/GraphHierarchy.kt)。返回时按图层恢复视口、方向、缩放、手动位置、选路和折叠。连线单独保存 ID，避免把一条阅读路径误当作刚刚点开的边。菜单打开期间如果层级顺序变化，会按子图 ID 重新找位置。重新打开工具窗口时[检查每一层](../../src/main/kotlin/com/lessplain/ide/canvas/PanelCanvasSession.kt)，失效时退回可确认的祖先。数据库访问失败保留原位置供重试。

**留给下一次的关系**是“保存成功 → 收到通知”。可从 `UnderstandingService.resultSaved` 追到 `ResultInbox.register`，核对同一请求重试和切换画布后通知如何定位。阅读现有图无需 Agent 在线。

## 为什么图上没有高亮，仓库里仍然有改动

“变更”沿用原生 Diff 与源码证据的范围。纯概念图会说明没有可比的源码。混合图按真实关注行与版本匹配，同一文件的其他改动单独查看。图外文件和下层代码不会自动算在概念节点上。要了解一批变化，Agent 需直接比较两个版本的差异和前后实现。已删除的代码从基准提交核对，避免拿当前同名文件替代。

图版本 revision 决定能否写入。分析来源 basis 记录当时研究哪个 Git 版本，源码锚点的 version 则校验文件。保存图、修订或追加内容时采样，改显示文字沿用原依据。工作区状态包含项目中未保存的编辑，排除插件数据库自身。没有可靠 Git 信息时只显示时间。旧图仍可回看，要求解释当前行为时要先核对现在的实现，说明已失效的前提。

## 升级与兼容

SQLite 从 v8 升至 v9。沿用 records.parent_id 的树和不可变的首版记录，在 record_versions 上增加局部唯一索引，避免另存一份映射。首次升级备份旧库并在事务中校验结构，旧 parentId 不推断入口。现有根图删除过程沿树清理专属内容，保留独立图，旧写入回执不能复活已删记录。原有六个 MCP 工具继续可用。调用示例和错误处理见[协议](../../skills/lessplain/references/protocol.md)。

## 验收范围

自动化使用临时数据库、临时 Git 仓库和 IntelliJ 测试框架。下表区分代码路径和现场操作，不能据此推断已经在用户的 IDE 完成验收。

| 场景 | 自动化核对 | 仍需现场观察 |
| --- | --- | --- |
| N01、N02、N05 | ExpansionMcpTest 调用工具创建纯概念图与混合图，检查无来源普通节点、冲突字段和证据归属 | 主题下的按钮可读性 |
| N03、N04 | 先选源码再选概念，核对无定位错误、无无关锚点。冻结边读回路径，单独提问仍能取到编辑器选区 | 慢项目快速切换时焦点与剪贴板内容 |
| G01、G04、G07 | ExpansionTreeTest、ExpansionMcpTest 核对节点和边同 ID、平行边、幂等重放、并发抢占、父版本变化、独立追加与非法跨区连线 | 真实 Agent 收到载荷后的任务衔接 |
| G02、G05 | UnderstandingPanelTest 触发进入与返回按钮并重新排版，检查连线、视口和缩放。GraphViewStateStoreTest 检查分组、手动位置、按层隔离。关闭数据库后重开并核对多级路径 | 编辑器标签页、工具窗口、IDE 重启及折叠与拖动的组合操作 |
| G03、G06 | 同一节点有普通下层和两份回答图。验证取消待答注释不删除子图，组合 ID 映射到真实回答。拒绝不匹配的冻结来源和已失效入口 | 用户界面保留原有待答移除方式，未新增单独删除历史回答图的操作 |
| G08、G09 | 模拟 v8 库升级、失败回滚、备份、只读第二实例、原有浏览状态、删除整树、拒绝重放及保留独立图 | 使用真实历史库的副本检查迁移 |
| D01 至 D03 | RevisionDiffTest 对照纯概念与混合图，验证新增、删除和图外文件。EvidenceLookupTest 检查关注行，NativeDiffTest 检查原生 Diff 所用片段和返回目标 | 原生 Diff 窗口跳回确切子图及节点 |
| V01、V02 | AnalysisBasisTest 覆盖无 Git、空库、工作区、模拟未保存编辑、固定提交、比较区间、重开后原版本元数据 | 历史和标题提示的显示 |
| V03 | 配套 Skill 要求区分历史解释和当前实现 | 用已替换机制的旧图向真实 Agent 提问，判断是否指出前提变化 |

### 安装后用一条路径复核

1. 在测试工程中让 Agent 用同一个例子画概览。保留一个概念节点和一处源码判断，预建一个节点和一条边的下层，另留一条空边。
2. 缩放、拖动一个节点并收起一个分组。进入已有连线子图，折叠其中一组再返回。核对原边、视口和路径。换到编辑器标签页重复一次。
3. 从空边复制请求，再切换文件。让 Agent 读回原入口，先生成一份说明，再在同一子图追加另一个问题。检查两个区域没有相互连线，原图与待答数不变。
4. 断开 Agent，重启后沿原入口再次阅读。比较两个 Git 版本，分别检查概念图、混合图和原生 Diff 的返回目标。

## 0.0.11-islands 编辑器与目录调整

[编辑器导航](../../src/main/kotlin/com/lessplain/diagram/editor/DiagramEditorNavigation.kt)统一处理从工具窗口打开图、进入子图、返回和跨层跳转。通过 `OpenFileDescriptor.navigateInEditor` 请求平台打开图，确认目标文件已经打开后才关闭原标签页。这样也能兼容 `requestOpenFile` 返回类型不同的 2026.1 和 2026.3。入口注册仍在 [UnderstandingFileEditorProvider](../../src/main/kotlin/com/lessplain/diagram/UnderstandingFileEditorProvider.kt)。

按[源码目录索引](README.md#按职责查找代码)移动了 73 个生产文件和 61 个测试文件。此次目录调整保留 MCP 工具参数、数据库格式和 IDE 注册入口。

- [编辑器回归](../../src/test/kotlin/com/lessplain/ui/OpenUnderstandingInEditorActionTest.kt)检查从面板打开当前图，以及进入子图、返回父图后是否只保留目标标签页。平台夹具验证文件切换，真实界面仍需在 IDE 中验收。
- 9 个套件的 51 项定向测试通过。默认 `test buildPlugin` 共 152 个测试套件，508 项通过，0 失败、0 错误、0 跳过。未启用可选性能基准。
- 安装包保留最低版本 `261.22158.277`。检查主 JAR 的插件描述符、迁移后的类和方法引用，未发现旧包中的残留类或 `openFile` 调用。
- 离线 `verifyPlugin` 对 IDEA 2026.1（261.22158.277）、2026.1.5.3（261.27258.209）、2026.2.7（262.13339.17）、2026.3.2（263.9005.84）均报告兼容，未报告已弃用的 IDE API。构建时另有 IntelliJ Platform Gradle 插件 2.20.1 的 `InstrumentCodeTask` 使用 Gradle `Task.getAnt()` 的提示。
- 安装包 SHA-256 为 `2dae7c84c19ff119aa4dbb1d9c5528ff2dcb6d551421f5e8b698fdd0e6fe5ac3`。

## 0.0.10-islands 检查记录

在 JDK 21 下使用仓库的 Gradle Wrapper 与已缓存依赖执行。未启动开发 IDE，未连接加载新版插件的外部 MCP 会话。工具调用使用 IntelliJ 平台测试夹具，未测量模型成本或用户阅读效果。

- 定向回归覆盖工具输入、并发、升级与导航。实际发现并修复了切层时取消候选误清原边、排版前丢失选中节点，以及编辑器重建时丢失显式视口的问题。最后一组工具窗口与编辑器回归共 9 项通过。
- `test buildPlugin` 通过。JUnit 报告共 152 个测试套件，507 项通过，0 失败、0 错误、0 跳过。按仓库默认设置未运行 benchmark 标签下的性能基准。
- 插件 ZIP 校验通过，描述符版本为 `0.0.10-islands`，下限为 `261.22158.277`。Agent 使用说明与协议单独分发，已解析 8 段 JSON 示例，核对父入口、图内端点和分组覆盖。
- `verifyPlugin` 使用工作区缓存的 JetBrains 发布列表与 IDE。IDEA 2026.1（261.22158.277）、2026.1.5.3（261.27258.209）、2026.2.7（262.13339.17）、2026.3.2（263.9005.84）全部判定兼容。2026.3.2 提示 1 处已弃用的 `FileEditorManager.openFile(VirtualFile, boolean)`，该调用已存在于基线的 `UnderstandingFileEditorProvider.kt` 第 104 行。本次保留最低平台上的原有打开方式。
- 本次检查的安装包 SHA-256 为 `05b5d6cd44079de4016637f5ddfbf9751bc2bca0cc83a970225d1a8f6825e1d0`。
