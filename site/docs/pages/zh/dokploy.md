# Dokploy 部署

在自己的服务器上用 Dokploy 把 Blade 项目推上线。

## 在 Dokploy 首次部署

1. 把项目推到 GitHub。
2. 在 Dokploy 里新建项目，添加一个 Postgres 数据库（Postgres 16 及以上，推荐 Postgres 18）。
3. **打开定时备份，并实际演练一次恢复。** 见[备份与恢复](backups.md)。
4. 新建应用，关联仓库，构建类型选 `Dockerfile`。
5. 配置环境变量：

```sh
DATABASE_URL=postgres://user:password@host:5432/name
BLADE_URL=https://studio.example.com
BLADE_SECRET=32-characters-from-openssl-rand
```

`DATABASE_URL` 直接复制数据库的内部连接地址；密钥用 `openssl rand -hex 16` 生成。

6. 绑定域名，端口填 9000 并开启 HTTPS，点击部署。
7. 打开部署日志里的链接，成为第一个管理员。

## 用 git push 推送更新

```sh
git push
```

## 限制

- 如需零停机发版，在应用的 Swarm 设置里把健康检查指向 `/health`。新版起不来时旧版会一直在线。
- Dokploy 界面偶有改版，个别按钮文案可能略有差异。

## 下一步

- [Docker 部署](docker.md)
- [备份与恢复](backups.md)
