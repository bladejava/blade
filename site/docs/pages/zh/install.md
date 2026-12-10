# 安装与第一个应用

装好 Blade，建一个项目，动手改一点东西。

## 安装 Blade 与 Java 27

macOS 与 Linux：

```sh
curl -fsSL https://bladejava.dev/install.sh | sh
```

Windows（PowerShell）：

```powershell
irm https://bladejava.dev/install.ps1 | iex
```

它会把 Blade 自带的 Java 27 运行时（零废弃 API、零预览 API）装进 `~/.blade`，不碰系统里的其他东西。你不用自己装 Java、Node 或 Postgres，机器上原有的旧 Java 或错配的 `JAVA_HOME` 也不受影响。

## 新建并运行第一个应用

```sh
blade new studio
cd studio
./blade run
```

打开 http://localhost:9000 并注册账号。本机上第一个注册的账号就是管理员，可以直接进入 `/blade`。如果端口被占，`./blade run` 会自动换下一个空闲端口。

现在加一张表，保存为 `src/main/resources/db/002-note.sql`：

```sql
create table note (
    id    bigint generated always as identity primary key,
    owner bigint not null,
    text  text not null
);
```

再加一个类 `src/main/java/studio/Notes.java`：

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Notes {
    record Note(long id, String text) {}

    @Read List<Note> list(User me) {
        return Db.list(Note.class, "select id, text from note where owner = ? order by id desc", me.id());
    }

    @Write void add(User me, String text) {
        Db.run("insert into note (owner, text) values (?, ?)", me.id(), text);
    }
}
```

保存即生效。`api.notes.list` 和 `api.notes.add` 已经生成在 `web/src/blade.ts` 里，页面可以直接调用。

## 用 blade check 做全量校验

```sh
./blade check
```

它会编译 Java 和 TypeScript，跑完所有[启动规则](startup-checks.md)并执行测试。

## 在另一台机器上克隆并运行

```sh
git clone https://github.com/you/studio
cd studio
./blade run
```

`./blade` 是项目里自带的小脚本。缺环境时它会自动拉取该项目对应的 Blade 版本和内置 Java 27 运行时。Windows PowerShell 上运行 `.\blade.cmd`（`cmd.exe` 下可简写 `blade`）。

## 国内网络与镜像加速

首次安装会从 GitHub Releases 拉取约 200 MB 的 Java 27 运行时（仅此一次，支持断点续传），`./blade check` 会从 Maven Central 拉取 Maven、嵌入式 Postgres 与 Java 依赖。国内网络可按需配置以下环境变量，**所有下载均强制校验 SHA-256**：

```sh
# 加速 Maven、嵌入式 Postgres 与全部 Java 依赖（阿里云 / 腾讯云 / 华为云均已同步）
export BLADE_MIRROR=https://maven.aliyun.com/repository/public

# 加速前端 npm 依赖安装
export npm_config_registry=https://registry.npmmirror.com

# 如 GitHub Releases 较慢，可走代理拉取首次 Java 27 与 blade-cli.jar
export HTTPS_PROXY=http://localhost:7890
```

Windows（PowerShell）：

```powershell
$env:BLADE_MIRROR = "https://maven.aliyun.com/repository/public"
$env:npm_config_registry = "https://registry.npmmirror.com"
# 如需代理（仅首次拉取 Java 27 时）：
# $env:HTTPS_PROXY = "http://localhost:7890"
```

企业内网或完全离线环境，可以把 `blade-cli.jar`、对应平台的 `OpenJDK27U-jdk_*` 与 `node-v*` 放进同一个静态目录或内网地址，并设 `BLADE_DOWNLOAD` 指向它。

## 限制

- 改错了也不会中断运行：上一个正常版本会继续跑，`./blade run` 会直接打印错在哪里。
- 可用 `BLADE_DOWNLOAD` 指定 Blade CLI、Java 27 与 Node 的下载镜像或本地目录；可用 `BLADE_MIRROR` 指定 Maven 中央仓库镜像。每次下载都会校验 SHA-256。

## 下一步

- [项目结构](project.md)
- [配合编程 Agent 使用](agents.md)
- [读和写](read-write.md)
- [自动生成的 TypeScript 客户端](blade-ts.md)
