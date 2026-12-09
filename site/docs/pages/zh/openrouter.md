# 接入 OpenRouter 与 DeepSeek

切换使用 OpenRouter 或 DeepSeek 模型只需要改设置，代码一行不用动。

## 在 /blade 配置 OpenRouter 或 DeepSeek

打开 `/blade`，选好模型、填上密钥并点测试按钮：

| 服务 | `MODEL` | 密钥 |
|---|---|---|
| OpenRouter | `openrouter/` 加平台上的模型名 | `OPENROUTER_API_KEY` |
| DeepSeek | `deepseek/` 加模型名 | `DEEPSEEK_API_KEY` |

保存后从下一次调用立即生效，不用重启。如需在托管平台或 CI 里固定，设置同名环境变量即可。

## 调用已配置的模型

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

第一个方法使用设置里的默认模型，第二个方法固定走 DeepSeek。

## 接入任意 OpenAI 协议兼容端点

任何兼容 OpenAI 协议的模型服务（包括跑在你本机的模型），只要配置 `MODEL_URL` 和 `MODEL_KEY` 就能直接接入。

## 限制

- 修改 `MODEL_URL` 时会自动清空 `MODEL_KEY`，防止把旧密钥误发到新地址。

## 下一步

- [模型调用](models.md)
- [模型额度上限](spending.md)
