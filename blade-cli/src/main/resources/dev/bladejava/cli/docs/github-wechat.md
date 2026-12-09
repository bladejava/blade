# Add GitHub or WeChat login

Two complete classes: GitHub with a button on the login page, and a WeChat mini program.

## Implement GitHub OAuth login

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

Make an OAuth app in the developer settings of GitHub, and fill in the form `GitHubKeys` on `/blade`.

## Implement WeChat mini program login

There is no page to go to, so the class has only `person`. The mini program calls `wx.login` and posts `{"code": "..."}` to `/api/blade/login/{name}`:

```java
package studio;

import dev.bladejava.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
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

The answer has the session as a token. Send it as `Authorization: Bearer` from then on.

## Limits

- The `openid` is different in each of your WeChat programs. To know the same person in several, use the `unionid`.
- Accounts are not joined by address. A signed-in user can add a second way to sign in.

## Next steps

- [Custom login providers](own-login.md)
- [Separate frontend](separate-page.md)
- [Runtime settings](settings.md)
