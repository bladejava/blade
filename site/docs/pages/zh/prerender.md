# 预渲染页面

把页面列进 `web/prerender.txt`，打开就是完整 HTML，搜索引擎和链接预览都能读。

## 在 web/prerender.txt 中声明路由

```text
/
/pricing
/tools/remove-background
```

一行一个地址，构建程序时生成。

## 无 .html 的干净地址

地址不带 `.html`。不是文件的地址都由页面来答，所以刷新后链接照样能用。

## 限制

- 上千个来自数据库的公开页面，用 [Next.js 放前面](separate-page.md)。
- sitemap 和 RSS 用[自定义地址](webhooks.md)的读方法来做。

## 继续阅读

- [独立前端](separate-page.md)
- [做一个付费照片工具站](photo-tool.md)
- [Webhook 和自定义路径](webhooks.md)
