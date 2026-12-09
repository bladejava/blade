# 测试

每条测试都在真实的 Postgres 上拉起整个程序。测试名写成一句大白话，读名字就知道哪些功能跑通了。

## 编写端到端集成测试

```java
package studio;

import dev.bladejava.Blade;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SlotsTest {
    @Test void strangersSeeSlotsButNoBookings() throws Exception {
        var program = Blade.run();
        try {
            assertEquals(200, get(program, "bookings/slots"));
            assertEquals(401, get(program, "bookings/bookings"));
        } finally {
            program.close();
        }
    }

    int get(Blade program, String action) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + program.port() + "/api/" + action)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
```

`./blade check` 会把它打印成 “Strangers see slots but no bookings”。

## 应该测什么

- 用户提的每一条需求，各写一条测试。
- 每个写入方法，测一次第二个用户试图修改第一个用户的资源。
- 遇到 Bug，先写一条稳定复现的红灯测试再修。

## Blade 自动帮你测的部分

测试中，每个长任务每走完一步都会中断并从数据库记录恢复重放，带幂等键的请求都会连发两次，结果必须完全一致。

每次调用 `USER` 级别的读取方法，框架都会自动新建一个陌生用户再调用一次；如果陌生人也拿到了非空的相同结果，测试直接失败并把两边结果打出来。本来就要共享的数据请标为 `ANY_USER` 或 `EVERYONE`。这些都不用你手写。

## 用 Blade.run 替换外部服务

`Blade.run(objects...)` 可以传入替换对象，比如带假 Stripe 的 `Bookings`，或直接传设置 record（如 `new Shop(3, true)`）。测试里的设置只来自 `Blade.run`，会忽略环境变量，绝不会误用真实密钥扣款或发邮件。

模型用 `Model` 代替：`Model.of(turns...)` 按轮次依次回应每次 `think`，每一轮可以是 `Model.says(text)` 或 `Model.calls(action, args...)`。如果多出未预期的 `think`，测试直接失败。这样测 `think` 零费用且每次结果确定。

## 用 Playwright 做浏览器检查

Playwright 会在手机与桌面尺寸下打开页面并截图存到 `data/check/`，可以和自然语言测试清单一起交付验收。

## 限制

- `program.as(user).call(Bookings::book, slot)` 以该用户身份直接调用方法，`Job` 和 `User` 会自动注入。配合 `program.signIn("Ann")`、`program.answer(true)`、`program.advance(Duration.ofDays(1))` 即可登录用户、回答 `job.ask` 与快进时钟。

## 下一步

- [启动检查](startup-checks.md)
- [默认安全防护](security.md)
