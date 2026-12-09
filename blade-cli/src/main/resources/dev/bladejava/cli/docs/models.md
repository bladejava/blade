# Model calls

`job.think` gives a question to a model. Choose the model on `/blade`; the code stays the same.

## Call a model with job.think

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

The first answers with text, the second with a record. Every call is recorded, so a restart does not pay for it twice.

What the model should know and how it should behave goes into a file named after the class and the action, here `src/main/resources/think/letters/letter.md`.

## Configure model keys on /blade

Choose the model and enter its key on `/blade`. A button tries it, and no restart is needed.

| Service | `MODEL` | Key |
|---|---|---|
| Claude | `claude-opus-5-5` | `ANTHROPIC_API_KEY` |
| OpenAI | its model name | `OPENAI_API_KEY` |
| Gemini | its model name | `GEMINI_API_KEY` |
| OpenRouter | `openrouter/...` | `OPENROUTER_API_KEY` |
| DeepSeek | `deepseek/...` | `DEEPSEEK_API_KEY` |
| Others with the OpenAI protocol | its model name, and `MODEL_URL` | `MODEL_KEY` |

A variable of the same name fixes a setting, for CI or a platform.

## Override the model for one call

```java
package studio;

import dev.bladejava.*;

class Titles {
    @Write String title(Job job, User me, String text) {
        return job.model("deepseek/...").think("A title for: " + text);
    }
}
```

## Limits

- At most 50 model calls in one `think`.
- Spending has a [lid](spending.md).
- Images, music and video have no common protocol. See [music and images](music-images.md).
- For anything special, use the provider’s own SDK inside `retry`.

## Next steps

- [Model tools](tools.md)
- [Multi-turn conversations](conversations.md)
- [Token limits](spending.md)
- [Use OpenRouter and DeepSeek](openrouter.md)
