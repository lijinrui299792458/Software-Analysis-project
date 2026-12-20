# sa-proj

基于 Tai-e 的 Java 源码分析工具。[PKU 分析器](Tai-e/src/main/java/pku/) 提供三种分析。新增的 `relational` 模式用符号执行和小整数线性表达式合成推导循环不变量，再用 Z3 验证 Java 断言。`static` 和 `symbolic` 分别提供符号与指针联合分析、有界符号执行。

## 快速开始

在项目根目录运行以下命令。需要 JDK 17（含 `javac`）、Python 3.8+ 和 Make。Gradle Wrapper 首次构建会下载依赖，包括 Z3 本地库。

```bash
make build
./analyze static examples/demo/Branches.java
./analyze symbolic examples/demo/Branches.java --method choose --line 21
```

第三条命令应给出以下结果。

```text
Entry: <demo.Branches: int choose(int)>
L21: (42)
```

[Branches.java](examples/demo/Branches.java#L21) 中只有当 `x == 42` 时才会执行第 21 行。省略 `--line 21` 可以为两个返回位置分别生成输入。

## 自适应关系分析

```bash
./analyze relational examples/relational/Refine.java --rounds 0
./analyze relational examples/relational/Refine.java --rounds 1
./analyze relational examples/relational/Refine.java --rounds 2
```

[Refine.java](examples/relational/Refine.java) 每轮将 `x` 加 1，将 `y` 加 2 或 3。随后，若 `y < x` 就清零 `z`，否则将它加 5。程序末尾要验证 `assert z == 5 * x;`。

| 精化轮数 | 分析结果 | 断言 |
| --- | --- | --- |
| 0 | 区间分析得到三个变量均非负 | UNKNOWN |
| 1 | 4 条回边路径，发现 `2*x <= y <= 3*x` 和 `z <= 5*x` | UNKNOWN |
| 2 | 排除清零分支后剩 2 条路径，发现 `5*x == z` | PROVED |

默认最多精化 3 轮，无新关系时提前停止。可用 `--method foo` 选择静态方法，默认选与类同名的方法。单文件与目录的调用方式见下文。支持数学整数、布尔条件和非嵌套循环。普通静态调用按黑盒建模，`Benchmark.assume` 可限制输入。断言按启用状态分析。**PROVED 仅在这些语义下成立，UNKNOWN 表示未能证明。** 详见[算法、示例和限制](docs/relational.md)。

## 分析自己的代码

```bash
./analyze static path/to/Main.java
./analyze static path/to/src --entry org.example.Main -o output/report.txt
./analyze symbolic path/to/src --entry org.example.Search --method find --line 35
./analyze --help
```

- 单文件模式根据编译结果和文件名推断类名。文件名与入口类名不一致时，用 `--entry` 指定完整类名。
- 多文件模式递归编译给定目录内的 Java 源码，需要 `--entry`。请选择一个能独立编译的源码目录。当前支持 JDK 标准库、同批编译的源码和 [标记库](support/benchmark/)，不自动解析项目的 Maven 或 Gradle 依赖。
- 工具在临时目录中编译并分析字节码，不运行目标程序。默认把报告写到标准输出。`-o` 可指定文件，`-v` 将 Tai-e 日志发到标准错误。参数、编译或分析失败时退出码非零。
- 修改分析器后重新运行 `make build`。`make check` 构建并检查命令行接口，`make smt-check` 单独验证 Z3。

### static

入口为 `public static void main(String[] args)`。报告按方法列出局部变量的定义及返回值。比如 `L12 [6] value  sign -` 表示源码第 12 行、方法内第 6 号 IR 语句定义的 `value` 为负数。

| 输出 | 含义 |
| --- | --- |
| `sign +`、`sign -`、`sign 0` | 正、负、零，多个符号表示可能值的并集 |
| `sign unknown` | 没有可报告的符号信息 |
| `alloc #1` | 对象或数组的分配点，未手动指定时自动编号 |
| `points-to [1, 2]` | 该引用可能指向分配点 1 或 2，合并了不同调用上下文 |
| `points-to []` | 没有收集到已建模的分配点，不能据此断言引用为 null |

符号分析跟踪语句位置，指针集合按变量汇总。同一变量在多处赋值时，其指针集合可能相同。编译器和 Tai-e 会折叠常量、消除部分局部变量或引入 `%v` 临时变量。分析主要覆盖整数运算、分支、循环、方法调用、字段和数组。库方法内部、动态调用、异常和并发等行为没有完整建模。

### symbolic

入口为无重载的静态方法，参数支持 `int` 和 `int[]`。`--method` 省略时使用类的简单名称。输出括号内按形参顺序列出一组输入。

1. 指定 `--line N` 时，目标是入口方法内映射到该源码行的任意 IR 语句。请选择可执行的行。
2. 未指定行号时，优先查找入口及其调用的静态方法中的 `Benchmark.reach(id)`。
3. 如果未发现标记，则为入口方法的各个返回位置求解。

默认要求路径命中目标且入口正常返回。加上 `--on-reach` 后只要求路径到达目标。支持整数加减乘、取负、条件跳转、循环、静态调用和一维整数数组。计算使用数学整数，不模拟 Java 整数溢出。整数输入和输入数组元素范围为 [-10000, 10000]，输入数组长度为 0 至 20，调用深度上限为 4，每个栈帧中每条语句最多访问 65 次。`no witness within bounds` 表示在这些限制内没有找到输入，不能证明目标不可达。

## 沿用原有标记

```bash
./analyze static examples/a5/BranchPointer.java
./analyze symbolic examples/b1/DeepCall.java --on-reach
./analyze symbolic examples/b2/ArrayIndex.java
```

使用 `import benchmark.internal.Benchmark;` 即可添加查询。编号使用整数常量。`Benchmark.alloc(id)` 为本方法中紧随其后的分配指定唯一正编号。`Benchmark.testSign(id, x)` 和 `Benchmark.test(id, ref)` 的结果按查询编号列在报告的 `Queries` 部分，请为查询分配互不重复的编号。

[examples](examples/) 保留原有 Java 示例。[docs](docs/) 中的课程文档记录原始算法要求和示例，运行方式以本页为准。Tai-e 的说明和许可见 [Tai-e/README.md](Tai-e/README.md)。
