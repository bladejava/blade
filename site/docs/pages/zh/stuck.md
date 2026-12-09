# 卡住的任务与恢复

卡住的任务会停下来等人处理或等新代码上线，状态不会丢失。

## 为什么会卡住

| 原因 | 怎么处理 |
|---|---|
| `once` 执行中断或抛出异常 | 先去外部服务核实是否已经执行，再到 `/blade` 告知结果 |
| `retry` 连续失败 5 次 | 修好外部问题后，在 `/blade` 点 `retry` |
| 代码里有 Bug | 修好并发布新版，任务会自动继续 |
| 任务还在跑，代码步骤结构改了 | 见[任务版本升级](changing-jobs.md) |

## 在 /blade 处理卡住的任务

| 操作 | 结果 |
|---|---|
| `happened` | 填入已发生的结果，任务继续往下走 |
| `not happened` | 立即补跑这一步 |
| `retry` | 重新尝试 |
| `stop` | 终止该任务 |

## 在本地复现卡住或失败的任务

运行 `./blade replay <job-id>`（远程库可传 `--db <DATABASE_URL>`，自定义输出路径传 `--out <file>`）。它只读查询 `blade_job`、`blade_step` 和 `blade_model_call`，不改动数据库，先打印诊断摘要，再生成一个填好录制入参与 `Model` 对话轮次的 JUnit 5 回放测试。运行 `./blade check` 复现问题，修好代码后再决定保留或删掉这条测试。

## 通过 BLADE_ALERT_URL 接收告警

在 `/blade` 配上 `BLADE_ALERT_URL`，只要有任务卡住或缺少必需设置，Blade 会立刻向它发 POST 通知。

## 限制

- 只有管理员能裁决卡住的任务；普通用户只能在两步之间取消自己的任务。
- 只有在旧调用确认超时结束后，才允许选择“未发生（not happened）”。
- 缺少[运行时设置](settings.md)导致的暂停不算卡住，状态是 `unset`，配好设置后自动恢复。

## 下一步

- [任务步骤（save、retry、once）](steps.md)
- [任务版本升级](changing-jobs.md)
- [日志、报错与 OpenTelemetry](logs.md)
