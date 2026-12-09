# Runtime settings

A record that implements `Settings` is a form on `/blade`. A change counts from the next call, without a restart.

## Declare a Settings record

```java
package studio;

import dev.bladejava.*;

class Photos {
    record Sms(Secret key, String sender) implements Settings {}

    record Shop(int freePhotos, boolean open) implements Settings {
        Shop() { this(3, true); } // what it starts with
    }

    @Write void upload(User me, Upload photo) {
        if (!Settings.get(Shop.class).open()) throw new Problem("Closed until Monday.");
        Db.run("insert into photo (owner, file) values (?, ?)", me.id(), photo);
    }
}
```

Parts are text, numbers, `boolean`, enums, `Secret`, and `Optional` of these for what may stay empty. A `Problem` from the constructor is shown at the form.

## Built-in settings on /blade

Mail, models with their keys and limits, Google and company login, sign-up, two-factor login, alerts, file space, and the `at` and `limit` of each method.

## Lock settings with environment variables

A variable of the same name fixes a setting: `SMS_KEY` for the part `key` of `Sms`, or `SMTP_URL`. The page then shows it as fixed and cannot change it.

## Behavior when a setting is missing

The program starts. A call that needs the setting answers 503, a `save` or `retry` waits and goes on by itself, and a `once` is [stuck](stuck.md). `/blade` and the log name what is missing.

## Encrypt secrets with BLADE_SECRET

A `Secret` is encrypted with `BLADE_SECRET`, prints as `***`, and cannot be read back, only replaced. Use `value()` where you send it. Changing an address, such as `MODEL_URL`, empties the key that would be sent there.

## Limits

- `System.getenv` in the program is a startup mistake. The message shows the record to write instead.
- Call `Settings.get` in the method, not in a field or constructor: the value would be old after a change.
- `get` needs the whole record. Keep keys and switches in separate records.
- Renaming a part, or changing its type, empties it. `./blade check` says so.
- Only an admin in a browser changes settings. No token and no agent can.

## Next steps

- [Environment variables](environment.md)
- [Transactional email](mail.md)
- [Model calls](models.md)
- [Stuck jobs and recovery](stuck.md)
