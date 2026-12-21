# 复杂控制流对照实验

[基准总览](../README.md) · [逐例实测结果](../results/control.md) · [报告分析](../../report.md#复杂控制流实验)

在项目根目录运行 `make bench-control` 即可构建、复现负例并计时，通常需要几分钟。分步运行的等价命令如下。

```bash
make build
python3 benchmarks/control/check_witnesses.py
bash benchmarks/control/run.sh 1 3
```

脚本参数依次是预热轮数、计时轮数、可选输出目录（默认 `output/control`）。脚本会覆写该目录中的实验结果。只改统计方式时可以执行 `python3 benchmarks/control/summarize.py output/control --repeat 3`，不用重新运行 Java。基础组的 30 例由 `make bench` 单独运行。

## 输入和预期

[Control.java](Control.java) 中每个方法含一条可达断言。每次调用 `more()` 或 `read()` 都产生独立的输入。所有整数按数学整数解释。

| 方法 | 如何判断真值 |
| --- | --- |
| depth1 到 depth4 | 每次恰好增加 1 件和 3 字节，外层循环可以执行任意次空操作 |
| boundedQueue | 只在未满时入队，非空时出队，跳过出队不会越界 |
| routePackets | 每条未被跳过的记录恰进一个桶，提前退出和继续都不增计数 |
| window | 发送前检查差值小于 5，确认前检查差值为正，中途停止也不越界 |
| stride | 参数 wide 在方法内固定，所有记录要么全是 2 字节，要么全是 3 字节 |
| flushAudit | 内层循环恰好追上批次，不会越过，所以每次记 7 |
| twoGates | 批次同步后必加 2 字节，这又保证每次审计加 7 |
| pipeline | 每次内层完成时 copied 等于 encoded，中层完成后又等于 submitted |
| twoPhases | 第一阶段建立 bytes = 2 * jobs，第二阶段保持此式直到 jobs 为 0 |
| entryPair | 正常入口 x = y，第二入口 x = y+1，执行 y++ 后恢复相等 |
| entryScale | 正常入口 bytes = 3 * rows，第二入口少 3，补 3 后恢复 |
| entryAudit | 第二入口 y 比 x 少 1 且 audit 比 7*x 少 7，补全后返回正常入口 |
| evenPackets | 清零或加 2 都保持偶数 |
| catchBound、catchPair | 同步计数且异常时同时清零，两个计数相等且非负 |

`entryPair`、`entryScale`、`entryAudit`、`badEntry` 的真值针对修改后的 IR。
[ControlRunner.redirect](ControlRunner.java) 把 direct 为真时的目标从循环测试改成第二个更新，保留测试失败的退出边。这样循环体内部多出第二个入口。该步骤发生在计时之前。普通 javac 输出没有这条边，直接用 CLI 分析未修改的源文件会得到不同的程序。运行时检查转移目标变量和入口数。仅 `entryPair` 的跳转构造沿用原有双入口回归测试。

## 反例

- badSkip 让第一条记录跳过日志，再连续退出两层循环，sent 为 1，logged 为 0。
- badGate 取 n = 1，完成第一批时满足错误的清零条件，audit 为 0。
- badEntry 选第二入口且 n = 4，得到 8 + 3 = 11 而目标是 12。
- badBound 连续入队 17 次，再跳过出队并退出。

[check_witnesses.py](check_witnesses.py) 在临时目录里用确定的布尔序列替换 more()，用等价的前置更新模拟 badEntry 的第二入口，在开启断言的 JVM 上逐条确认 AssertionError。计时使用未经这个脚本改写的 Control.java。

## 统计

- `raw.csv` 每行是一次方法、配置、轮次的测量。预热运行不计入 CSV。同一 JVM 复用 IR，固定种子 20261221，每轮打乱方法顺序，每例打乱配置顺序。每次分析单独创建和关闭 Z3 上下文。计时包括报告构造，排除磁盘写入、源码编译、JVM 启动和 IR 构造。
- `regions` 是有环分量数，`cuts` 是所有分量的切分点总数，`max_entries` 是单分量最多外部入口数。`rounds` 只统计多切分点的模板轮数。`budgets` 统计触发预算的次数，`unknowns` 是 Z3 返回未知的次数，`fallback` 表示发生区间回退。
- `traces.txt` 保存双入口 IR 和第一轮正式测量的逐例分析输出，可检查模板、各点边界、预算类型和回退原因。`run.log` 记录运行进度，轮次小于等于 0 表示预热。
- `results.md` 汇总证明率、耗时、查询数及模式间的新增和丢失。脚本拒绝缺失、重复、结论不稳定、非预期回退或误证的测量。三个 Guided 配置的数字是轮数上限，可能提前结束。Synth1 为单轮独立枚举。
