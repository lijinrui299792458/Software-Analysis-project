# Guided 优化前后实测

参考版本 `b83ab65` 和优化版本 `5f61db0` 使用相同的 Tai-e、Z3、JDK 和 IR。测量时仅修改了旧版关系分析源码的包名，以便两个版本在同一个 JVM 内运行。每例单独创建和关闭求解器上下文。每轮随机交错运行两个版本，先预热一轮，再测量三轮。取每个用例的耗时、查询次数中位数再求和。计时排除编译、IR 构建和 JVM 启动。44 个方法的结论在三次测量间稳定，所有配置都没有误证负例。测试输入见 [Loops.java](../Loops.java) 和 [Stress.java](../Stress.java)。

| 用例 | 旧版耗时 | 新版耗时 | 耗时降低 | 旧版查询 | 新版查询 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 25 条真断言 | 1.528 s | 0.824 s | 46.1% | 4,153 | 2,427 |
| 5 条假断言 | 1.153 s | 1.231 s | -6.8% | 3,690 | 3,659 |
| 原有 30 例 | 2.680 s | 2.055 s | 23.3% | 7,843 | 6,086 |

## 原有用例

| 用例 | 旧版结论 | 新版结论 | 旧版 ms | 新版 ms | 旧版查询 | 新版查询 |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| badGuard | UNKNOWN | UNKNOWN | 479.1 | 631.9 | 1,385 | 1,626 |
| badLedger | UNKNOWN | UNKNOWN | 333.7 | 280.0 | 1,055 | 863 |
| badQueue | UNKNOWN | UNKNOWN | 129.0 | 120.5 | 520 | 485 |
| badRate | UNKNOWN | UNKNOWN | 188.4 | 174.6 | 638 | 594 |
| badZeroTrip | UNKNOWN | UNKNOWN | 22.7 | 24.2 | 92 | 91 |
| boundsDrain | PROVED | PROVED | 13.1 | 12.5 | 28 | 28 |
| boundsFill | PROVED | PROVED | 11.8 | 13.6 | 28 | 28 |
| boundsPhases | PROVED | PROVED | 19.6 | 21.2 | 54 | 52 |
| boundsRetry | PROVED | PROVED | 13.4 | 14.8 | 46 | 46 |
| ledgerInventory | PROVED | PROVED | 29.8 | 30.0 | 78 | 78 |
| ledgerOverhead | PROVED | PROVED | 26.7 | 23.8 | 66 | 66 |
| ledgerPartition | PROVED | PROVED | 24.0 | 22.1 | 63 | 63 |
| ledgerWeights | PROVED | PROVED | 23.0 | 25.3 | 63 | 63 |
| limitChoice | UNKNOWN | UNKNOWN | 188.3 | 187.4 | 623 | 595 |
| limitParity | UNKNOWN | UNKNOWN | 24.1 | 23.6 | 93 | 92 |
| limitWide | PROVED | PROVED | 16.3 | 18.6 | 42 | 42 |
| pairFilter | PROVED | PROVED | 16.1 | 19.6 | 43 | 43 |
| pairOffset | PROVED | PROVED | 16.6 | 16.4 | 42 | 42 |
| pairQueue | PROVED | PROVED | 21.8 | 23.3 | 61 | 61 |
| pairReset | PROVED | PROVED | 22.3 | 21.0 | 54 | 54 |
| pairTransfer | PROVED | PROVED | 28.6 | 26.2 | 87 | 87 |
| rateBatches | PROVED | PROVED | 20.1 | 19.9 | 53 | 53 |
| rateFrames | PROVED | PROVED | 17.3 | 17.1 | 42 | 42 |
| ratePackets | PROVED | PROVED | 19.8 | 22.1 | 52 | 52 |
| rateResample | PROVED | PROVED | 21.0 | 16.8 | 42 | 42 |
| rateTwoPass | PROVED | PROVED | 79.3 | 61.8 | 231 | 187 |
| refineAudit | PROVED | PROVED | 40.9 | 36.6 | 121 | 113 |
| refineBudget | PROVED | PROVED | 38.9 | 45.2 | 117 | 145 |
| refineChain | PROVED | PROVED | 768.2 | 76.3 | 1,944 | 261 |
| refineMirror | PROVED | PROVED | 26.6 | 29.0 | 80 | 92 |

## 8 变量压力测试

| 用例 | 旧版结论 | 新版结论 | 旧版 ms | 新版 ms | 旧版查询 | 新版查询 |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| batch8 | PROVED | PROVED | 5705.5 | 120.5 | 9,765 | 349 |
| ledger8 | PROVED | PROVED | 4081.3 | 76.9 | 8,207 | 208 |
| linked8 | PROVED | PROVED | 4084.7 | 67.3 | 8,917 | 147 |

## 超过 8 个变量

| 用例 | 旧版结论 | 新版结论 | 旧版 ms | 新版 ms | 旧版查询 | 新版查询 |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| batch12 | UNKNOWN | PROVED | 105.6 | 177.5 | 291 | 429 |
| ledger12 | UNKNOWN | PROVED | 100.3 | 107.9 | 234 | 272 |
| chain12 | UNKNOWN | PROVED | 156.6 | 172.8 | 397 | 485 |
| linked12 | UNKNOWN | PROVED | 89.8 | 125.5 | 163 | 191 |
| dense12 | UNKNOWN | PROVED | 81.4 | 98.0 | 163 | 191 |
| hidden12 | UNKNOWN | PROVED | 77.2 | 121.6 | 191 | 290 |
| denseLedger12 | UNKNOWN | PROVED | 105.3 | 122.7 | 234 | 272 |
| batch32 | UNKNOWN | PROVED | 365.2 | 453.2 | 691 | 829 |
| linked32 | UNKNOWN | PROVED | 329.9 | 307.3 | 383 | 411 |
| denseLedger32 | UNKNOWN | PROVED | 434.4 | 432.9 | 554 | 592 |
| badFirst12 | UNKNOWN | UNKNOWN | 91.7 | 353.2 | 212 | 851 |
