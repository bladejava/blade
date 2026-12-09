# Use OpenRouter and DeepSeek

Use a model from OpenRouter or DeepSeek. It is a setting; the code does not change.

## Configure OpenRouter or DeepSeek on /blade

On `/blade`, choose the model, enter the key and press the button that tries it:

| Service | `MODEL` | Key |
|---|---|---|
| OpenRouter | `openrouter/` and its name for the model | `OPENROUTER_API_KEY` |
| DeepSeek | `deepseek/` and the model name | `DEEPSEEK_API_KEY` |

It counts from the next call, without a restart. To fix it in your platform or in CI, set variables of the same names.

## Call the configured model

```java
package studio;

import dev.bladejava.*;

class Ideas {
    @Write String idea(Job job, User me, String topic) {
        return job.think("One idea about " + topic);
    }

    @Write String cheapIdea(Job job, User me, String topic) {
        return job.model("deepseek/...").think("One idea about " + topic);
    }
}
```

The first uses the model from the settings, the second always DeepSeek.

## Connect any OpenAI-compatible endpoint

Whatever speaks the OpenAI protocol works with `MODEL_URL` and `MODEL_KEY`, also a model on your own machine.

## Limits

- Changing `MODEL_URL` empties `MODEL_KEY`, so a key is not sent to a wrong address.

## Next steps

- [Model calls](models.md)
- [Token limits](spending.md)
