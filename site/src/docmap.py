"""The contents of the docs: top-level tabs, groups and page order. Titles come from docs/pages."""
TABS = [
 ('docs', '', ('Docs', '文档'),
  ('Get running in five minutes, then learn every feature and its limits.', '五分钟先跑起来，再系统了解每个功能和限制。'), [
   ('getting-started', ('Getting started', '快速开始'), 'what-is-blade install project agents'),
   ('server', ('Server', '服务端'), 'read-write types who database tables optional-sql files mail settings webhooks schedules'),
   ('long-jobs', ('Long jobs', '长任务'), 'jobs steps ask hear stuck changing-jobs'),
   ('login', ('Login', '登录'), 'login company-login own-login 2fa tokens'),
   ('pages', ('Pages', '页面'), 'blade-ts forms progress prerender separate-page'),
   ('ai', ('AI', 'AI'), 'models tools conversations spending mcp'),
   ('quality', ('Quality', '质量'), 'tests startup-checks security'),
  ]),
 ('examples', 'examples', ('Examples', '示例'),
  ('Complete products and third-party integrations, put together end to end.', '端到端的完整产品示例与常见第三方集成。'), [
   ('products', ('Products', '产品'), 'booking saas support-agent photo-tool approvals'),
   ('integrations', ('Integrations', '集成'), 'stripe openrouter music-images github-wechat s3 excel'),
  ]),
 ('deploy', 'deploy', ('Deploy', '部署'),
  ('Put your product online with git push and keep it running in production.', '用 git push 上线，并在生产环境稳定运行。'), [
   ('deploy', ('Deploy', '部署'), 'docker dokploy backups several-servers logs'),
  ]),
 ('reference', 'reference', ('Reference', '参考'),
  ('APIs, commands, environment variables, startup errors and limits.', 'API、命令行、环境变量、启动报错与各项上限速查。'), [
   ('reference', ('Reference', '参考'), 'java-api job-api blade-ts-api http-api cli environment errors limits'),
  ]),
]

# Five canonical parts (Getting started, Guides, Examples, Deploy, Reference) for llms.txt and index pages
PARTS = [
 ('getting-started', ('Getting started', '快速开始'), ('Up and running in five minutes.', '五分钟先跑起来。'), [('', None, 'what-is-blade install project agents')]),
 ('guides', ('Guides', '指南'), ('Every feature: how to use it, and its limits.', '每个功能怎么用，有什么限制。'), [
  ('server', ('Server', '服务端'), 'read-write types who database tables optional-sql files mail settings webhooks schedules'),
  ('long-jobs', ('Long jobs', '长任务'), 'jobs steps ask hear stuck changing-jobs'),
  ('login', ('Login', '登录'), 'login company-login own-login 2fa tokens'),
  ('pages', ('Pages', '页面'), 'blade-ts forms progress prerender separate-page'),
  ('ai', ('AI', 'AI'), 'models tools conversations spending mcp'),
  ('quality', ('Quality', '质量'), 'tests startup-checks security'),
 ]),
 ('examples', ('Examples', '示例'), ('Complete products and third-party integrations.', '完整产品示例和第三方集成。'), [
  ('products', ('Products', '产品'), 'booking saas support-agent photo-tool approvals'),
  ('integrations', ('Integrations', '集成'), 'stripe openrouter music-images github-wechat s3 excel'),
 ]),
 ('deploy', ('Deploy', '部署'), ('Put it online and keep it running.', '放到网上，稳定运行。'), [('', None, 'docker dokploy backups several-servers logs')]),
 ('reference', ('Reference', '参考'), ('APIs, commands, variables, errors and limits.', 'API、命令行、环境变量、报错与上限。'), [('', None, 'java-api job-api blade-ts-api http-api cli environment errors limits')]),
]
