# sa-proj

`sa-proj` 用 Tai-e 分析 Java 程序。核心模式 **`relational` 自动发现循环中多个变量之间的关系，再用这些关系验证 Java 断言**。例如，分析器可以先发现 `2*x <= y`，据此排除一个清零分支，进而证明 `z == 5*x`。

| 想回答的问题 | 模式 | 输出 |
| --- | --- | --- |
| 循环执行任意多次后，断言是否仍然成立？ | [relational](#快速开始) | 循环不变量、每轮精化结果、断言结论 |
| 哪组输入能执行到指定源码行？ | [symbolic](#symbolic) | 有界搜索找到的一组输入 |
| 整数可能为正、负还是零？引用可能指向哪些对象？ | [static](#static) | 符号集合、可能的分配点 |

[算法流程](#算法流程) · [如何解读报告](#如何解读报告) · [示例与对照实验](#示例与对照实验) · [分析自己的代码](#分析自己的代码) · [实现与测试](#实现与测试)

## 快速开始

需要 JDK 17（含 `javac`）、Python 3.8+ 和 Make。在项目根目录执行以下命令。首次构建时 Gradle Wrapper 会下载依赖，包括 Z3 本地库。

```bash
make build
./analyze relational examples/relational/Refine.java --rounds 2
```

[Refine.java](examples/relational/Refine.java) 中的 `coin()` 每次都可以返回任意布尔值。判断最后的断言能否成立，关键在于循环中是否可能执行 `z = 0`。

```java
int x = 0, y = 0, z = 0;
while (x < n) {
    x++;
    if (coin()) y += 2;
    else y += 3;

    if (y < x) z = 0;
    else z += 5;
}
assert z == 5 * x;
```

运行结果如下。

```text
Entry: <relational.Refine: void Refine(int)>
Semantics: mathematical integers, fresh call results, assertions enabled
Loop L8 [8]
  intervals: [x >= 0, y >= 0, z >= 0]
  round 1: paths=4/4, counterexamples=0, new=[2*x <= y, 3*x >= y, 5*x >= z]
  round 2: paths=2/4, counterexamples=0, new=[5*x == z]
Assert L16 [24]: PROVED
```

第一轮发现 `y` 至少是 `x` 的两倍。第二轮用这个关系排除了两条将 `z` 清零的路径，证明每当 `x` 增加 1，`z` 一定增加 5。

**证明范围**仅覆盖所选方法在数学整数语义下的执行。分析器忽略 Java 整数溢出，假设普通静态调用正常返回，并按启用状态处理断言。它不证明循环一定终止。

## 算法流程

对上面的 `while` 循环，**循环头**就是判断 `x < n` 的位置。**循环不变量**是每次到达这个位置都成立的条件。为了证明它，分析器要分别检查首次到达时的状态，以及执行一次循环体后返回循环头的每条路径（回边路径）。

下面的伪代码展示了一个循环的分析顺序。各步使用同一组循环头符号，`A` 表示目前已知的循环头条件。

```text
1  在控制流图中识别循环，合并外部入口，得到 initial 和 frame
2  符号执行一次循环体，保存回边路径和出口路径
3  A ← frame ∧ 从 initial 和回边推导的单变量区间
   最多重复 rounds 轮
4      用 A 筛选回边路径，枚举并验证线性模板
5      删除冗余关系，若没有新增关系则停止精化
       A ← A ∧ 本轮新增关系
6  复查 A，未通过时退回 frame
   将复查结果加入各条出口路径，继续分析并验证断言
```

`--rounds` 控制每个循环的**关系合成轮数**。分析器只提取一次循环体的符号转移，后续各轮复用这些公式。设为 0 时仍会提取路径、计算区间、复查不变量和验证断言。

### 1. 构建控制流图，区分首次进入和再次到达

[analyze](analyze) 用 `javac --release 17 -g` 编译源码。Tai-e 把字节码转换成中间表示（IR）。分析器根据顺序执行和跳转关系建立控制流图（CFG），按强连通分量的拓扑顺序处理程序。一个有环的分量对应一个待分析的循环。

分析器将从循环外部到达的各条路径用逻辑“或”合并，保留两组信息。

| 信息 | 用途 | Refine 中的含义 |
| --- | --- | --- |
| 首次入口条件 `initial` | 计算初值，检查候选关系在第一次到达时是否成立 | `x = y = z = 0` |
| 循环不修改的部分 `frame` | 保留外部路径条件和未改写变量的约束 | `n` 沿用入口符号，后续迭代不再要求 `x = y = z = 0` |

**限制**　每个循环必须只有一个入口位置。切断返回循环头的边后，剩余循环体必须无环。可以处理多个顺序循环，嵌套循环和多入口循环会报错。

### 2. 符号执行一次，提取所有回边路径和出口

为了描述任意一次迭代，分析器给循环中会被改写的变量分配新的循环头符号。每个符号状态记录**变量当前的表达式**和**到达这里必须满足的条件**。赋值更新表达式，分支分别加入条件及其否定。只有 Z3 确定条件不可满足时，才丢弃该路径。

用 `x, y, z` 表示循环头的值，`x', y', z'` 表示返回循环头时的值。Refine 中，四条回边路径都要求 `x < n`，且 `x' = x + 1`。第二个分支比较的是**更新后**的值。

| `coin()` | `y'` | 第二个分支条件 | `z'` |
| --- | --- | --- | --- |
| 真 | `y + 2` | `y + 2 < x + 1` | `0` |
| 真 | `y + 2` | `y + 2 >= x + 1` | `z + 5` |
| 假 | `y + 3` | `y + 3 < x + 1` | `0` |
| 假 | `y + 3` | `y + 3 >= x + 1` | `z + 5` |

出口 `x >= n` 单独保存，等循环不变量确定后再继续分析。这样也覆盖了 `n <= 0` 时直接退出的情况。

**限制**　分析范围是单个方法。普通静态调用每次产生独立的新符号，即使参数相同也不会推断返回值相等。布尔值用 0 和 1 表示。专用标记 `Benchmark.assume(p)` 只保留满足 `p` 的路径。每个 IR 位置最多保存 1024 条待处理路径，超出即中止分析。

### 3. 计算单变量区间

1. **初值**　用 Z3 在所有首次入口状态上分别求每个变量的最小值和最大值。有限边界还要通过独立查询，确认没有入口状态越界。
2. **扩大（widening）**　在当前区间约束下检查每条回边。若无法排除某个端点被越过的可能，就删除该端点，相当于放宽到无穷。重复检查，直到剩余端点都能保持。
3. **收窄（narrowing）**　将首次入口与扩大后的一步后继取并集，对缺失的端点再求一次界。例如从 0 开始的 `while (x < 10) x++` 可以恢复上界 10。

Refine 的三个变量都从 0 开始，更新可能使它们超过 0，但不会使它们变成负数。最终得到 `x >= 0`、`y >= 0`、`z >= 0`。

**限制**　只做一次收窄。区间分别记录每个变量的范围，因此仍允许 `x = 5, y = 0` 这样的组合。这个组合会让清零分支看起来可行，尽管实际执行到不了这里。

### 4. 枚举线性模板，用反例筛选候选

**模板**是需要跟踪的表达式，例如 `2*x - y`。分析器先检查这个表达式每一步如何变化，再结合首次入口的值推导关系。断言中的系数不会直接成为候选答案。

**候选生成**分为变量选择、[模板枚举](Tai-e/src/main/java/pku/relational/Template.java)和排序。

- 只选择在每条外部入口路径上都有值、且循环内有赋值的 IR 变量。Refine 选择 `x, y, z`，不选择只读的 `n`。少于 2 个或超过 8 个变量时跳过关系合成，保留区间分析。
- 每个模板包含 2 或 3 个变量。系数为绝对值不超过 5 的非零整数，三变量模板还要求系数绝对值之和不超过 7。首项系数为正，所有系数的最大公约数为 1，避免重复搜索相反数和等比例表达式。
- 优先尝试变量较少、系数绝对值之和较小的模板。先找守恒关系，再找两个单调方向。检查单调性时优先尝试在某个样本上变化量为零的模板。

**反例引导合成（CEGIS）** 在这组有限候选中搜索。每轮开始时固定当前循环头条件 `A`，用它排除不可能的回边路径，再执行以下步骤。

1. 从每条能求出模型的路径取一个具体样本，记录各变量的变化量。例如 `(Δx, Δy) = (1, 2)`。
2. 用样本淘汰违反目标性质的候选。对剩余候选计算所需的入口边界，跳过没有有限边界或已被现有事实蕴含的关系。
3. 固定候选系数，让 Z3 对每条剩余回边寻找违反性质的转移。以单调不增为例，查询 `A(X) ∧ 路径条件(X) ∧ f(X') > f(X)`，其中 `X'` 由该路径的更新表达式给出。
4. 若找到反例（SAT），拒绝候选并把这组变化量加入样本，供后续候选使用。若结果未知，跳过候选。只有所有路径都返回不可满足（UNSAT），才接受这个性质。

| 验证通过的性质 | 首次入口所需信息 | 循环头可保留的关系 |
| --- | --- | --- |
| 守恒，`f' = f` | 上下界相同，均为 `c` | `f = c` |
| 单调不减，`f' >= f` | 下界 `l` | `f >= l` |
| 单调不增，`f' <= f` | 上界 `u` | `f <= u` |

以 `f = 2*x - y` 为例，首次入口有 `f = 0`。当 `y` 增加 2 或 3 时，`f` 分别变化 0 或 −1。第二种变化足以淘汰“`f` 守恒”的猜想。验证单调不增时，两种更新都不可能使 `f` 增大，因此得到 `2*x - y <= 0`，报告显示为 `2*x <= y`。

**限制**　样本只能淘汰候选，证明依赖对全部剩余路径的检查。当前实现只利用守恒性和单调性传递入口边界，无法合成非线性模板，也不会为任意表达式反复求最优后继区间。

### 5. 用新关系精化下一轮

**同一轮的所有转移检查都使用轮初的条件。** 本轮已经接受的关系可用于跳过冗余候选。轮末再逐条检查新增关系，删除可由其余事实推出的项。保留下来的关系从下一轮起参与路径剪枝和转移验证。

| 阶段 | 为什么能得出这些结论 | 对 `z == 5*x` 的影响 |
| --- | --- | --- |
| 仅区间 | 只知道三个变量非负，无法排除清零路径 | `UNKNOWN` |
| 第 1 轮 | 4 条路径都保持 `2*x <= y`、`y <= 3*x` 和 `z <= 5*x`。清零时 `5*x - z` 可能增大 | 只能证明一个方向，仍为 `UNKNOWN` |
| 第 2 轮 | 已知 `y >= 2*x` 且 `x >= 0`，更新后有 `y' >= 2*x + 2 = 2*x' >= x'`。两条清零路径都被排除 | 剩余两条路径上 `5*x - z` 守恒，初值为 0，得到 `PROVED` |

**停止条件**　无新增关系或达到 `--rounds` 上限时停止。默认最多 3 轮，可设为 0 至 20。模板范围之外仍可能存在有用的关系。

### 6. 复查不变量，验证断言

分析器将推导出的关系合在一起，独立复查两个条件。

- **初始性**　所有首次入口状态都满足这些关系。
- **归纳性**　从满足这些关系的任意循环头状态出发，沿任意一条回边返回后仍满足这些关系。

如果任一检查未能通过，报告会显示 `induction check inconclusive, discarding inferred bounds`。分析器丢弃该循环推导的所有边界，仅保留 `frame`。此时不能把前面打印的 `intervals` 和 `new` 视为最终采用的结论。

最后，分析器把复查后的条件加到各条出口路径上，继续分析后续语句。它识别 javac 为 `assert` 生成的 `AssertionError` 失败块，检查是否有路径能到达那里。在 Refine 的出口，需要排除 `x >= n` 且 `z != 5*x` 的状态。第二轮得到的等式使这个条件不可满足。

**限制**　每次 Z3 查询的超时设置为 2 秒。求解结果未知时，分析器不会据此排除路径或接受候选。证明只覆盖 IR 中识别出的断言，建议使用普通的 `assert condition;`。

## 如何解读报告

| 字段 | 含义 |
| --- | --- |
| `Loop L8 [8]`、`Assert L16 [24]` | `L` 后是源码行号，方括号内是方法中的 IR 语句编号 |
| `intervals` | 合成前的单变量边界。未列出的方向没有已知有限边界 |
| `paths=2/4` | 最初提取 4 条回边路径，当前轮仍有 2 条无法排除。分母不含出口路径 |
| `counterexamples=2` | 本轮 Z3 为淘汰候选找到 2 个反例转移。计数不含初始样本，也不代表有 2 个断言失败 |
| `new=[...]` | 本轮新增并去冗余后的关系。此前轮次的关系仍保留 |
| `PROVED` | 在上述语义下，所有通往失败块的路径均已排除。断言位置本身不可达时也可能得到此结果 |
| `UNKNOWN` | 无法排除失败路径。可能有真实错误，也可能是抽象过粗或求解超时。工具不生成具体的断言失败轨迹 |
| `No assertion sites in IR` | 没有识别到断言失败块。源码中的断言可能已被编译器消除 |

断言按程序顺序分析，前一条断言失败的路径不会到达下一条。**退出码 0 仅表示分析顺利完成**，判断断言是否通过要读取每条 `Assert` 记录。

## 示例与对照实验

在同一份源码上改变精化轮数，可以复现第 5 步的三组结果。

```bash
./analyze relational examples/relational/Refine.java --rounds 0
./analyze relational examples/relational/Refine.java --rounds 1
./analyze relational examples/relational/Refine.java --rounds 2
```

其他示例可用 `./analyze relational examples/relational/Growth.java` 运行，替换末尾文件名即可。

| 示例 | 观察点 | 预期结果 |
| --- | --- | --- |
| [Growth.java](examples/relational/Growth.java) | 每次 `x` 加 1，`y` 加 2 或 3 | 仅区间为 `UNKNOWN`，第一轮得到 `2*x <= y <= 3*x`，断言通过 |
| [Count.java](examples/relational/Count.java) | 每次任务只增加成功或失败中的一个计数 | 自动发现三变量等式 `total == success + failed` |
| [Inputs.java](examples/relational/Inputs.java) | 每步读取新值，用 `assume` 约束 `0 <= a <= b <= 2*a` | 对 `x += a`、`y += a + b` 仍能证明增长上下界 |
| [Negative.java](examples/relational/Negative.java) | 把 Growth 的步长 3 改成 4 | `y <= 4*x` 可证，`y <= 3*x` 为 `UNKNOWN`。取 `n = 1` 且步长为 4 即可手工复现失败 |

## 分析自己的代码

```bash
./analyze relational path/to/Counter.java --method count
./analyze relational path/to/src --entry org.example.Counter --method count -o output/report.txt
./analyze --help
```

- 单文件模式根据编译结果和文件名推断类名。若入口类名与文件名不一致，请用 `--entry` 指定完整类名。目录模式递归编译其中的 Java 文件，必须指定 `--entry`。
- 编译时可使用 JDK 标准库、同批源码和[标记库](support/benchmark/)。工具不自动解析目标项目的 Maven 或 Gradle 依赖。
- 三种模式都在临时目录中编译和分析字节码，不运行目标程序。默认报告写到标准输出，`-o` 指定文件，`-v` 将 Tai-e 日志写到标准错误。参数、编译或分析失败时退出码非零。

### relational 的输入要求

| 项目 | 支持范围与注意事项 |
| --- | --- |
| 入口 | 唯一匹配的非 native 静态方法，参数为 `int` 或 `boolean`。省略 `--method` 时默认查找与类同名的方法 |
| 局部运算 | 赋值、加减、取负、与常数相乘、比较和条件分支。不支持变量之间的乘法、除法和取模 |
| 控制流 | 单层循环和多个顺序循环。不支持嵌套循环或异常处理 |
| 静态调用 | 假设调用正常返回且不修改调用者局部变量。若使用返回值，结果须为整数或布尔值。需要约束输入时可参考 [Inputs.java](examples/relational/Inputs.java) 中的 `Benchmark.assume` |
| 堆与对象 | 不支持数组、对象操作、实例调用和一般字段访问。遇到不支持的可达 IR 会报错 |

## 其他分析模式

### static

```bash
./analyze static examples/demo/Branches.java
```

[CombinedAnalysis](Tai-e/src/main/java/pku/CombinedAnalysis.java) 先为对象和数组的分配点编号，再交替运行指针分析和整数符号分析。指针信息决定字段读写可能涉及的对象，符号信息帮助筛选可达语句和数组下标范围。两者及相关的堆信息稳定后，合并各调用上下文的结果。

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

```bash
./analyze symbolic examples/demo/Branches.java --method choose --line 21
```

[SymbolicExecution](Tai-e/src/main/java/pku/SymbolicExecution.java) 深度优先探索路径，用 SMT 排除不可行分支，并从满足路径条件的模型中提取输入。在 [Branches.java](examples/demo/Branches.java#L21) 中，只有 `x == 42` 时才能到达第 21 行，因此报告包含 `L21: (42)`。省略 `--line 21` 可分别为两个返回位置求解。

入口为无重载的静态方法，参数支持 `int` 和 `int[]`。`--method` 省略时使用类的简单名称。输出括号内按形参顺序列出一组输入。

1. 指定 `--line N` 时，目标是入口方法内映射到该源码行的任意 IR 语句。请选择可执行的行。
2. 未指定行号时，优先查找入口及其调用的静态方法中的 `Benchmark.reach(id)`。
3. 如果未发现标记，则为入口方法的各个返回位置求解。

默认要求路径命中目标且入口正常返回。加上 `--on-reach` 后只要求路径到达目标。支持整数加减乘、取负、条件跳转、循环、静态调用和一维整数数组。计算使用数学整数，不模拟 Java 整数溢出。整数输入和输入数组元素范围为 [-10000, 10000]，输入数组长度为 0 至 20，调用深度上限为 4，每个栈帧中每条语句最多访问 65 次。`no witness within bounds` 表示在这些限制内没有找到输入，不能证明目标不可达。

### 沿用原有标记

```bash
./analyze static examples/a5/BranchPointer.java
./analyze symbolic examples/b1/DeepCall.java --on-reach
./analyze symbolic examples/b2/ArrayIndex.java
```

使用 `import benchmark.internal.Benchmark;` 即可添加查询。编号使用整数常量。`Benchmark.alloc(id)` 为本方法中紧随其后的分配指定唯一正编号。`Benchmark.testSign(id, x)` 和 `Benchmark.test(id, ref)` 的结果按查询编号列在报告的 `Queries` 部分，请为查询分配互不重复的编号。

## 实现与测试

| 想了解的实现细节 | 代码入口 |
| --- | --- |
| 方法选择、Z3 初始化、报告写入 | [RelationalAnalysis.analyze](Tai-e/src/main/java/pku/relational/RelationalAnalysis.java) |
| 循环划分、路径分叉、入口合并、断言识别 | [SymbolicPaths.loop 和 step](Tai-e/src/main/java/pku/relational/SymbolicPaths.java)、[State](Tai-e/src/main/java/pku/relational/State.java) |
| 区间扩大与收窄、候选验证、多轮精化、归纳性复查 | [Invariants.intervals、Search、refine 和 infer](Tai-e/src/main/java/pku/relational/Invariants.java) |
| 模板枚举、系数约束、关系显示 | [Template](Tai-e/src/main/java/pku/relational/Template.java) |
| Z3 查询、求最小值和超时设置 | [Smt](Tai-e/src/main/java/pku/relational/Smt.java) |

修改分析器后运行 `make build`。`make check` 会重新构建并执行 [CLI 冒烟测试](tests/smoke.py)和[关系分析回归测试](tests/relational.py)。已有构建时，可用 `python3 tests/relational.py` 单独检查五个示例、顺序循环、循环内断言和不支持的嵌套循环。`make smt-check` 可单独验证 Z3。

[关系分析实验说明](docs/relational.md) 汇总了复现命令。[docs](docs/) 中的课程文档记录原始算法要求和示例，运行方式以本页为准。Tai-e 的说明和许可见 [Tai-e/README.md](Tai-e/README.md)。
