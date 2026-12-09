#!/bin/bash
# What a new person does, on a machine that has nothing: new, check, run, sign up, add a row, then docker compose.
# It fails where that person would be stuck. Needs Docker, and Java 27 to build Blade: e2e/first-hour.sh
#   KEEP=1               leaves everything there when it is stuck
#   MAVEN                a mirror of Maven Central that is nearer
#   npm_config_registry  the same for npm
set -euo pipefail
cd "$(dirname "$0")/.."
box=blade-first-hour
free() { python3 -c 'import socket; s = socket.socket(); s.bind(("", 0)); print(s.getsockname()[1])'; }
port=$(free)
row="Buy milk $RANDOM$RANDOM" # so that no other program can answer for this one
run=$(free) online=$(free)
work=$(mktemp -d)

clean() {
  docker rm -f $box >/dev/null 2>&1 || true
  if [ -d "$work/studio" ]; then (cd "$work/studio" && docker compose -p $box down -v --rmi local >/dev/null 2>&1) || true; fi
  kill "${mirror:-}" 2>/dev/null || true
  rm -rf "$work"
}
trap clean EXIT

step() { # step NAME COMMAND...: says how long it took, or shows what it printed and stops
  local name=$1 start=$SECONDS
  shift
  if "$@" >"$work/log" 2>&1; then
    printf 'ok    %4ds  %s\n' $((SECONDS - start)) "$name"
  else
    printf 'STUCK %4ds  %s\n' $((SECONDS - start)) "$name"
    tail -n 40 "$work/log"
    if [ -n "${KEEP:-}" ]; then trap - EXIT; echo "Kept: $work"; fi
    exit 1
  fi
}

ann() { docker exec -u ann -w "$1" $box bash -c "$2"; }

use() { # use URL: a stranger signs up, adds a row and sees it
  curl() { command curl --noproxy '*' -fsS -m 10 -b "$work/cookies" -c "$work/cookies" "$@"; }
  local json='Content-Type: application/json'
  rm -f "$work/cookies"
  for _ in $(seq 120); do curl -o /dev/null "$1/health" 2>/dev/null && break; sleep 1; done
  curl "$1/" | grep -q '<script' || { echo "$1/ is not the page"; return 1; }
  curl -H "$json" -H "Origin: $1" -d '{"name":"Ann","email":"ann@example.com","password":"correct horse battery"}' "$1/api/blade/signup" || return 1
  curl -H "$json" -H "Origin: $1" -d "{\"title\":\"$row\"}" "$1/api/items/add" || return 1
  curl "$1/api/items/list" | grep -q "$row"
}

use_here() { use "$1" || { docker exec $box tail -n 20 /tmp/run.log; return 1; }; }
use_online() { use "$1" || { docker compose -p $box logs --tail 20 app; return 1; }; }

again() { # again URL: after a restart the same person is signed in and the row is there
  docker compose -p $box restart app
  for _ in $(seq 60); do command curl --noproxy '*' -fsS -m 10 -o /dev/null "$1/health" 2>/dev/null && break; sleep 1; done
  command curl --noproxy '*' -fsS -m 10 -b "$work/cookies" "$1/api/items/list" | grep "$row"
}

step "Blade is built" ./mvnw -B -ntp -q -pl blade,blade-cli -am -DskipTests clean package
python3 e2e/mirror.py $port & mirror=$!

docker rm -f $box >/dev/null 2>&1 || true
step "an empty Debian with curl" bash -c "
  docker run -d --init --name $box --network host \
    -e BLADE_DOWNLOAD=http://127.0.0.1:$port/download -e BLADE_MIRROR=http://127.0.0.1:$port/maven2 \
    ${npm_config_registry:+-e npm_config_registry=$npm_config_registry} \
    -e HTTPS_PROXY= -e HTTP_PROXY= -e https_proxy= -e http_proxy= debian:stable-slim sleep infinity
  docker exec $box bash -c 'apt-get update -q && apt-get install -qy --no-install-recommends curl ca-certificates && useradd -m ann'"

java -cp blade-cli/target/blade-cli.jar dev.bladejava.cli.Scripts "$work" >/dev/null
docker cp -q "$work/blade" $box:/home/ann/blade
docker exec $box chown ann /home/ann/blade

step "./blade new studio" ann /home/ann "./blade new studio"
step "./blade check" ann /home/ann/studio "./blade check"
docker exec -d -u ann -w /home/ann/studio -e PORT=$run $box bash -c "./blade run >/tmp/run.log 2>&1"
step "./blade run: sign up, add a row, see it" use_here http://127.0.0.1:$run

docker cp -q $box:/home/ann/studio "$work/studio"
docker rm -f $box >/dev/null
cd "$work/studio"
host=$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}')
step "docker compose build" docker compose -p $box build \
  --build-arg BLADE_DOWNLOAD="http://$host:$port/download" --build-arg BLADE_MIRROR="http://$host:$port/maven2"
step "docker compose up" env PORT=$online docker compose -p $box up -d
step "online: sign up, add a row, see it" use_online http://localhost:$online
step "a restart keeps the person and the row" again http://localhost:$online
