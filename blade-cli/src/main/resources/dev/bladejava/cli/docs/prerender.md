# Prerendered pages

List a page in `web/prerender.txt`, and it is full HTML from the start, for search engines and link previews.

## List routes in web/prerender.txt

```text
/
/pricing
/tools/remove-background
```

One address for each line. The pages are made when the program is built.

## Clean URLs without .html

Addresses have no `.html`. An address that is no file is answered by the page, so a link still works after a reload.

## Limits

- For thousands of public pages that come from the database, use [Next.js in front](separate-page.md).
- A sitemap or a feed is a read with [its own address](webhooks.md).

## Next steps

- [Separate frontend](separate-page.md)
- [Build a paid photo tool](photo-tool.md)
- [Webhooks and custom paths](webhooks.md)
