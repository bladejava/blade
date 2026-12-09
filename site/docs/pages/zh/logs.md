# 日志、报错和 OpenTelemetry

日志写到标准输出，报错在 `/blade` 归类，设一个变量就能把链路数据发出去。

## 结构化请求与步骤日志

每个请求、步骤、报错一行：本机是文本，线上是 JSON，都带请求、用户和任务编号。你自己写的日志也一样：

```java
package studio;

import dev.bladejava.*;

class Orders {
    static final System.Logger log = System.getLogger("orders");

    @Write void order(User me, long item) {
        Db.run("insert into orders (buyer, item) values (?, ?)", me.id(), item);
        log.log(System.Logger.Level.INFO, "Ordered");
    }
}
```

用 SLF4J 也行。超过半秒的 SQL 会记下来。参数、结果、密钥从不写进日志。

## 服务端与页面错误聚合

`/blade` 把服务端和页面的报错按代码位置归类，写明次数和开始时间。在那里填 `BLADE_ALERT_URL`，出现新的报错就发一条 POST。

每个响应都有 `Request-Id`，500 页面会显示它，拿它去搜日志。

## 导出 OpenTelemetry 链路追踪

```sh
OTEL_EXPORTER_OTLP_ENDPOINT=https://otel.example.com
```

之后请求、SQL、步骤、模型调用和 token 用量都会用 OTLP over HTTP 发过去，不用装东西。

## 限制

- Blade 不存日志文件，由平台来存。
- 在本机，Agent 能读日志、报错和任务，线上还不行。

## 继续阅读

- [任务卡住与恢复](stuck.md)
- [多台服务器](several-servers.md)
- [环境变量](environment.md)
