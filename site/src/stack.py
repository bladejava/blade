"""What is included, on the homepage: docs page, name, one line."""
import json, pathlib
LOGIN = ('Password, Google and 2FA', '账密、Google、2FA') if json.loads((pathlib.Path(__file__).parent/'../release.json').read_text())['oauth'] else ('Password and 2FA', '账密和两步验证')
STACK = [
 (('Build', '写程序'), [
  ('project', ('Project', '工程'), ('Runs the moment it is made', '建好就能跑')),
  ('database', ('Database', '数据库'), ('Postgres and plain SQL', 'Postgres，直接写 SQL')),
  ('tables', ('Table changes', '改表'), ('One SQL file per change', '一次改动一个 SQL 文件')),
  ('read-write', ('API', '接口'), ('One method, OpenAPI included', '一个方法一个接口，带 OpenAPI')),
  ('blade-ts', ('Pages', '页面'), ('React, typed from your Java', 'React，类型来自 Java')),
  ('login', ('Login', '登录'), LOGIN),
  ('tests', ('Tests', '测试'), ('Named in plain words', '名字就是一句话'))]),
 (('Work that takes time', '要花时间的事'), [
  ('jobs', ('Queue', '队列'), ('One method, no Redis', '一个方法，不用 Redis')),
  ('ask', ('Approvals', '审批'), ('One line that waits for a yes', '一行，等人点头')),
  ('steps', ('Retries', '重试'), ('One line, finished steps stay done', '一行，做完的不重做')),
  ('hear', ('News from outside', '等外部消息'), ('Waits for days, survives a restart', '等几天也行，重启不忘')),
  ('schedules', ('Schedules', '定时'), ('Written on the method', '时间写在方法上')),
  ('webhooks', ('Webhooks', 'Webhook'), ('Stripe and others call a method', 'Stripe 等直接调你的方法')),
  ('progress', ('Live progress', '实时进度'), ('Steps and model text as they come', '步骤和模型输出边做边显示'))]),
 (('Connect', '接别的东西'), [
  ('models', ('Models', '模型'), ('Claude, OpenRouter, DeepSeek', 'Claude、OpenRouter、DeepSeek')),
  ('mcp', ('MCP', 'MCP'), ('Claude calls your methods', 'Claude 直接调你的方法')),
  ('agents', ('Your coding agent', '你的编程 Agent'), ('Connected in the folder', '打开目录就连上')),
  ('files', ('Files', '文件'), ('Upload up to 25 MB', '上传，单个 25 MB 以内')),
  ('mail', ('Mail', '邮件'), ('One line, any SMTP service', '一行，任何 SMTP 服务')),
  ('stripe', ('Payments', '收款'), ('Stripe, with code to copy', 'Stripe，代码可以直接抄')),
  ('settings', ('Settings', '设置'), ('Keys and switches, no restart', '密钥和开关，改了不用重启'))]),
 (('Deploy', '部署'), [
  ('dokploy', ('Deploy', '部署'), ('git push', 'git push')),
  ('docker', ('One container', '一个容器'), ('Page and server together, no Node', '页面和服务端在一起，不用 Node')),
  ('startup-checks', ('New versions', '发新版'), ('If it fails, the old one stays', '起不来就留着旧版')),
  ('backups', ('Backups', '备份'), ('One database has everything', '所有东西都在一个库里')),
  ('who', ('Rate limits', '限流'), ('For each user, and for all', '按用户限，也能限总数')),
  ('logs', ('Logs and errors', '日志和报错'), ('JSON lines and OpenTelemetry', 'JSON 日志，OpenTelemetry')),
  ('stuck', ('Alerts', '告警'), ('New errors and stuck work', '新错误、卡住的事'))]),
]
