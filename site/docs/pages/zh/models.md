# 模型调用

`job.think` 把问题交给模型。在 `/blade` 选模型，代码不变。

## 用 job.think 调用模型

```java
package studio;

import dev.bladejava.*;

class Letters {
    record Letter(String subject, String text) {}

    @Write String shorten(Job job, User me, String text) {
        return job.think("Say this in one sentence: " + text);
    }

    @Write Letter letter(Job job, User me, String wish) {
        return job.think(Letter.class, "Write a short letter: " + wish);
    }
}
```

第一种返回文本，第二种返回 record。每次调用都有记录，重启不会再花一次钱。

模型该知道什么、怎么说话，按类名和方法名写进文件，这里是 `src/main/resources/think/letters/letter.md`。

## 在 /blade 配置模型与密钥

在 `/blade` 选模型、填 key，有按钮可以试，不用重启。

| 服务 | `MODEL` | 密钥 |
|---|---|---|
| Claude | `claude-opus-5-5` | `ANTHROPIC_API_KEY` |
| OpenAI | 它的模型名 | `OPENAI_API_KEY` |
| Gemini | 它的模型名 | `GEMINI_API_KEY` |
| OpenRouter | `openrouter/...` | `OPENROUTER_API_KEY` |
| DeepSeek | `deepseek/...` | `DEEPSEEK_API_KEY` |
| 其他兼容 OpenAI 协议的 | 它的模型名，另填 `MODEL_URL` | `MODEL_KEY` |

也可以用同名环境变量固定，适合 CI 或平台上统一管理。

## 单次调用切换模型

```java
package studio;

import dev.bladejava.*;

class Titles {
    @Write String title(Job job, User me, String text) {
        return job.model("deepseek/...").think("A title for: " + text);
    }
}
```

## 限制

- 一次 `think` 最多调 50 次模型。
- 花费有[上限](spending.md)。
- 图片、音乐、视频没有统一协议，见[音乐和图片模型](music-images.md)。
- 更特别的用法，在 `retry` 里用厂商自己的 SDK。

## 继续阅读

- [模型工具](tools.md)
- [多轮对话](conversations.md)
- [用量上限](spending.md)
- [接入 OpenRouter 和 DeepSeek](openrouter.md)
