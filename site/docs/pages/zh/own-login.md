# 自定义登录方式

其他登录方式写一个 `implements Login` 的类就行：GitHub、微信、飞书、短信验证码。

## 实现 Login 接口

```java
package studio;

import dev.bladejava.*;
import java.net.URLEncoder;
import java.util.Optional;
import static java.nio.charset.StandardCharsets.UTF_8;

class Chat implements Login {
    record ChatKeys(String id, Secret secret) implements Settings {}

    final ChatClient chat = new ChatClient();

    public Optional<String> page(String back, String state) {
        return Optional.of("https://chat.example.com/authorize?client_id=%s&redirect_uri=%s&state=%s"
            .formatted(Settings.get(ChatKeys.class).id(), URLEncoder.encode(back, UTF_8), URLEncoder.encode(state, UTF_8)));
    }

    public Login.Person person(Request request) {
        var member = chat.member(request.query("code"), Settings.get(ChatKeys.class).secret());
        return new Login.Person(member.id(), member.name());
    }
}

class ChatClient { // calls the other service over HTTP
    record Member(String id, String name) {}
    Member member(String code, Secret secret) { return new Member(code, "Ada"); }
}
```

| 方法 | 做什么 |
|---|---|
| `page(back, state)` | 把人送去哪个地址。对方会让人回到 `back` |
| `person(request)` | 问对方回来的是谁 |

生成和核对 state、建用户、设会话、显示按钮都由 Blade 来做。GitHub 和微信的完整代码见 [GitHub 或微信登录](github-wechat.md)。

## 处理无需跳转的登录流程

小程序或短信验证码不写 `page`。页面往 `/api/blade/login/{name}` 发 POST，`person` 从内容里读。

## 限制

- `Person.id` 是对方那边的编号，不能变，也不能转给别人，所以别用邮箱或名字。
- 按登录限流：每个 IP 每分钟 60 次。

## 继续阅读

- [接入 GitHub 或微信登录](github-wechat.md)
- [登录和会话](login.md)
- [运行时设置](settings.md)
