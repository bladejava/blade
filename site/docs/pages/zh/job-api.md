# Job API

`Job` 的全部方法：用来做什么，做到一半断了会怎样。

| 方法 | 用来 | 做到一半断了 |
|---|---|---|
| `save(method, args...)` | 自己的数据库，读也算 | 正好一次：改动和记录在同一个事务里 |
| `retry(method, args...)` | 可以重复的事 | 用同样的参数再做一次 |
| `once(method, args...)` | 不能做两次，而对方不认防重 key | 卡住，等人说做没做成 |
| `ask(question)` | 等管理员说是或否 | 重启后继续等 |
| `ask("finance", question)` | 等有这个角色的人 | 继续等 |
| `ask(userId, question)` | 等某个用户 | 继续等 |
| `sleep(duration)` | 等一段时间 | 到记下的时间醒来 |
| `think(question, "tool", ...)` | 模型用文本回答 | 从上一次有记录的模型调用接着做 |
| `think(Type, question, "tool", ...)` | 模型返回一个 record | 同上 |
| `model("deepseek/...").think(...)` | 只有这一次换模型 | 同上 |
| `hear(duration)` | 用户的下一句话，类型是 `Optional` | 继续听 |
| `hear(Type, key, duration)` | 外部消息，类型是 `Optional` | 继续听 |
| `now()` | 时间 | 还是同一个值 |
| `key()` | 唯一文本，给认防重 key 的接口 | 还是同一个值 |

每种 `ask` 都能在最后加 `Duration`，到时间没人答就算否。

## 静态方法

| 方法 | 用来 |
|---|---|
| `Job.start(key, this::method, args...)` | 在事务里启动任务，同一个 key 只启动一次。以调用者身份运行；Webhook 或定时启动的，不属于任何人 |
| `Job.start(key, userId, this::method, args...)` | 同上，以这个用户的身份运行，比如 Webhook 从 `logins` 查到的那个人 |
| `Job.say(key, value)` | 把消息交给在等这个 key 的任务，是事务的一部分 |
| `Job.show(text)` | 在 `retry` 里用：给正在看的人显示文本，不记录 |

## 状态

| 状态 | 意思 |
|---|---|
| `working` | 正在做 |
| `asking` | 等人说是或否 |
| `listening` | 等消息 |
| `sleeping` | 等时间 |
| `unset` | 等设置填好 |
| `stuck` | 等管理员处理，或等代码改好 |
| `done`、`failed` | 结束 |

## 继续阅读

- [持久化长任务](jobs.md)
- [任务步骤（save、retry、once）](steps.md)
- [任务卡住与恢复](stuck.md)
- [各项上限](limits.md)
