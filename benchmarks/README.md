# 循环不变量对照实验

项目报告分别讨论[基础实验](../report.md#基础实验)和[复杂控制流实验](../report.md#复杂控制流实验)。[实验指南](../docs/relational.md) 介绍如何阅读单个方法的证明过程。

| 实验 | 输入 | 逐例实测结果 | 报告采用的测量方式 |
| --- | --- | --- | --- |
| 基础对照 | [Loops.java](Loops.java) 的 25 个正例、5 个负例 | [9 种配置](results/loops.md) | 不预热，测 1 轮 |
| 复杂控制流 | [Control.java](control/Control.java) 的 18 个正例、4 个负例 | [7 种配置](results/control.md) | 预热 1 轮，测 3 轮 |
| 局部搜索优化的历史对照 | 原有 30 例和 [Stress.java](Stress.java) 中的 14 个压力用例 | [两个历史版本](results/search.md) | 同一 JVM 交错运行，预热 1 轮，测 3 轮 |

两套主实验共 52 个方法。历史对照复用了基础组，额外的压力用例单独计数。

## 复现报告

在仓库根目录执行。需要 JDK 17、Python 3.8+ 和 Make，控制流脚本还需要 Bash。以下命令适用于 Linux 或 WSL。

```bash
make build
python3 benchmarks/run.py --warmup 0 --repeat 1
make bench-control
```

- 首条 Python 命令运行基础组，结果写入 `output/benchmarks/`。需要观察计时波动时可改用 `make bench`，默认预热 2 轮、测 7 轮。
- `make bench-control` 先用具体输入重现四个负例，再运行控制流组，结果写入 `output/control/`。详情见[控制流实验说明](control/README.md)。完整运行需要几分钟。快速检查可在构建后单独运行 `bash benchmarks/control/run.sh 0 1`。
- 两个目录各有 `results.md` 和 `raw.csv`。再次运行会覆盖相应目录中的测量文件，仓库里的 [results](results/) 保留报告使用的汇总。测量时间受机器、JVM 和求解预算影响，优先对照逐例结论。

## 如何读对照组

每个方法都包含一条可达的断言。以 `bad` 开头的方法故意违反断言，其余方法的断言在数学整数模型下成立。`more()` 和 `read()` 的每次调用都是独立输入。

| 配置 | 对应 CLI 选项 | 观察点 |
| --- | --- | --- |
| Interval | `--domain interval` | 只跟踪单变量上下界 |
| Octagon | `--domain octagon` | 额外跟踪二元和差的固定模板 |
| Unit1 | `--domain unit --rounds 1` | 在单位系数模板上主动找界 |
| Synth1 / 2 / 3 | `--domain synth --rounds N` | 独立枚举，比较精化轮数 |
| Assert | `--domain assert` | 区间加断言候选 |
| NoGuards | `--domain guided --forget-guards` | 保留更新，移除回边的路径条件和相应候选来源 |
| Guided | `--domain guided` | 默认策略，最多 3 轮 |
| Guided1 / 2 / 3 | `--domain guided --rounds N` | 控制流组中分别设定轮数上限 |

把 `N` 换成配置名末尾的数字。单独查看一个方法时，用 `--method` 选择入口。下面的命令能分别观察辅助关系、负例以及局部搜索。

```bash
./analyze relational benchmarks/Loops.java --method refineAudit --domain assert
./analyze relational benchmarks/Loops.java --method refineAudit
./analyze relational benchmarks/Loops.java --method badQueue
./analyze relational benchmarks/Stress.java --method hidden12
```

## 用例与计时

基础组按方法名前缀分组。`bounds` 测饱和边界和顺序循环，`pair` 测差值、过滤和同步清零，`rate` 测不同增长率，`ledger` 测三变量收支关系，`refine` 测辅助关系，`limit` 测系数、奇偶性和析取的边界。5 个负例在断言旁标注了具体失败条件。

[Runner.java](Runner.java) 和 [ControlRunner.java](control/ControlRunner.java) 在同一套实验中复用预先构建的 Tai-e IR，每轮随机打乱方法及配置顺序。计时从创建独立 Z3 上下文开始，到关闭上下文结束。包括内存中的证明记录，排除编译、JVM 启动、IR 构建和磁盘写入。证明率只统计真断言，耗时覆盖正负例。`unknowns` 记录 Z3 未能判定的查询数，和分析器最终输出的 `UNKNOWN` 含义不同。

[run.py](run.py) 和 [summarize.py](control/summarize.py) 检查样本是否完整、重复测量结论是否一致、负例是否误证。用本机生成的 CSV 可以重新汇总，无需运行 Java。

```bash
python3 benchmarks/run.py --from-csv output/benchmarks/raw.csv --out output/replay
python3 benchmarks/control/summarize.py output/control --repeat 3
```

最后一条命令的 `--repeat` 应与实际计时轮数一致。基础组可选用 `python3 benchmarks/plot.py output/benchmarks` 绘图，仅此命令额外依赖 Matplotlib。

## 历史版本对照

[局部搜索实验](../report.md#局部搜索优化前后的耗时与查询次数) 比较 `b83ab65` 和 `5f61db0`。实测时将旧版分析代码放入不同包名，两个版本共享同一份 IR。这里保留当时的[逐例汇总](results/search.md)和压力输入。`make bench`、`make bench-control` 只测当前实现。直接运行 `Stress.java` 中的方法可以检查当前版本的结论，历史计时需使用当时的两个版本。

压力方法名末尾是循环变量数。`batch`、`ledger`、`linked` 分别考察增长下界、收支等式与同步计数器。`hidden12` 通过快照间接依赖上一轮的值。`badFirst12` 的第一批只要增加 2 字节就会错误清零。
