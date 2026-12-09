# 接入 GitHub 或微信登录

两个完整的类：GitHub 在登录页有按钮，另一个是微信小程序。

## 实现 GitHub OAuth 登录

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.util.Optional;
import static java.nio.charset.StandardCharsets.UTF_8;

class GitHub implements Login {
    record GitHubKeys(String id, Secret secret) implements Settings {}
    record Token(String access_token) {}
    record Account(long id, String login) {}

    final HttpClient http = HttpClient.newHttpClient();

    public Optional<String> page(String back, String state) {
        return Optional.of("https://github.com/login/oauth/authorize?client_id=" + Settings.get(GitHubKeys.class).id()
            + "&redirect_uri=" + URLEncoder.encode(back, UTF_8) + "&state=" + URLEncoder.encode(state, UTF_8));
    }

    public Login.Person person(Request request) {
        var keys = Settings.get(GitHubKeys.class);
        var token = Json.read(send(HttpRequest.newBuilder(URI.create("https://github.com/login/oauth/access_token"))
            .header("Accept", "application/json").header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("client_id=" + keys.id() + "&client_secret=" + keys.secret().value()
                + "&code=" + URLEncoder.encode(request.query("code"), UTF_8)))), Token.class);
        var account = Json.read(send(HttpRequest.newBuilder(URI.create("https://api.github.com/user"))
            .header("Authorization", "Bearer " + token.access_token())), Account.class);
        return new Login.Person("" + account.id(), account.login());
    }

    String send(HttpRequest.Builder request) {
        try {
            var answer = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() == 200) return answer.body();
        } catch (IOException | InterruptedException e) { /* the same for the person */ }
        throw new Problem("GitHub did not answer. Try again.");
    }
}
```

在 GitHub 的开发者设置里建一个 OAuth App，再到 `/blade` 填 `GitHubKeys` 表单。

## 实现微信小程序登录

不用跳转，所以只写 `person`。小程序调 `wx.login`，再把 `{"code": "..."}` 发到 `/api/blade/login/{name}`：

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.util.Optional;
import static java.nio.charset.StandardCharsets.UTF_8;

class WeChat implements Login {
    record WeChatKeys(String id, Secret secret) implements Settings {}
    record Code(String code) {}
    record Session(String openid) {}

    final HttpClient http = HttpClient.newHttpClient();

    public Login.Person person(Request request) {
        var keys = Settings.get(WeChatKeys.class);
        var code = Json.read(request.body(), Code.class).code();
        var url = "https://api.weixin.qq.com/sns/jscode2session?grant_type=authorization_code&appid=" + keys.id()
            + "&secret=" + keys.secret().value() + "&js_code=" + URLEncoder.encode(code, UTF_8);
        try {
            var answer = http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
            var openid = Json.read(answer.body(), Session.class).openid();
            if (openid != null) return new Login.Person(openid, "WeChat user");
        } catch (IOException | InterruptedException e) { /* the same for the person */ }
        throw new Problem("WeChat did not accept the login. Try again.");
    }
}
```

返回里有会话令牌，之后用 `Authorization: Bearer` 带上。

## 限制

- 同一个人在你的每个小程序里 `openid` 都不同。要跨程序认人，用 `unionid`。
- 账号不按邮箱合并。登录后可以再绑一种登录方式。

## 继续阅读

- [自定义登录方式](own-login.md)
- [独立前端](separate-page.md)
- [运行时设置](settings.md)
