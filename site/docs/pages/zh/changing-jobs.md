# 任务版本升级

正在运行的任务会由新代码接着跑，因此已执行步骤的顺序和签名必须保持一致。

## 哪些改动是安全的

| 改动 | 进行中的任务 |
|---|---|
| 修改步骤所调方法内部的实现 | 正常继续 |
| 在末尾新增步骤 | 正常继续 |
| 给已跑过的步骤方法改名 | 卡住 |
| 在中间插入新步骤或调换顺序 | 卡住 |
| 给已跑过的步骤传不同参数 | 卡住 |

每个步骤按位置编号识别，必须保持和之前相同的类型、方法名与参数。

## 破坏性改动请新增一个动作

保留旧动作让在途任务跑完，在旁边写一个新动作供新请求调用：

```java
package studio;

import dev.bladejava.*;
import java.time.*;

class Trials {
    @Write void startTrial(Job job, User me) { // 在途任务在这里跑完；等全部结束再删
        job.sleep(Duration.ofDays(14));
        job.save(this::close, me.id());
    }

    @Write void startTrial2(Job job, User me) { // 页面现在改调这个
        job.sleep(Duration.ofDays(11));
        job.save(this::remind, me.email());
        job.sleep(Duration.ofDays(3));
        job.save(this::close, me.id());
    }

    void remind(String email) {
        Mail.send(email, "Three days left", "Your trial ends in three days.");
    }

    void close(long user) {
        Db.run("update trial set ended = true where owner = ?", user);
    }
}
```

`./blade check` 会对照上一版检查在途任务，提前标出哪些改动会导致任务卡住。

## 限制

- 如果当前节点代码与在途任务不匹配，会把任务留给匹配的节点跑；若所有节点都不匹配，任务会保持 `stuck` 直到部署兼容代码。

## 下一步

- [卡住的任务与恢复](stuck.md)
- [多台服务器](several-servers.md)
