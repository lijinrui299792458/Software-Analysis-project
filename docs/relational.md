# 用符号执行和程序合成推导循环不变量

在 `sa-proj` 目录运行 `make build`。分析器沿用 Tai-e 的 Java 前端和项目已有的 Z3 依赖。新增模块直接调用 Z3 Java API，以便使用整数优化和模型求值。无需另装 Python 求解器。

## 复现实验

```bash
./analyze relational examples/relational/Growth.java --rounds 0
./analyze relational examples/relational/Growth.java
./analyze relational examples/relational/Count.java
./analyze relational examples/relational/Inputs.java
./analyze relational examples/relational/Refine.java --rounds 2
./analyze relational examples/relational/Negative.java
```

| 示例 | 观察点 | 预期结果 |
| --- | --- | --- |
| [Growth](../examples/relational/Growth.java) | 两种更新步长 | 区间模式无法证明，第一轮得到 `2*x <= y` 和 `3*x >= y` |
| [Count](../examples/relational/Count.java) | 三个计数器 | `total == success + failed` |
| [Inputs](../examples/relational/Inputs.java) | 用 `assume` 约束每次黑盒调用的结果 | 由 `0 <= a <= b <= 2*a` 推得 `2*x <= y <= 3*x` |
| [Refine](../examples/relational/Refine.java) | 一轮和两轮的区别 | 第一轮得到增长上下界，第二轮证明 `z == 5*x` |
| [Negative](../examples/relational/Negative.java) | 一个可失败的断言 | 步长改为 2 或 4 后，能证明 `y <= 4*x`，对 `y <= 3*x` 报告 UNKNOWN |

`--rounds` 接受 0 到 20，控制每个循环最多执行多少轮合成。0 只计算区间。每一轮的 `paths` 表示在当前不变量下仍需考虑的回边路径数和初始符号回边路径总数。`counterexamples` 统计求解器为排除候选模板找到的反例转移，未计入每条路径的初始样本。`new` 列出这一轮新增的关系。用 `-o output/report.txt` 保存报告。

`Assert L16 [24]` 对应第 16 行、第 24 号 IR 语句的断言失败块。PROVED 表示所有通往失败块的路径都不可满足，断言位置不可达时也会成立。UNKNOWN 可能来自真实错误、抽象精度不足或求解器未能判定。分析器不会将抽象状态里的可行模型当作真实反例。断言按顺序执行，较早的断言失败后不再继续。断言结论写在报告中，进程退出码只表示分析是否顺利完成。

## 算法

1. [SymbolicPaths](../Tai-e/src/main/java/pku/relational/SymbolicPaths.java) 从 Tai-e IR 构建控制流图，按强连通分量的拓扑顺序分析。把循环头作为切分点，先合并从外部到达的状态，再用新的循环头符号执行一次循环体。每条回边保存路径条件和更新表达式，出口单独保留。多轮精化复用同一组公式。
2. [Invariants](../Tai-e/src/main/java/pku/relational/Invariants.java) 求每个循环变量在所有入口上的上下界。若某条可行回边会越过某个端点，就把这个端点放宽到无穷，迭代至稳定。再用入口与一步后继的并集做一次收窄。例如 `while (x < 10) x++` 可以恢复上界 10。
3. [Template](../Tai-e/src/main/java/pku/relational/Template.java) 生成二或三变量线性表达式。系数取非零整数，绝对值至多 5，三变量的绝对值之和至多 7。首项为正，系数最大公约数为 1。常数项由入口处求出的边界表示。
4. 在有限语法上做反例引导合成（CEGIS）。从可行路径的模型取得变化量样本，先检查守恒，再检查单调方向。样本只用于淘汰候选。对留下的表达式 `f`，逐条询问是否存在满足当前不变量和路径约束、却违反变化规律的状态。例如，验证单调不减时查询 `A(X) ∧ T(X,X') ∧ f(X') < f(X)`。可满足时加入新样本，结果未知时跳过，全部不可满足才接受。
5. 若入口有 `f >= l` 且每一步都单调不减，则每次到达循环头都有 `f >= l`。单调不增对应上界，守恒可保留两端。对每轮新关系做蕴含检查，剔除冗余。下一轮以加强后的循环头条件重新检查路径和候选。最后独立复查整个合取式的初始性和归纳性。复查未通过时丢弃推导的边界。
6. 将最终循环头条件与出口路径合取后继续分析。断言通过检查 javac 生成的 `AssertionError` 失败块来验证，分析过程无需运行目标程序。

## 语义和限制

- 入口须是无歧义的静态方法，参数支持 `int`、`boolean`。支持局部标量、加减、取负、常数乘法、比较、分支、单层循环和顺序循环。模板只在循环内有定义、且在每条外部入口路径都已有值的变量上合成。
- 按数学整数解释 IR，忽略 Java 溢出与异常。javac 和 Tai-e 可能先折叠常量、消除变量或断言。请使用普通的 `assert condition;`，报告只覆盖 IR 中保留的断言失败块。
- 对普通静态调用不进入被调方法，每次返回新的任意整数或布尔值。约定调用正常返回且不修改调用者局部状态。`import static benchmark.internal.Benchmark.assume;` 引入专用标记，`assume(condition)` 只保留条件成立的路径。该约定仅用于关系分析。
- 不处理嵌套循环、数组、对象、一般字段访问、异常处理、除法、取模及变量之间的乘法。遇到不支持的可达 IR 会报错。该模式不证明终止性。
- 每个位置最多保存 1024 条路径，超出则中止。循环变量超过 8 个时只保留区间分析。单次 SMT 查询超时设为 2 秒，未知结果不能用于证明。大程序仍可能因路径数量或模板数量而变慢。

运行 `make check` 可执行原有 CLI 冒烟测试和[关系分析回归测试](../tests/relational.py)。已构建时可单独运行 `python3 tests/relational.py`。
