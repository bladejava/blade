# Installation and first app

Install Blade, make a project and change something in it.

## Install Blade and Java 27

macOS and Linux:

```sh
curl -fsSL https://bladejava.dev/install.sh | sh
```

Windows (PowerShell):

```powershell
irm https://bladejava.dev/install.ps1 | iex
```

It brings Blade’s own Java 27 runtime (zero deprecated or preview APIs) into `~/.blade` and changes nothing else. You do not install Java, Node or Postgres. An old Java or a wrong `JAVA_HOME` on the computer makes no difference.

## Create and run your first app

```sh
blade new studio
cd studio
./blade run
```

Open http://localhost:9000 and sign up. On your own computer the first account is the admin, who also sees `/blade`. If the port is busy, `./blade run` takes the next free one.

Now add a table. Save this as `src/main/resources/db/002-note.sql`:

```sql
create table note (
    id    bigint generated always as identity primary key,
    owner bigint not null,
    text  text not null
);
```

And a class, `src/main/java/studio/Notes.java`:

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

Both work as soon as they are saved. `api.notes.list` and `api.notes.add` are now in `web/src/blade.ts`, ready for the page.

## Verify with blade check

```sh
./blade check
```

It compiles Java and TypeScript, checks every [startup rule](startup-checks.md) and runs the tests.

## Clone and run on another machine

```sh
git clone https://github.com/you/studio
cd studio
./blade run
```

`./blade` is a small script in the project. It gets the Blade version of this project, with its bundled Java 27 runtime, if it is not there. On Windows PowerShell run `.\blade.cmd` (or `blade` in Command Prompt).

## Mirrors and proxies

The first run downloads Java 27 (~200 MB) and `blade-cli.jar` from GitHub Releases once (resumable if interrupted), and `./blade check` fetches Maven, embedded Postgres, and Java dependencies from Maven Central. Behind a slow network, corporate proxy, or regional mirror, set any of these — **every download is still verified against SHA-256**:

```sh
# Use a regional Maven Central mirror (e.g. Aliyun in China) for Maven, Postgres, and Java jars
export BLADE_MIRROR=https://maven.aliyun.com/repository/public

# Use a regional npm registry for frontend packages
export npm_config_registry=https://registry.npmmirror.com

# Route GitHub Releases and Maven downloads through a proxy
export HTTPS_PROXY=http://localhost:7890
```

For air-gapped or internal networks, place `blade-cli.jar`, the platform `OpenJDK27U-jdk_*` archive, and the `node-v*` archive in one HTTP directory or local folder and point `BLADE_DOWNLOAD` to it.

## Limits

- A mistake leaves the last working version running, and `./blade run` prints what is wrong.
- `BLADE_DOWNLOAD` points to a mirror or local directory for Blade CLI, Java 27, and Node downloads; `BLADE_MIRROR` points to a Maven Central mirror. Every download is checked against a SHA-256.

## Next steps

- [Project layout](project.md)
- [Working with coding agents](agents.md)
- [Reads and writes](read-write.md)
- [Generated TypeScript client](blade-ts.md)
