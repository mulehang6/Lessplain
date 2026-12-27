# Agent 参考文档

维护插件前先读[产品背景与用户偏好](../context.md)和[开发规则](../../AGENTS.md)，再按任务查阅下表。安装与操作见[项目 README](../../README.md)，工具参数见 [MCP 协议](../../skills/lessplain/references/protocol.md)。

## 按职责查找代码

下表中的路径相对于 [Kotlin 源码根目录](../../src/main/kotlin/com/lessplain)。[测试](../../src/test/kotlin/com/lessplain)沿用对应的包路径，布局基准和样例放在 `diagram/layout/benchmark`。

| 任务 | 代码入口 |
| --- | --- |
| 修改图数据或遍历规则 | `model` 定义数据和校验规则，`model/graph` 处理图遍历、分组与锚点映射 |
| 调整后台任务或路径选择 | `core/background` 管理异步读写和资源，`core/navigation` 解析路径，`core/graph` 处理父子图关系 |
| 修改数据库 | `storage` 保留仓库、连接和层级查询，`schema` 管建表与迁移，`records` 管记录、修订和子图，`questions` 管提问与反馈，`search` 管来源和历史检索 |
| 查看变更或材料 | `explore` 组织阅读面板，`explore/changes` 处理 Git 快照与语义 Diff 定位，`explore/materials` 处理材料导入和证据索引 |
| 调整布局与画布 | `diagram/layout/cluster` 计算分组布局，`diagram/layout/cache` 管理预排和快照，`diagram/viewport` 处理视口、过渡和动画 |
| 修改编辑器跳转或提问 | `diagram/editor` 管图标签页的打开和返回，`ide/source/anchor` 管源码锚点，`ide/source/question` 管源码选区提问 |
| 修改弹窗或列表 | `diagram/controls/popup` 放图专用弹窗，`ui/components/popup` 和 `ui/components/list` 放通用组件 |

## 设计与实现

| 文档 | 内容 |
| --- | --- |
| [产品背景](../context.md) | 产品方向及用户偏好，保留原文 |
| [产品路线图](../lessplain-product-roadmap.md) | 当前能力、验收证据与需要实测的场景 |
| [主设计](code-understanding-design-v0.5.md) | 节点细节、视角、语义 Diff 与实现边界 |
| [分层阅读与变更核对](layered-reading.md) | 入口身份、返回、同图追加、数据库升级与验收范围 |
| [源码锚点](anchor-validation.md) | 引用校验、旧位置回退、边依据与定位边界 |
| [线程与生命周期](platform-integration-threading.md) | 后台读写、画布缓存、拖动预览、过期结果和释放 |
| [图布局基准](graph-layout-benchmark.md) | 冷开与预排、布局与绘制、拖动和源码定位的复现命令与数据 |
| [待优化记录](optimization-backlog.md) | 功能稳定后再检查的组件、生命周期及测量事项 |

## 维护记录

| 文档 | 内容 |
| --- | --- |
| [2026-10-26 复审](review-2026-10-26.md) | 来源、幂等写入与生命周期的主要修复依据 |
| [导航与删除](navigation-and-deletion-2026-10-27.md) | 画布恢复、单条问题回看及删除保护 |
| [历史搜索](history-search-2026-10-27.md) | 输入框保留、中文合成、分页与未读入口 |
| [源码提问框定位](source-question-position-2026-10-27.md) | 选区坐标、屏幕边界与首次定位规则 |
| [2026-10-28 复审](branch-review-2026-10-28.md) | 公开 API 清理与最近验证基线 |

日期记录只保留修复依据与验证结论，当前行为以设计和实现说明为准。早期计划、旧协议和临时交接过程可从 Git 历史查阅。
