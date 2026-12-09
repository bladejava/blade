#!/usr/bin/env python3
"""Records examples/helper with Claude Code as the support agent, through Blade's MCP. record.py en|zh  (3 claude runs each)
The real program runs on 127.0.0.1:25311 with the database helper_demo. Claude Code signs in as the customer and calls its tools.
It stops at job.ask; the database is copied there, so that "yes" and "no" both go on from the same moment. raw/ keeps everything as it came."""
import atexit, urllib.parse, urllib.error, json, os, pathlib, signal, subprocess, sys, tempfile, time, urllib.request, http.cookiejar
H = pathlib.Path(__file__).resolve().parent; RAW = H/'raw'; LANG = sys.argv[1]
APP = pathlib.Path(__file__).resolve().parents[2]/'examples/helper'
R = pathlib.Path.home()/'.m2/repository'; AT = 'http://127.0.0.1:25311'
CP = ':'.join(['target/classes', '../../blade/target/classes'] + [str(R/j) for j in ('org/postgresql/postgresql/42.7.15/postgresql-42.7.15.jar', 'com/zaxxer/HikariCP/7.1.0/HikariCP-7.1.0.jar', 'org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar', 'org/slf4j/slf4j-jdk14/2.0.20/slf4j-jdk14-2.0.20.jar')])
SHOP = dict(
    en=dict(customer='Ann', docs=[('Refund policy', 'A faulty item is refunded in full within 30 days, and you can keep it. The shop approves every refund. The money arrives within 5 business days.'), ('Shipping', 'Orders leave within one business day and take 3 to 5 days.')],
            orders=[('Tripod', '89.00'), ('Studio lamp', '49.00')], asks='The studio lamp I got last week flickers. I want my money back.'),
    zh=dict(customer='小林', docs=[('退款 政策 refund policy', '30 天内，商品有问题可以全额退款，东西不用寄回。每笔退款都要店主同意。钱在 5 个工作日内到账。'), ('发货 shipping', '下单后一个工作日内发货，3 到 5 天送到。')],
            orders=[('三脚架', '89.00'), ('台灯', '49.00')], asks='上周买的台灯一直闪，我想退款。'))[LANG]
NEWS = 'The shop has answered job {}. Look at the job, then tell the customer how it went.'

def pg(*cmd, **kw): return subprocess.run(['docker', 'exec', '-i', 'blade-engine-pg', *cmd], check=True, capture_output=True, **kw).stdout
def fresh(dump=None):  # only ever touches helper_demo
    pg('psql', '-U', 'postgres', '-c', 'drop database if exists helper_demo'); pg('psql', '-U', 'postgres', '-c', 'create database helper_demo')
    if dump: pg('psql', '-U', 'postgres', '-q', '-v', 'ON_ERROR_STOP=1', 'helper_demo', input=dump)
def start():
    log = open(RAW/'server.log', 'a'); env = {k: v for k, v in os.environ.items() if not k.endswith('_API_KEY') and not k.startswith('MODEL')}
    p = subprocess.Popen([str(pathlib.Path.home()/'.local/share/jdks/temurin-27/bin/java'), '-Xmx256m', '-cp', CP, 'blade.Blade'], cwd=APP, stdout=log, stderr=log, env=env | dict(DATABASE_URL='postgres://postgres:blade@127.0.0.1:33997/helper_demo', PORT='25311'))
    atexit.register(p.kill)
    for _ in range(150):
        try: urllib.request.urlopen(AT + '/health'); return p
        except OSError: time.sleep(.2)
        if p.poll() is not None: break
    p.kill(); sys.exit('The program did not start, see raw/server.log')
def stop(p): p.send_signal(signal.SIGTERM); p.wait(30)
class Person:
    def __init__(self): self.web = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def __call__(self, path, body=None):
        q = urllib.request.Request(AT + path, None if body is None else json.dumps(body).encode(), {'Content-Type': 'application/json', 'Origin': AT})
        try: t = self.web.open(q).read().decode()
        except urllib.error.HTTPError as e: sys.exit(f'{path}: {e.code} {e.read().decode()}')
        return json.loads(t) if t else None
def claude(name, prompt, token, *more):
    with tempfile.NamedTemporaryFile('w', suffix='.json') as f:
        json.dump({'mcpServers': {'shop': {'type': 'http', 'url': AT + '/mcp', 'headers': {'Authorization': 'Bearer ' + token}}}}, f); f.flush()
        tools = ','.join('mcp__shop__' + t for t in ('search', 'myOrders', 'refund', 'blade_job'))
        work = pathlib.Path('/tmp/helper-record'); work.mkdir(exist_ok=True)
        out = subprocess.run(['claude', '-p', prompt, '--model', 'sonnet', '--system-prompt', (APP/'src/main/resources/think/support.md').read_text(), '--tools', '', '--allowedTools', tools, '--disallowedTools', 'mcp__shop__support,mcp__shop__placeOrder',
            '--mcp-config', f.name, '--strict-mcp-config', '--setting-sources', 'project', '--disable-slash-commands', '--output-format', 'stream-json', '--verbose', *more], cwd=work, capture_output=True, text=True, timeout=300, stdin=subprocess.DEVNULL)
    (RAW/f'{LANG}-{name}.jsonl').write_text(out.stdout)
    if out.returncode: sys.exit(f'claude failed: {out.stderr[-600:]} {out.stdout[-600:]}')
    return [json.loads(l) for l in out.stdout.splitlines() if l.startswith('{')]

if __name__ == '__main__':
    fresh(); app = start()
    owner, customer = Person(), Person()
    password = os.urandom(12).hex()
    first = owner('/api/blade/signup', dict(name='Owner', email='owner@example.com', password=password)); assert first['admin'], first
    customer('/api/blade/signup', dict(name=SHOP['customer'], email='customer@example.com', password=password))
    for title, body in SHOP['docs']: owner('/api/addDoc', dict(title=title, body=body))
    for item, amount in SHOP['orders']: customer('/api/placeOrder', dict(item=item, amount=amount))
    for q in ('refund faulty product', 'refund defective lamp return policy', '退款'): print(q, len(customer('/api/search?query=' + urllib.parse.quote(q))))
    if 'dry' in sys.argv: stop(app); sys.exit()
    token = customer('/api/blade/tokens', dict(name='Claude Code'))['token']
    def look(job): return dict(job=owner(f'/api/blade/jobs/{job}'), orders=customer('/api/myOrders'))
    said = claude('ask', SHOP['asks'], token); session = said[-1]['session_id']
    waiting = owner('/api/blade/questions')['questions']; print(waiting); assert len(waiting) == 1, 'nobody was asked'
    job = waiting[0]['job']; keep = dict(customer=SHOP['customer'], asks=SHOP['asks'], news=NEWS.format(job), before=look(job))
    stop(app); dump = pg('pg_dump', '-U', 'postgres', 'helper_demo')
    for name, yes in (('yes', True), ('no', False)):
        fresh(dump); app = start()
        owner(f'/api/blade/jobs/{job}', dict(answer=yes))
        while look(job)['job']['state'] not in ('done', 'failed'): time.sleep(.1)
        claude(name, NEWS.format(job), token, '--resume', session, '--fork-session'); keep[name] = look(job); stop(app)
    (RAW/f'{LANG}-program.json').write_text(json.dumps(keep, ensure_ascii=False, indent=1))
