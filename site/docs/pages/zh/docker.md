# Docker 部署

项目自带 `Dockerfile` 与 `compose.yaml`，任意容器平台只要 `git push` 就能直接构建上线。

## 必需环境变量

| 变量 | 说明 |
|---|---|
| `DATABASE_URL` | `postgres://user:password@host/name`，Postgres 16 及以上（`compose.yaml` 默认 Postgres 18） |
| `BLADE_URL` | 公网访问地址，例如 `https://studio.example.com` |
| `BLADE_SECRET` | 32 位加密密钥，初始化时生成一次：`openssl rand -hex 16` |

其余配置都在 [`/blade`](settings.md) 里管理。程序默认监听 9000 端口（可用 `PORT` 覆盖）；数据库正常时 `/health` 返回 200。

## 用 Docker Compose 运行

```sh
export BLADE_URL=https://studio.example.com
export BLADE_SECRET=$(openssl rand -hex 16)
echo "$BLADE_SECRET"
docker compose up -d
docker compose logs
```

务必妥善保管第三行打印出来的密钥。日志里会给出一条一次性链接，打开它就能成为第一个管理员。

## 镜像里有什么

你的程序、前端页面以及内置的 Java 27 运行时，总大小约 70 MB；镜像里不装 Node，也不依赖宿主机的 Java。

## 限制

- Blade 默认前面有 HTTPS 终止层（由托管平台或 Caddy 等反代提供）。
- 前面超过一层反向代理时，请设置 `BLADE_PROXIES` 标明层数，否则所有访客都会被识别成同一个 IP。
- 每次发版务必保持同一个 `BLADE_SECRET`，换了会导致库里加密保存的密钥解不开。

## 下一步

- [Dokploy 部署](dokploy.md)
- [备份与恢复](backups.md)
- [环境变量](environment.md)
