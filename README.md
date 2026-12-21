# sa-proj

一个基于 [Tai-e](Tai-e/README.md) 和 Z3 的 Java 静态分析课程项目。它从循环中推导整数变量之间的关系，用来验证方法里的 `assert`。默认先尝试证明断言本身，遇到困难时再搜索辅助不变量。

**[项目报告](report.md)** 讲解分析方法、实验结果和能力边界。[实验指南](docs/relational.md) 提供示例命令和输出解读。

## 快速开始

需要 JDK 17（含 `javac`）、Python 3.8+ 和 Make。首次构建时 Gradle Wrapper 会下载依赖，包括 Z3 本地库。

```bash
make build
./analyze relational examples/relational/Refine.java
```

在 [Refine.java](examples/relational/Refine.java) 中，分析器能排除将 `z` 清零的分支，证明循环结束时 `z == 5 * x`。输出的最后一行是 `Assert L16 [24]: PROVED`。

- `PROVED` 表示在分析模型下无法到达断言失败分支。工具按数学整数计算，忽略 Java 整数溢出。
- `UNKNOWN` 表示未能证明。断言可能确实会失败，也可能是分析丢失了关键信息。

分析自己的代码时，用 `--method` 指定静态方法，参数支持 `int` 和 `boolean`。详见[输入要求和命令示例](docs/relational.md#分析自己的代码)。

```bash
./analyze relational path/to/Counter.java --method count
```

用 `./analyze --help` 查看全部参数，用 `make check` 运行测试。
