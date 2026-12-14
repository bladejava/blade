# File uploads

A parameter of type `Upload` is a file. By default Blade keeps it in Postgres, so there is one backup and no second service. When you configure S3 or Cloudflare R2 (`S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`), Blade stores the file bytes in object storage automatically using built-in AWS SigV4 (zero extra dependencies) and keeps only metadata in Postgres.

## Store and serve uploaded files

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

On the page, pass the browser’s `File`:

```tsx
import { api } from "./blade";

export const Pick = () =>
  <input type="file" onChange={e => e.target.files?.[0] && api.documents.keep({ file: e.target.files[0] })} />;
```

## Common upload patterns

- **Make a file yourself:** `Upload.of("report.csv", "text/csv", bytes)`.
- **Public CDN files:** call `file.publicly()` (or `Upload.of(...).publicly()`). When `S3_PUBLIC_URL` is set, public files serialize to their long-lived CDN URL (`{S3_PUBLIC_URL}/{storage_key}`) instead of an expiring 1-hour signed link. Check with `file.isPublic()`.
- **Read it:** `file.name()`, `file.type()`, `file.size()`, `file.bytes()`. `bytes()` refuses a presigned file larger than 25 MB: hand out its `url` instead.
- **Delete it:** call `file.delete()` inside a `@Write` or `job.save` transaction after removing the row that holds its id, to remove the bytes (including the remote S3/R2 object after commit) and free quota space.
- **Direct browser uploads to S3/R2:** when object storage is configured, `POST /api/blade/files/presign` with `{ "name", "type", "size" }` checks quotas and returns `{ id, uploadUrl, method: "PUT", headers, url }` so large files (up to 5 GB) go straight to S3/R2 without buffering in Java memory.
- **A lasting address:** give the read its own address, `@Read(path = "/document/{id}")`, and return the `Upload`. The answer is the file itself, for as long as the method allows it.

## Who may download

Whoever gets the `Upload` from a method. The answer has an address that works for an hour.

## Limits

- 25 MB for one file via `POST /api/blade/files` (up to 5 GB via `POST /api/blade/files/presign` with S3/R2). 1 GB for one user, 50 MB while their address is not proven.
- An upload whose `Content-Length` does not fit is refused before its body is read. Uploads are read into memory, so only a few run at once (a quarter of the heap); more get 503.
- 10 GB for the whole program, the setting `BLADE_FILES_GB`. This and the 1 GB of all guests are checked before a write, so uploads at the same moment can pass them a little. Configure `S3_ENDPOINT`, `S3_BUCKET`, `S3_REGION` (default `auto`), `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, and optional `S3_PUBLIC_URL` on `/blade` or via environment variables for Cloudflare R2, AWS S3, Aliyun OSS, or MinIO. See also [S3](s3.md).
- PNG, JPEG, GIF, WebP, PDF, MP4 and MP3 open in the browser. Everything else is downloaded.

## Next steps

- [Store large files in S3](s3.md)
- [Webhooks and custom paths](webhooks.md)
- [Limits](limits.md)
