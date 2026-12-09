# Custom login providers

Any other way to sign in is one class that implements `Login`: GitHub, WeChat, Feishu or a code by SMS.

## Implement the Login interface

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

| Method | What it does |
|---|---|
| `page(back, state)` | The address to send people to. They come back to `back`. Empty for a login without another page, such as a code by SMS |
| `person(request)` | Asks the other service who came back |

Blade makes and checks the state, creates the user, sets the session and shows the button. A complete program for GitHub and one for WeChat are in [GitHub or WeChat login](github-wechat.md).

## Handle non-redirect logins

For a mini program or a code by SMS, leave out `page`. Your page posts to `/api/blade/login/{name}`, and `person` reads the body.

## Limits

- `Person.id` is the id at the other service. It must never change and never go to somebody else, so do not use an address or a name.
- The limits of a login apply: 60 tries a minute for each IP address.

## Next steps

- [Add GitHub or WeChat login](github-wechat.md)
- [Login and sessions](login.md)
- [Runtime settings](settings.md)
