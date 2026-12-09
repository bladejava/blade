#!/bin/bash
# The real wiki program on 127.0.0.1:25321, for record.mjs. demo.sh [worktree]
cd "${1:-$(cd "$(dirname "$0")/../.." && pwd)}/examples/wiki" || exit 1
mkdir -p data; J=$HOME/.local/share/jdks/temurin-27/bin/java
R=$HOME/.m2/repository; CP=target/classes:../../blade/target/classes:$R/org/postgresql/postgresql/42.7.15/postgresql-42.7.15.jar:$R/com/zaxxer/HikariCP/7.1.0/HikariCP-7.1.0.jar:$R/org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar:$R/org/slf4j/slf4j-jdk14/2.0.20/slf4j-jdk14-2.0.20.jar
$J -cp "$CP" blade.Blade --client web/src/blade.ts
DATABASE_URL=postgres://postgres:blade@127.0.0.1:33997/wiki_demo PORT=25321 setsid nohup $J -Xmx512m -cp "$CP" blade.Blade > data/demo.log 2>&1 &
echo $! > data/demo.pid
