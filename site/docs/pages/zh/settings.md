# 运行时设置

写一个 `implements Settings` 的 record，`/blade` 就有一张表单。改完下一次调用就生效，不用重启。

## 声明 Settings 记录类型

```java
package studio;

import dev.bladejava.*;

class Photos {
    record Sms(Secret key, String sender) implements Settings {}

    record Shop(int freePhotos, boolean open) implements Settings {
        Shop() { this(3, true); } // what it starts with
    }

    @Write void upload(User me, Upload photo) {
        if (!Settings.get(Shop.class).open()) throw new Problem("Closed until Monday.");
        Db.run("insert into photo (owner, file) values (?, ?)", me.id(), photo);
    }
}
```

字段可以是文本、数字、`boolean`、枚举、`Secret`，可以不填的包一层 `Optional`。构造器抛 `Problem`，提示会显示在表单上。

## /blade 内置的配置项

邮件、模型的密钥和上限、Google 和企业登录、注册、2FA、告警、文件空间，以及每个方法的 `at` 和 `limit`。

## 用同名环境变量锁定配置

设了同名环境变量，这一项就固定：`Sms` 的 `key` 对应 `SMS_KEY`，邮件对应 `SMTP_URL`。页面会标明它由环境固定，改不了。

## 配置未填写时的行为

程序照常启动。要用到它的调用返回 503；`save` 和 `retry` 会等，填好后自己接着做；`once` 会[卡住](stuck.md)。`/blade` 和日志会写明缺什么。

## 用 BLADE_SECRET 加密密钥

`Secret` 用 `BLADE_SECRET` 加密，打印出来是 `***`，存完看不到，只能换新的。要发出去的地方用 `value()`。改了 `MODEL_URL` 这类地址，原本要发往那里的密钥会清空。

## 限制

- 程序里写 `System.getenv` 启动不了，报错会给出该写的 record。
- `Settings.get` 要写在方法里，不能放字段或构造器，否则改了设置还是旧值。
- `get` 要整个 record 都填好，所以密钥和开关分开写。
- 字段改名或改类型会清空它，`./blade check` 会提醒。
- 只有管理员在浏览器里能改，令牌和 Agent 都不行。

## 继续阅读

- [环境变量](environment.md)
- [邮件发送](mail.md)
- [模型调用](models.md)
- [任务卡住与恢复](stuck.md)
