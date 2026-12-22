# 关系分析实验指南

[返回首页](../README.md) · [项目报告](../report.md) · [分析自己的代码](#分析自己的代码) · [如何解读输出](#如何解读输出)

在 `sa-proj` 目录运行 `make build`。分析器沿用 Tai-e 的 Java 前端和项目已有的 Z3 依赖。分析器直接调用 Z3 Java API 做整数优化、模型求值和候选验证。无需另装 Python 求解器。

## 核心实验　断言已经给了关系，为什么还需要合成

第一步用 [Growth](../examples/relational/Growth.java) 检查断言能否直接用于归纳。第二步用 [Refine](../examples/relational/Refine.java) 分别去掉辅助合成和回边守卫。第三步用 [BatchIndex](../examples/relational/BatchIndex.java) 检查目标与辅助不变量是否能相互补充。

```bash
for example in Growth Refine BatchIndex; do
    file="examples/relational/$example.java"
    ./analyze relational "$file" --domain assert
    ./analyze relational "$file" --domain synth
    ./analyze relational "$file" --domain guided --forget-guards
    ./analyze relational "$file" --domain guided
done
```

- Growth 的两个比较都能保持。默认模式显示 `exits=covered`，不会进入全量枚举。
- Refine 的 `z == 5*x` 在首次入口成立，独自做归纳时允许 `x=2, y=0, z=10` 这样的前态。查看 `guard` 行，默认策略从清零守卫产生候选 `y + 2 >= x + 1`，验证后排除这个前态。去掉守卫后，任意状态都允许清零，辅助关系无法使清零转移消失。
- BatchIndex 的每条记录新增 2 或 3 字节，索引条目固定占 8 字节。处理至少 4 条记录后，若总字节数低于记录数加 4，就会清零索引。目标是 `indexBytes == 8*records`。

### BatchIndex 的证明

记更新后的记录数为 `r'`，更新后的字节数为 `b'`。从 0 开始，每次 `r` 加 1、`b` 至少加 2，因此 `b >= 2*r` 在循环头成立，更新后仍有 `b' >= 2*r'`。清零路径要求同时满足

```text
r' >= 4
b' < r' + 4
```

第一项推出 `2*r' >= r' + 4`，与字节数下界合用就能排除第二项。因此每步索引恰好增长 8 字节。这里有三处独立的信息来源。

| 信息来源 | 贡献 | 移除后的结果 |
| --- | --- | --- |
| 断言中的目标比较 | 直接提出系数 8 | 独立枚举只能用绝对值不超过 5 的系数，虽能排除清零，仍得到 UNKNOWN |
| 合成 | 找到既未写在断言中、也未直接出现在守卫中的增长下界 | 只有目标等式时，抽象前态 `records=3, bytes=0, indexBytes=24` 可以清零，得到 UNKNOWN |
| 回边路径条件 | 将更新后的增长下界与两个守卫合用 | 即使得到增长下界，无条件允许清零也会得到 UNKNOWN |

只排除单个反例有时还不够。例如 `records <= bytes` 能排除上面的前态，但仍允许 `records=3, bytes=3`。直接从守卫生成的候选在本例中也不够强。分析器回到原反例，第一次得到 `records <= bytes`，第二次得到 `2*records <= bytes`。观察 `helper` 和 `local` 行，断言得到 PROVED，整个过程不需要全局枚举。

### 如何解释差异

`assert` 和 `guided` 都先算区间。前者只额外验证断言提供的候选，后者可继续寻找辅助不变量。两者的差异衡量这份实现中辅助搜索的贡献。`synth` 和 `guided` 的时间差还包含预览、提前结束、定向搜索等变化，不能把全部收益归给某一个优化。`--forget-guards` 保留原有更新、入口和出口检查，删除提取后的回边守卫，包括循环条件、分支和 `assume` 约束。它比较保留与遗忘路径信息的精度，两组都执行符号路径提取。

## 局部合成实验　超过 8 个循环变量

```bash
./analyze relational examples/relational/ReplicaAudit.java --domain assert
./analyze relational examples/relational/ReplicaAudit.java --domain synth
./analyze relational examples/relational/ReplicaAudit.java --domain guided
```

[ReplicaAudit](../examples/relational/ReplicaAudit.java) 有 10 个循环变量。索引正常增长依赖的是前一轮保存的两个快照相等。单看索引断言无法获得这个关系。独立枚举需要展开全部循环变量，会触发全局枚举上限。默认模式可以沿回边赋值从 `savedPrimary, savedReplica` 找到 `primary, replica`，在这四个变量上先验证二元等式。

1. 两个副本初始值相同，每步都增加同一个 `count`，所以 `primary == replica`。
2. 两个快照初始值相同，更新时分别读取上述两个相等的值，所以 `savedPrimary == savedReplica`。
3. 清零条件不可满足，每批索引增加 8 字节。两个断言都得到 PROVED。

`--rounds 0` 只求区间。正数轮次分别限制依赖扩展的等式与完整局部语法阶段，以及全局枚举。守卫候选最多重试 3 次，连续排除反例与依赖扩展共用独立的局部搜索预算。详见[算法流程](../report.md#算法流程)与[局部搜索优化实验](../report.md#局部搜索优化前后的耗时与查询次数)。

## 独立枚举实验一　把非负性和单调性分开

[Window](../examples/relational/Window.java) 记录已发送和已确认的消息数，令 `d = sent - ack`。空窗口可以发送，满窗口可以确认，因此 `d` 既会增加也会减少。验证目标是每次回到循环头时 `d` 和 `3 - d` 都非负。

```bash
./analyze relational examples/relational/Window.java --domain interval
./analyze relational examples/relational/Window.java --domain octagon
./analyze relational examples/relational/Window.java --domain unit --rounds 1
./analyze relational examples/relational/Window.java --domain synth --rounds 1
```

| 模式 | 关键事实 | 断言 |
| --- | --- | --- |
| interval | `sent >= 0`、`ack >= 0` | UNKNOWN |
| octagon | 还得到 `sent >= ack`，未恢复差值的上界 | UNKNOWN |
| unit、synth | `sent >= ack`、`sent <= ack + 3` | PROVED |

固定八边形分析和 unit 都能写出目标关系。区别在于寻找边界的方法。首次发送就能违反初始上界 0，扩大时会删去它。此后，如果允许循环头满足 `d = 100`，尝试发送会使窗口保持不变，一步后继仍有 `d = 100`。这个推理适用于任意大的差值，一次收窄无法恢复上界。

合成器尝试上界 3 时会在前态假设 `d <= 3`。对发送路径，`d < 3` 保证 `d + 1 <= 3`。确认路径使差值减小，不操作的路径直接沿用前态上界。下界 0 也可以独立归纳。如果将确认守卫误写为 `ack <= sent`，前态 `d = 0` 就能走到 `d' = -1`，下界验证会失败。

## 独立枚举实验二　从初值以外找常数

```bash
./analyze relational examples/relational/Retries.java --domain synth --rounds 0
./analyze relational examples/relational/Retries.java --domain synth --rounds 1
```

[Retries](../examples/relational/Retries.java) 从 0 开始，每步可能清零、递增或保持。区间只得到 `retries >= 0`。尝试上界 0、1、2 时，各有一个从上界递增到上界加 1 的反例。上界 3 可以保持，第一轮出现 `new=[retries <= 3]`，断言从 UNKNOWN 变为 PROVED。反例计数可能少于被排除的候选数，因为初始样本和其他查询的反例都可复用。

把守卫和断言的限制从 3 改为 33 时，`synth` 会得到 UNKNOWN，`guided` 则会直接验证上界 33。枚举只覆盖 `[-32, 32]` 和对应的精确入口端点。反过来，若 `x = 0, y = 101` 并始终同步执行 `x++, y += 2`，入口就能直接提供 `y - 2*x == 101`。两个边界情况都在[回归测试](../tests/relational.py)中检查。

## 扩大模板范围和增加轮数

```bash
./analyze relational examples/relational/Growth.java --domain synth --rounds 0
./analyze relational examples/relational/Growth.java --domain synth
./analyze relational examples/relational/Count.java --domain synth
./analyze relational examples/relational/Inputs.java --domain synth
./analyze relational examples/relational/Refine.java --domain synth --rounds 1
./analyze relational examples/relational/Refine.java --domain synth --rounds 2
./analyze relational examples/relational/Negative.java --domain synth
```

| 示例 | 观察点 | 预期结果 |
| --- | --- | --- |
| [Growth](../examples/relational/Growth.java) | 两种更新步长 | 区间模式无法证明，第一轮得到 `2*x <= y` 和 `3*x >= y` |
| [Count](../examples/relational/Count.java) | 三个计数器 | `total == success + failed` |
| [Inputs](../examples/relational/Inputs.java) | 用 `assume` 约束每次黑盒调用的结果 | 由 `0 <= a <= b <= 2*a` 推得 `2*x <= y <= 3*x` |
| [Refine](../examples/relational/Refine.java) | 一轮和两轮的区别 | 第一轮得到增长上下界，第二轮证明 `z == 5*x` |
| [Negative](../examples/relational/Negative.java) | 一个可失败的断言 | 步长改为 2 或 4 后，能证明 `y <= 4*x`，对 `y <= 3*x` 报告 UNKNOWN |

`--rounds` 接受 0 到 20，控制单切分点的合成轮数或多切分点的模板精化轮数。0 只计算区间。每一轮的 `paths` 表示在当前不变量下仍需考虑的回边路径数和初始符号回边路径总数。`counterexamples` 统计求解器为排除候选模板找到的反例转移，未计入每条路径的初始样本。`new` 列出这一轮新增的关系。用 `-o output/report.txt` 保存报告。

`Assert L16 [24]` 对应第 16 行、第 24 号 IR 语句的断言失败块。PROVED 表示所有通往失败块的路径都不可满足，断言位置不可达时也会成立。UNKNOWN 可能来自真实错误、抽象精度不足或求解器未能判定。分析器不会将抽象状态里的可行模型当作真实反例。断言按顺序执行，较早的断言失败后不再继续。断言结论写在报告中，进程退出码只表示分析是否顺利完成。

## 独立枚举的算法

默认模式先执行[断言提取与辅助关系搜索](../report.md#单切分点的归纳证明)。以下第 3 至 5 步描述 `synth` 的完整枚举过程，当目标仍未解决且循环变量不超过 8 个时，`guided` 也会调用它。

1. [SymbolicPaths](../Tai-e/src/main/java/pku/relational/SymbolicPaths.java) 从 Tai-e IR 构建控制流图，按强连通分量的拓扑顺序分析。为每个有环分量选出覆盖所有环的切分点。从各切分点执行到下一个切分点或出口，保存路径条件和更新表达式。多个切分点时使用下节的逐模板区间传播。只有一个切分点时，下面的步骤复用同一组回边公式。
2. [Invariants](../Tai-e/src/main/java/pku/relational/Invariants.java) 求每个循环变量在所有入口上的上下界。若某条可行回边会越过某个端点，就把这个端点放宽到无穷，迭代至稳定。再用入口与一步后继的并集做一次收窄。例如 `while (x < 10) x++` 可以恢复上界 10。
3. [Template](../Tai-e/src/main/java/pku/relational/Template.java) 与 Invariants 枚举一至三变量线性表达式。每个非零整数系数绝对值至多 5，三变量的绝对值之和至多 7。首项为正，系数最大公约数为 1。对所有首次入口求界，优先验证入口固定的等式，然后按从强到弱的顺序尝试能包含全部入口的上下界。
4. 对候选 `P`，检查 `A(X) ∧ P(X) ∧ T(X,X') ∧ ¬P(X')`。其中 `A` 是轮初已知条件，`T` 是一条带守卫的更新。每对模型中的前后状态都能筛掉一批候选。仅当全部回边的查询都不可满足时才接受。系数由程序枚举，求解器验证已选定的候选。
5. 去除冗余后，新事实加入下一轮的 `A`，前一轮的样本清空。没有新增事实或达到轮数上限时停止。最后独立复查整个合取式的初始性和归纳性。复查未通过时丢弃推导的边界，改用区间工作队列分析该分量。
6. 将最终循环头条件与出口路径合取后继续分析。断言通过检查 javac 生成的 `AssertionError` 失败块来验证，分析过程无需运行目标程序。

## 嵌套循环与多入口循环

```bash
./analyze relational examples/relational/NestedSync.java --domain interval
./analyze relational examples/relational/NestedSync.java --domain synth
./analyze relational examples/relational/NestedSync.java
```

[NestedSync](../examples/relational/NestedSync.java) 的内层循环让 `y` 追上 `x`。仅用区间时最后的等式为 `UNKNOWN`，独立生成候选的 `synth` 和使用断言提示的 `guided` 均为 `PROVED`。一次默认运行的报告如下。

```text
Loop L6 [4] cutpoints=[4, 6], entries=1
  cutpoint bounds, statements=5, steps=23
  template round 1: visits=1, queries=23
  cutpoint [4] template intervals: [(x - y) in [0, 0]]
  cutpoint [6] template intervals: [(x - y) in [0, 1]]
Assert L10 [12]: PROVED
```

这里仅追踪了一个额外表达式 `P = x - y`。外层头的区间为 `[0, 0]`。`x++` 后 P 变为 1，内层每次在 `P > 0` 时执行 `y++`，使 P 减一。内层头因此为 `[0, 1]`。退出时还满足 `P <= 0`，所以返回外层时 P 恢复为 0。详见[工作队列、扩大与收窄](../report.md#多个切分点之间的模板区间传播)。

### 多切分点的两轮精化

```bash
./analyze relational examples/relational/NestedRefine.java --rounds 1
./analyze relational examples/relational/NestedRefine.java --rounds 2
```

[NestedRefine](../examples/relational/NestedRefine.java) 在内层退出后判断 `y > x`。若为真就清零 `z`，否则将 `z` 加 7。第一轮追踪各表达式时只能用轮初已知的区间。即使同轮发现了 `y - x` 的边界，它也要等到复查通过后才会用于其他表达式。

| 外层循环头 | 第一轮 | 第二轮 |
| --- | --- | --- |
| `y - x` | `[0, 0]` | 保留 |
| `z - 7*x` | `[-∞, 0]` | `[0, 0]` |
| `assert z == 7*x` | UNKNOWN | PROVED |

第二轮利用内层头的 `y - x ∈ [-1, 0]` 排除清零路径。一次运行中，第一轮在 74 个模板后触发查询预算，第二轮只需重试目标表达式。访问数会随运行环境变化。预算检查发生在模板之间，已经得到的结果仍需验证。

### 多入口

[双入口测试](../tests/Irreducible.java) 在 Tai-e IR 中把一条外部跳转直接指向 `y++`，跳过首次条件判断和 `x++`。正常路径以 `x = y = 0` 进入循环头，第二条路径以 `x = 6, y = 5` 进入循环体。同一表达式 `y - x` 在循环头为 `[0, 0]`，在第二入口为 `[-1, -1]`。出口处能证明 `x == y`，同时保留 `x = 4` 和 `x = 6` 两种可能。运行 `python3 tests/relational.py` 可复现。

## 语义和限制

- 入口须是无歧义的静态方法，参数支持 `int`、`boolean`。支持局部标量、加减、取负、常数乘法、比较、分支、`switch` 和任意形状的循环。单切分点枚举使用循环中有定义、且在每条外部入口路径都已有值的变量。多切分点允许局部变量在分量内首次赋值，进入时缺失的值保持无约束。
- 按数学整数解释 IR，忽略 Java 溢出。有异常处理表时，整方法改用区间分析，把每条受保护语句的执行前状态传播到所有覆盖它的处理器，可能引入额外路径。javac 和 Tai-e 可能先折叠常量、消除变量或断言。请使用普通的 `assert condition;`，报告只覆盖 IR 中保留的断言失败块。
- 对普通静态调用不进入被调方法，正常返回时不修改调用者的其他局部变量，整数和布尔返回值均视为任意值。`import static benchmark.internal.Benchmark.assume;` 引入专用标记，`assume(condition)` 只保留条件成立的路径。该约定仅用于关系分析。
- 分量内提取符号路径遇到不支持的 IR 时，对该分量做区间分析。分量外遇到此类语句时，从方法入口重算。区间运算能估计有限区间的乘积，除法、取模、数组和一般字段读取等未知结果会清除目标变量的旧区间。不建模堆。该模式不证明终止性。
- 正式符号执行在每个位置最多保存 1024 条路径，超限则按[所在范围回退](../report.md#区间传播和回退)。超过 8 个循环变量只跳过全局枚举。`guided` 仍能验证断言和守卫候选，单切分点时还可做局部合成。单次 SMT 查询超时设为 2 秒，未知结果不能用于证明。大程序仍可能因路径数量或模板数量而变慢。

更多例子见[能力边界](../report.md#能力边界)，包括超出系数范围的关系、奇偶性和依赖分支的增长率。

运行 `make check` 可执行 CLI 冒烟测试和[关系分析回归测试](../tests/relational.py)。已构建时可单独运行 `python3 tests/relational.py`。

## 分析自己的代码

```bash
./analyze relational path/to/Counter.java --method count
./analyze relational path/to/src --entry org.example.Counter --method count -o output/report.txt
./analyze --help
```

- 单文件模式根据编译结果和文件名推断类名。若入口类名与文件名不一致，请用 `--entry` 指定完整类名。目录模式递归编译其中的 Java 文件，必须指定 `--entry`。
- 编译时可使用 JDK 标准库、同批源码和[`Benchmark.assume`](../support/benchmark/internal/Benchmark.java)。工具不自动解析目标项目的 Maven 或 Gradle 依赖。
- 工具在临时目录中编译和分析字节码，不运行目标程序。默认报告写到标准输出，`-o` 指定文件，`-v` 将 Tai-e 日志写到标准错误。参数、编译或分析失败时退出码非零。

## 如何解读输出

| 字段 | 含义 |
| --- | --- |
| `Loop L8 [8]`、`Assert L16 [24]` | `L` 后是源码行号，方括号内是方法中的 IR 语句编号 |
| `cutpoints`、`entries` | 切分点的 IR 编号和外部入口位置数。多个入口可以指向同一个分量 |
| `cutpoint bounds` | 分量内逐语句传播的区间，用作多点归纳的已知条件 |
| `template round` | 多切分点的轮次、已处理模板数、搜索阶段的 SMT 查询数和预算状态 |
| `cutpoint [6] template intervals` | 复查通过后，该点本轮新增的模板区间，最多显示六项 |
| `interval fallback` | 区间回退的原因和范围。`statements` 是区域内语句数，`steps` 是工作队列取出语句的总次数 |
| `exit [19] intervals` | 局部回退到达 IR 位置 19 时已知的具名变量区间 |
| `intervals` | 合成前的单变量边界。未列出的方向没有已知有限边界 |
| `octagon` | 固定模板模式的单变量及双变量边界，不进入合成轮次 |
| `assert candidates` | 从断言失败边提取的比较和等式的两侧弱化 |
| `assert: inductive` | 通过入口和归纳检查的断言候选。可由已知关系推出的项会省略 |
| `exits=covered` / `unresolved` | 预览的失败路径已全部排除，或仍未解决。最终结论以 `Assert` 行为准 |
| `guard: inductive=...` | 加入失败路径中的比较后，足以完成证明的新增关系。若显示 `retaining original goal`，则回到原反例 |
| `dependencies: new=...` | 沿回边赋值扩展变量集合后得到的新关系 |
| `local: visits=..., queries=...` | 定向搜索和依赖扩展的访问及查询计数。若耗尽预算，括号中说明触发条件 |
| `global enumeration skipped` | 循环变量数超过 8，只跳过全局枚举，已证事实仍参与最终复查 |
| `helper: ... excludes ...` | 新验证的辅助关系及其排除的归纳反例前态 |
| `paths=2/4` | 最初提取 4 条回边路径，当前轮仍有 2 条无法排除。分母不含出口路径 |
| `counterexamples=2` | 本轮 Z3 为淘汰候选找到 2 个反例转移。计数不含初始样本，也不代表有 2 个断言失败 |
| `new=[...]` | 本轮新增并去冗余后的关系。此前轮次的关系仍保留 |
| `PROVED` | 在上述语义下，所有通往失败块的路径均已排除。断言位置本身不可达时也可能得到此结果 |
| `UNKNOWN` | 无法排除失败路径。可能有真实错误，也可能是抽象过粗或求解超时。工具不生成具体的断言失败轨迹 |
| `No assertion sites in IR` | 没有识别到断言失败块。源码中的断言可能已被编译器消除 |

断言按程序顺序分析，断言失败会抛出 `AssertionError`，没有异常处理器时该路径在这里结束。判断断言是否通过需要读取每条 `Assert` 记录。
