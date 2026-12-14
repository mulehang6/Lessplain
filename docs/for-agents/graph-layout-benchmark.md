# 图布局性能基准

## 运行与采样

普通 test 默认排除性能基准。使用 JDK 21，在插件目录显式执行：

```powershell
.\gradlew.bat test -PgraphBenchmark --tests '*GraphPerformanceBenchmarkTest' --tests '*ClusterLayoutBenchmarkTest' --offline
```

原始输出为 `build/reports/graph-benchmark.txt` 和 `build/reports/cluster-layout-benchmark.txt`。基准分别覆盖合成规模图与分组样例，不用于证明源码语义或实际界面体验。

合成图中每个节点连接后续 1、2、3 个节点；先用 100 节点预热两次，每种规模测三次 ELK 纵向布局取中位数，在 1000×700 离屏视口绘制 30 次取 P95。内存为测量前后请求 GC 的已用堆差值。样例图每个方向预热一次、布局采样三次。

## 多分组图的首次计算

分别启动测试进程，报告写入 `build/reports/cluster-first-*.txt`。前两项测完全冷开、仅字体就绪后的首次排版，均绕过几何缓存。第三项单列历史首页后台预排和打开时核验、接收结果的耗时。接收时间不代表完整计算或首帧绘制时间。

```powershell
.\gradlew.bat test -PgraphBenchmark --tests '*ClusterFirstLayoutBenchmarkTest.directOpen' --offline
.\gradlew.bat test -PgraphBenchmark --tests '*ClusterFirstLayoutBenchmarkTest.fontsReady' --offline
.\gradlew.bat test -PgraphBenchmark --tests '*ClusterFirstLayoutBenchmarkTest.openFromHistory' --offline
```

普通测试 `ClusterRoutingComparisonTest` 在引擎初始化后生成 `build/reports/cluster-routing/metrics.json`。每组的 `firstLayoutMs` 记录该组第一次计算，`layoutMs` 为三次计算中位数。两者均不含 IDE 打开工程、数据库读取或屏幕绘制时间。

### 2026-12-14 付费文章横图

同机交替启动旧版 `3b49189` 与 `0.0.5-islands`，使用 2026.1 首发版 JBR、Linux、2 个逻辑处理器。每组 5 个独立进程，计时从图数据就绪到交叉点计算完成。完全冷开中位数从 2479.0 降至 1471.3 ms，计算线程分配量从 137.2 降至 77.0 MB。仅提前用 Swing 标签字体量过一次中英文时，首次排版从 1752.2 降至 580.0 ms。

历史首页预排另跑 3 个 Gradle 测试进程，后台计算中位数 1400.1 ms，完成后接收相同版本、内容、方向和字体的几何中位数 0.12 ms。提前打开会等待剩余计算。横图交叉点 18 → 17，纵图维持 19，纵图总线长增加 2.3%。12 组样例均无内容遮挡或线道冲突。

### 2026-12-13 的旧版基线

2026-12-13 在 Linux、2 个逻辑处理器的测试环境中，付费文章横图（41 节点、50 条边、8 个分组）在 `70a621f` 的三次排版中位数为 2699.3 ms，本次专项回归为 116.7 ms，交叉点均为 18 个。12 组测试的交叉点数量和连线总长保持一致，没有检测到内容遮挡或线道冲突。

单独启动测试进程时，直接打开同一张图耗时 2021.5 ms。通过历史页的准备逻辑初始化耗时 1369.9 ms，随后首次排版 498.7 ms，后五次排版中位数 179.3 ms。准备期间打开图仍可能等待引擎加载。以上为单机采样，首次耗时包含 JVM 类加载，不能作为所有项目的延迟保证。

## 历史测量：2026-10-02

当日环境为 Windows 11、28 个逻辑处理器，Gradle 使用 JDK 21，平台测试 JVM 为 Java 25.0.4。下表来自加入节点语义及图标宽度预留后的记录；后续实现已有变化，不代表当前版本性能。

| 节点 | 边 | 布局中位数 | 绘制 P95 | 已用堆变化 |
| ---: | ---: | ---: | ---: | ---: |
| 100 | 294 | 73.41 ms | 11.34 ms | 4.19 MiB |
| 500 | 1494 | 517.46 ms | 7.35 ms | 18.98 MiB |
| 1000 | 2994 | 1163.52 ms | 5.36 ms | 24.08 MiB |

| 普通画布样例 | 方向 | 布局中位数 | 全图宽 × 高 |
| --- | --- | ---: | ---: |
| 文章发布，23 节点／25 边 | 纵向 | 6.53 ms | 2008.17 × 2034 |
| 文章发布，23 节点／25 边 | 横向 | 4.49 ms | 3976 × 893.67 |
| 付费文章，41 节点／50 边 | 纵向 | 14.03 ms | 2118.83 × 3044 |
| 付费文章，41 节点／50 边 | 横向 | 9.48 ms | 5877 × 1014.17 |

## 解释边界

当日 500 节点布局低于 2 秒、典型视口绘制 P95 低于 33 毫秒。样本少，预热、JIT、GC 及运行环境均影响结果，不能据此承诺稳定加速、无回退或实际拖动帧率。

布局与避让的几何检查不等于视觉可读性验收，长图和宽图仍可能难读。比较新旧实现时应保留同一夹具、方向、JVM、预热与采样方法，另行记录真实 IDE 的交互体验。更早的阶段表格与安装包体积可从 Git 历史查阅。
