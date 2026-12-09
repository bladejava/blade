# 备份和恢复

数据、文件、任务、设置都在 Postgres 里。备份这一个数据库，`BLADE_SECRET` 另外存。

## 开启平台自动备份

用平台自带的备份，至少一天一次。Blade 自己不做备份。

## 用 pg_dump 手动备份

```sh
pg_dump --format=custom --file=studio.dump "$DATABASE_URL"
```

## 出事之前先恢复一次

恢复到一个空数据库，再用它启动程序：

```sh
createdb studio_test
pg_restore --no-owner --dbname=studio_test studio.dump
```

登录，打开 `/blade` 看一眼。能看到东西，才算有备份。

## 限制

- **恢复出来的副本里也有没做完的任务**。用真的 `BLADE_SECRET` 启动，它会接着做：发邮件、调服务。测试时换一个 secret，密钥就读不出来。
- 丢了 `BLADE_SECRET`，密钥要重新填，2FA 也验不了码。
- [S3](s3.md) 里的文件不在里面。

## 继续阅读

- [Docker](docker.md)
- [运行时设置](settings.md)
- [数据库查询](database.md)
