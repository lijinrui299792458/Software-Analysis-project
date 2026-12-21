# sa-proj · Java 循环断言验证

给定一个 Java 静态方法，分析器推导循环中整数变量之间的关系，用来验证 `assert`。在[滑动窗口示例](examples/relational/Window.java)中，发送和确认次数都没有固定上限，工具仍能证明未确认的消息始终不超过 3 条。

**[项目报告](report.md)** · [示例与输出解读](docs/relational.md) · [52 个基准用例与实测结果](benchmarks/README.md)

## 快速开始

在 Linux 或 WSL 下准备 JDK 17（含 `javac`）、Python 3.8+ 和 Make。首次构建需要联网，Gradle Wrapper 会下载依赖，包括 Z3 本地库。

```bash
make build
./analyze relational examples/relational/Refine.java
```

[Refine.java](examples/relational/Refine.java) 中，分析器能排除把 `z` 清零的分支，证明 `z == 5 * x`，最后一行输出 `Assert L16 [24]: PROVED`。

- `PROVED` 表示在分析模型下无法到达断言失败分支。工具按数学整数计算，忽略 Java 整数溢出。
- `UNKNOWN` 表示未能证明。断言可能确实会失败，也可能是分析丢失了关键信息。

分析自己的代码时，用 `./analyze relational Counter.java --method count` 指定静态方法，参数支持 `int` 和 `boolean`。用 `./analyze --help` 查看参数，详见[输入要求](docs/relational.md#语义和限制)。

## 项目结构

[Tai-e](Tai-e/README.md) 提供 Java 前端、中间表示和图算法，Z3 负责整数求界和验证。项目实现集中在 [pku/relational](Tai-e/src/main/java/pku/relational/)，从 [RelationalAnalysis](Tai-e/src/main/java/pku/relational/RelationalAnalysis.java) 进入。

| 模块 | 作用 |
| --- | --- |
| [SymbolicPaths](Tai-e/src/main/java/pku/relational/SymbolicPaths.java) | 选择循环切分点，提取路径条件和更新 |
| [Invariants](Tai-e/src/main/java/pku/relational/Invariants.java) | 验证断言候选，搜索辅助关系并逐轮精化 |
| [TemplateFlow](Tai-e/src/main/java/pku/relational/TemplateFlow.java) · [IntervalFlow](Tai-e/src/main/java/pku/relational/IntervalFlow.java) | 在多个切分点传播关系，必要时回退到区间分析 |

运行 `make check` 执行[冒烟测试与回归测试](tests/)。[基准实验](benchmarks/README.md) 分为 `make bench` 和 `make bench-control` 两组，后者需要 Bash。
