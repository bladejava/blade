# 文件上传

把参数类型写成 `Upload` 就是文件。默认情况下 Blade 直接把文件存在 Postgres 里，备份只有一份、不用多管一个服务。当你配置了 S3 或 Cloudflare R2（`S3_ENDPOINT`、`S3_BUCKET`、`S3_ACCESS_KEY_ID`、`S3_SECRET_ACCESS_KEY`），Blade 会自动用内置的原生 AWS SigV4（零额外依赖）把文件字节存入对象存储，Postgres 里只保留元数据。

## 保存与读取上传文件

```sql
create table document (
    id    bigint generated always as identity primary key,
    owner bigint not null,
    file  uuid not null
);
```

```java
package studio;

import dev.bladejava.*;
import java.util.*;

class Documents {
    record Document(long id, Upload file) {}

    @Write void keep(User me, Upload file) {
        Db.run("insert into document (owner, file) values (?, ?)", me.id(), file);
    }

    @Read List<Document> documents(User me) {
        return Db.list(Document.class, "select id, file from document where owner = ?", me.id());
    }
}
```

前端直接把浏览器的 `File` 传进去：

```tsx
import { api } from "./blade";

export const Pick = () =>
  <input type="file" onChange={e => e.target.files?.[0] && api.documents.keep({ file: e.target.files[0] })} />;
```

## 常用用法

- **服务端自己生成文件：** `Upload.of("report.csv", "text/csv", bytes)`。
- **公开 CDN 文件：** 调用 `file.publicly()`（或 `Upload.of(...).publicly()`）。配置了 `S3_PUBLIC_URL` 后，公开文件会序列化为长期有效的 CDN 地址（`{S3_PUBLIC_URL}/{storage_key}`），而不是 1 小时过期的签名链接。可用 `file.isPublic()` 判断是否公开。
- **读取内容：** `file.name()`、`file.type()`、`file.size()`、`file.bytes()`。经预签名直传、超过 25 MB 的文件调用 `bytes()` 会被拒绝，请改发它的 `url`。
- **删除文件：** 在 `@Write` 或 `job.save` 事务中先删掉引用它的业务行，再调 `file.delete()`，即可删除文件字节（若在 S3/R2 上，事务提交后自动删除远端对象）并释放配额空间。
- **浏览器直传 S3/R2：** 配置对象存储后，调用 `POST /api/blade/files/presign` 传入 `{ "name", "type", "size" }`，校验配额后返回 `{ id, uploadUrl, method: "PUT", headers, url }`，大文件（最大 5 GB）可直接 PUT 到 S3/R2，不经 Java 内存缓冲。
- **固定地址：** 给读取方法指定路径 `@Read(path = "/document/{id}")` 并直接返回 `Upload`。只要方法允许访问，这个地址就会直接返回文件本身。

## 谁能下载

谁从方法拿到了这个 `Upload`，谁就能下载。返回里的链接有效期为 1 小时（标记为公开且配了 `S3_PUBLIC_URL` 的除外）。

## 限制

- 经 `POST /api/blade/files` 上传单文件上限 25 MB（配置 S3/R2 后经 `POST /api/blade/files/presign` 直传上限 5 GB）。单用户总配额 1 GB，邮箱未验证用户 50 MB。
- 带 `Content-Length` 且放不下的上传，在读请求体之前就被拒绝。上传会先读进内存，所以同时进行的上传有上限（至多占四分之一堆内存），超出返回 503。
- 整个程序默认总配额 10 GB，由 `BLADE_FILES_GB` 控制。它和所有访客共用的 1 GB 在写入前检查，同一时刻的并发上传可能略微超出。可在 `/blade` 或环境变量里配置 `S3_ENDPOINT`、`S3_BUCKET`、`S3_REGION`（默认 `auto`）、`S3_ACCESS_KEY_ID`、`S3_SECRET_ACCESS_KEY` 及可选的 `S3_PUBLIC_URL`，兼容 Cloudflare R2、AWS S3、阿里云 OSS 与 MinIO。另见 [S3 存储大文件](s3.md)。
- PNG、JPEG、GIF、WebP、PDF、MP4 和 MP3 会在浏览器直接打开，其他类型触发下载。

## 下一步

- [用 S3 存大文件](s3.md)
- [Webhook 与自定义路径](webhooks.md)
- [各项上限](limits.md)
