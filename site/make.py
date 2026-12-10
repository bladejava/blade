#!/usr/bin/env python3
"""src -> dist/ (or OUT): the homepage in two languages, and the header, footer and pages of the docs.
`SITE=https://bladejava.dev python3 site/make.py docs draft` builds the complete site into site/dist/ for Cloudflare."""
import os, sys, re, json, html, gzip, shutil, hashlib, pathlib, textwrap, subprocess
from urllib.parse import urlparse
sys.dont_write_bytecode = True
M = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(M/'src'))
from stack import STACK
from words import WHY, ASK, TODAY, TODAY_A
from icons import ico
from docmap import TABS, PARTS

BLADE = pathlib.Path(os.environ.get('BLADE', M.parent)).resolve()
FACTS = json.loads((BLADE/'e2e/facts.json').read_text())
REPO = f"https://github.com/{FACTS['repo']}"
PORT = str(FACTS['port'])
SITE = os.environ.get('SITE', FACTS['site']).rstrip('/')
PUBLIC = not urlparse(SITE).path
DRAFT = 'draft' in sys.argv
R = json.loads((M/'release.json').read_text())
if PUBLIC and not DRAFT and not R['hour_measured']:
    sys.exit('release.json: hour_measured is false, and the headline says "an hour". Measure it first, or build with `draft`.')
if R['released'] and not all((M/'src'/f).exists() for f in ('install.sh', 'install.ps1')):
    sys.exit('release.json: released is true, but src/install.sh or src/install.ps1 is missing, and llms.txt sends every agent there.')

OUT = M/'dist' if PUBLIC else (M/'../next/m').resolve()
OUT.mkdir(parents=True, exist_ok=True)
D = M/'docs'
EN_DOCS = BLADE/'blade-cli/src/main/resources/dev/bladejava/cli/docs'
ZH_DOCS = D/'pages/zh'

read = lambda p: (M/'src'/p).read_text().strip()
SAY = ('Read {at}, ask me what I want to build, then build it and put it online.', '读 {at}，问我想做什么，然后做出来并上线。')
PAGE = ('Read {at} and use it for what I am building. If you do not know Blade yet, read {start} first.', '读 {at}，照着它做我的产品。还不了解 Blade 就先读 {start}。')
DOCS_ROOT = ('/m/docs', '/m/zh/docs')
DOCS = ('/m/docs/', '/m/zh/docs/')
HOME = ('/m/', '/m/zh')
MENU = [(tid, name, ('/' + slug) if slug else '') for tid, slug, name, _, _ in TABS]
LANG = ('en', 'zh')

def doc_path(s, i):
    return (ZH_DOCS if i else EN_DOCS) / (s + '.md')

SRC = {(s, i): doc_path(s, i).read_text() for _, _, _, _, groups in TABS for _, _, slugs in groups for s in slugs.split() for i in (0, 1)}

def info(s, i):
    x = SRC[s, i].split('\n')
    return x[0][2:].strip(), x[2].replace('`', '').strip()

def nb(t):
    if '<wbr>' not in t:
        return t
    return ''.join((' ' if '<wbr>' in p and ' ' in p else '' if '<wbr>' in p else f'<span class="nb">{p}</span>') for p in re.split(r'(\s*<wbr>\s*)', t) if p)

def fill(t, i, **v):
    t = re.sub(r'\[\[(.*?)\|(.*?)\]\]', lambda m: nb(m[1+i]), t, flags=re.S)
    for k, x in v.items():
        t = t.replace('{'+k+'}', x)
    return re.sub(r'\{i:(\w+)(?::(\w+))?\}', lambda m: ico(m[1], m[2] or ''), t)

def links(i):
    return ''.join(f'<li><a href="{DOCS_ROOT[i]}{to}" data-m="{id}">{name[i]}</a></li>' for id, name, to in MENU)

def base(i):
    return dict(
        version=R['version'],
        ver=[[' preview', ' 预览'][i], ''][R['released']],
        status=[['Preview', '预览版'][i], ['Released', '已发布'][i]][R['released']],
        home=HOME[i],
        other=HOME[1-i],
        docs=DOCS_ROOT[i],
        repo=REPO,
        logo=read('logo.svg'),
    )

def tab_sidebar(tab_id, i):
    _, _, name, _, groups = next(t for t in TABS if t[0] == tab_id)
    item = lambda s: f'<li><a href="{DOCS[i]}{s}">{info(s, i)[0]}</a></li>'
    sec = lambda gn, slugs: f'<div class="toc-section"><p class="toc-label">{gn[i]}</p><ul>{"".join(map(item, slugs.split()))}</ul></div>'
    return f'<nav class="toc" aria-label="{name[i]}">' + ''.join(sec(gn, slugs) for _, gn, slugs in groups) + '</nav>'

def copy(i, text, cls='btn'):
    return f'<button class="{cls} give" type="button" data-copy="{html.escape(text)}">{ico("copy", "c")}{ico("check", "y")}<span aria-live="polite"><span class="c">{["Copy for your agent", "复制给你的 Agent"][i]}</span><span class="y">{["Copied. Paste it.", "已复制，去粘贴"][i]}</span></span></button>'

def copy_doc(i, text):
    return f'<button class="btn sm quiet give" type="button" data-copy="{html.escape(text)}">{ico("copy", "c")}{ico("check", "y")}<span aria-live="polite"><span class="c">{["Copy<span class=\"short-label\"> .md</span><span class=\"full-label\"> for your agent</span>", "复制<span class=\"short-label\"> .md</span><span class=\"full-label\">给你的 Agent</span>"][i]}</span><span class="y">{["Copied<span class=\"full-label\">. Paste it.</span>", "已复制<span class=\"full-label\">，去粘贴</span>"][i]}</span></span></button>'

def chrome(i, inside='', **over):
    return fill(read('chrome.html'), i, **(base(i) | over), links=links(i), toc=inside)

def footer(i):
    return fill(read('footer.html'), i, **base(i))

def hashed(name, data):
    stem, dot, ext = name.rpartition('.')
    f = f'a/{stem}.{hashlib.sha256(data).hexdigest()[:8]}.{ext}'
    (OUT/f).parent.mkdir(exist_ok=True)
    (OUT/f).write_bytes(data)
    return '/m/' + f

def part(file, first, last):
    x = (M/'src/photo'/file).read_text().split('\n')
    a = next(n for n, l in enumerate(x) if first in l)
    b = next(n for n in range(a, len(x)) if x[n].startswith(last))
    return textwrap.dedent('\n'.join(x[a:b+1]))

SQL = part('001-start.sql', 'create table photo', ')')
JAVA = part('Photos.java', 'record Photo(', '    record Photo(') + '\n\n' + part('Photos.java', 'Photo keep(', '    }')
TSX = part('app.tsx', 'if (!sending && photo?.cutout)', '  if').replace('return <', 'return (\n  <').replace(' />;', ' />\n);').replace(' after=', '\n           after=')
SUPPORT = part('Support.java', '@Write(about = "Refund', '    }') + '\n\n' + part('Support.java', '@Write(value = ANY_USER, about = "Ask', '    }')

def hl(src, names):
    out = ''
    for x in re.split(r'("""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|//[^\n]*|@\w+)', src):
        e = re.sub(rf'\b({names})\b', r'<u>\1</u>', html.escape(x, quote=False))
        out += f'<i class="s">{e}</i>' if x.startswith('"') else f'<i class="m">{e}</i>' if x.startswith('//') else f'<i class="n">{x}</i>' if x.startswith('@') else e
    return out

for f in [*(M/'cutout/out').iterdir(), *(M/'cutout/photos').iterdir()]:
    if f.suffix in ('.avif', '.jpg', '.png', '.js'):
        hashed(f.name, f.read_bytes())
CUTOUT = hashed('cutout.js', (M/'cutout/out/cutout.js').read_bytes())

def own_css(n):
    css, found = re.subn(r'(?s)@layer utilities\{(.*?)\}(?=@property)', lambda m: f'@layer utilities{{#p-{n}{{{m[1]}}}}}', (M/n/f'out/{n}.css').read_text(), count=1)
    return css if found else sys.exit(f'{n}.css: no utilities layer to keep inside its panel')

APPS = [(n, json.loads((M/n/'meta.json').read_text())) for n in ('cutout', 'helper', 'wiki') if (M/n/'meta.json').exists() and (M/n/f'out/{n}.js').exists()]
trim = lambda t: '\n'.join(l.strip() for l in t.strip().split('\n'))
for n, x in APPS:
    if not any(trim(x['code']) in trim(f.read_text()) for f in BLADE.glob(f'examples/*/src/main/java/*/{x["file"]}')):
        sys.exit(f'{n}/meta.json: this code is not in {x["file"]}')

def tabs(i):
    if len(APPS) < 2:
        return ''
    return f'<div class="tabs" role="tablist" aria-label="{["Examples", "示例"][i]}">' + ''.join(
        f'<button type="button" role="tab" id="t-{n}" aria-controls="p-{n}" aria-selected="{str(not k).lower()}"{" tabindex=-1" * bool(k)}>{x["tab"][i]}</button>'
        for k, (n, x) in enumerate(APPS)
    ) + f'<span class="demo-tag"><i aria-hidden="true"></i>{["Built with Blade · Live demo", "用 Blade 做的真演示"][i]}</span></div>'

def said(i):
    return ''.join(f'<p data-app="{n}"{" hidden" * bool(k)}>{nb(x["said"][i])}</p>' for k, (n, x) in enumerate(APPS))

def panel(i, k, n, x):
    js_url = lambda: hashed(f'{n}.js', (M/n/f'out/{n}.js').read_bytes())
    css_url = lambda: hashed(f'{n}.css', own_css(n).encode())
    app = f'<div class="cutout">{(M/f"cutout/out/{LANG[i]}.html").read_text()}</div>' if n == 'cutout' else f'<div class="app" data-js="{js_url()}" data-css="{css_url()}"></div>'
    names = 'removeBackground|charge|keep|ask|markRefunded|search'
    line = lambda raw: re.sub('^    ', '<span class="in4">    </span>', (re.sub(r'\((.*)$', r'(<span class="tail">\1</span>', hl(raw, names), count=1) if len(raw) > 44 else hl(raw, names)))
    code = '\n'.join(map(line, x['code'].split('\n')))
    return f'<div data-app="{n}" id="p-{n}"{" hidden" * bool(k)}{f" role=tabpanel aria-labelledby=t-{n}" * (len(APPS) > 1)}>{app}<figure class="own"><pre class="code">{code}</pre><figcaption>{x["file"]}</figcaption><p class="note">{nb(x["note"][i])}</p></figure></div>'

def panels(i):
    return ''.join(panel(i, k, n, x) for k, (n, x) in enumerate(APPS))

def page(i):
    today = (TODAY, tuple(t.format(version='Blade ' + R['version'] if not R['released'] else R['version'], repo=REPO) for t in TODAY_A[R['released']]))
    quiet = f'<button class="copy ib" type="button" aria-label="{["Copy", "复制"][i]}">{ico("copy", "c")}{ico("check", "y")}</button>'
    proof = lambda t: (lambda a, _, b: f'{html.escape(a, quote=False)}\n<b>{html.escape(b, quote=False)}</b>')(*t.rpartition('\n'))

    def why_viz(idx, i):
        if idx == 0:
            return (f'<div class="viz" aria-hidden="true">'
                    f'<div class="v-bar"><span>{["STARTUP SQL CHECK", "启动 SQL 核对"][i]}</span><em class="v-bad">EXIT 1</em></div>'
                    f'<div class="v-diff"><span class="v-box">Photos.java:74<br><b class="v-err">cutuot</b></span>'
                    f'<span class="v-neq">≠</span>'
                    f'<span class="v-box">photo table<br><b class="v-ok">cutout</b></span></div></div>')
        if idx == 1:
            return (f'<div class="viz" aria-hidden="true">'
                    f'<div class="v-bar"><span>{["DURABLE CHECKPOINT", "断点续跑"][i]}</span><em class="v-ok">1× CHARGED</em></div>'
                    f'<div class="v-pipe"><span class="v-step is-ok">✓ charge</span><span class="v-kill">⚡ kill -9</span><span class="v-step is-run">↻ cutout</span><span class="v-step is-ok">✓ keep</span></div></div>')
        return (f'<div class="viz" aria-hidden="true">'
                f'<div class="v-bar"><span>{["SCHEMA GUARD", "发布安全门禁"][i]}</span><em class="v-warn">BLOCKED</em></div>'
                f'<div class="v-lanes">'
                f'<div class="v-lane is-ok"><i>v1</i><span>SELECT original</span><b>LIVE</b></div>'
                f'<div class="v-lane is-bad"><i>v2</i><span>DROP original</span><b>REFUSED</b></div></div></div>')

    STACK_ICONS = ('code', 'clock', 'plug', 'rocket')
    STACK_PEEK = ('mcp', 'jobs', 'mail', 'schedules')
    stack_tabs = ''.join(f'<button type="button" role="tab" aria-selected="{str(not k).lower()}"{" tabindex=-1" * bool(k)} data-cat="{k}" data-peek-link="{STACK_PEEK[k]}">{ico(ic)}<span>{g[i]}</span><small>{len(items)}</small></button>' for k, ((g, items), ic) in enumerate(zip(STACK, STACK_ICONS)))
    stack_panels = ''.join(f'<div class="list" data-cat-panel="{k}"{" hidden" * bool(k)}>' + ''.join(f'<a href="{DOCS[i]}{x[0]}"><b>{x[1][i]}</b><span>{x[2][i]}</span></a>' for x in items) + '</div>' for k, (_, items) in enumerate(STACK))
    PEEK = [
        ('mcp', ('Action / MCP', '接口与 MCP'), '@Write(about = "Book a room for one day.")\nvoid bookRoom(User me, long room, LocalDate day)'),
        ('jobs', ('Jobs', '长任务'), 'job.save(this::open, me.id());\njob.sleep(Duration.ofDays(14));'),
        ('approvals', ('Approvals', '人工审批'), 'if (job.ask("Refund $49 to Ann?"))\n    job.save(this::markRefunded, orderId);'),
        ('mail', ('Mail', '发邮件'), 'Mail.send(email, "You are invited",\n    "%s invites you. [Join](%s)", me.name(), url);'),
        ('schedules', ('Schedules', '定时任务'), '@Write(at = "*/10 * * * *")\nvoid expire() { Db.run("delete from hold where until < now()"); }'),
    ]
    peek_html = (f'<aside class="peek"><div class="peek-top"><span class="peek-lbl">{["One-line API preview", "一行代码速览"][i]}</span>'
                 f'<div class="peek-tabs" role="tablist" aria-label="{["API preview", "代码速览"][i]}">'
                 + ''.join(f'<button type="button" role="tab" aria-selected="{str(not k).lower()}"{" tabindex=-1" * bool(k)} data-peek="{pid}">{pname[i]}</button>' for k, (pid, pname, _) in enumerate(PEEK))
                 + '</div></div><div class="peek-stack">'
                 + ''.join(f'<pre class="term peek-code" data-peek-panel="{pid}"{" hidden" * bool(k)}>{hl(pcode, "save|sleep|ask|markRefunded|send|run|bookRoom")}</pre>' for k, (pid, _, pcode) in enumerate(PEEK))
                 + '</div></aside>')
    COMPOSE = hl(f"""# docker compose up --build
services:
  db:
    image: postgres:18
    environment:
      POSTGRES_USER: blade
      POSTGRES_DB: app
      POSTGRES_INITDB_ARGS: --locale=C.UTF-8
    volumes: [pgdata:/var/lib/postgresql]
  app:
    build: .
    restart: unless-stopped
    ports: ["${{PORT:-{PORT}}}:{PORT}"]
    depends_on:
      db: {{ condition: service_healthy }}
volumes:
  pgdata:""", f'postgres|blade|{PORT}|service_healthy')
    DOCKERFILE = hl(f"""FROM debian:stable-slim AS build
WORKDIR /src
COPY blade pom.xml ./
RUN ./blade fetch
COPY . .
RUN ./blade build

FROM debian:stable-slim
WORKDIR /app
COPY --from=build /src/target/blade-build /app
USER nobody
EXPOSE {PORT}
CMD ["/app/run"]""", f'blade|build|nobody|{PORT}|run')
    BOOTLOG = (f'<i class="m">$ docker compose up --build   # or git push</i>\n'
               f'<i class="n">✓</i> ./blade build   <i class="m">~70 MB image · Java 27 · no Node</i>\n'
               f'<i class="n">✓</i> db/001-start.sql <i class="m">applied · SQL checked against Postgres</i>\n'
               f'<i class="n">✓</i> listening on :{PORT}\n'
               f'<i class="n">✓</i> GET /health → <b>200 OK</b>')
    return fill(read('page.html'), i, docs=DOCS[i], repo=REPO,
        give=copy(i, SAY[i].format(at=SITE + '/llms.txt')),
        say=SAY[i].format(at='<a href="/m/llms.txt">llms.txt</a>'),
        tell=['This is all you tell your agent:', '跟你的 Agent 说这一句就够了：'][i],
        tabs=tabs(i), said=said(i), panels=panels(i), sql=hl(SQL, 'original|cutout'), java=hl(JAVA, 'original|cutout'), tsx=hl(TSX, 'original|cutout'), support=hl(SUPPORT, 'search|myOrders|refund|ask|think'), copy=quiet,
        why=''.join(f'<li class="card">{why_viz(idx, i)}<div class="why-body"><h3>{a[i]}</h3><p>{b[i]}</p></div><pre class="proof">{proof(c)}</pre></li>' for idx, (a, b, c) in enumerate(WHY)),
        asked=''.join(f'<div><dt>{nb(q[i])}</dt><dd>{a[i]}</dd></div>' for q, a in [*ASK, today]),
        stack_tabs=stack_tabs, stack=stack_panels,
        peek=peek_html, compose=COMPOSE, dockerfile=DOCKERFILE, bootlog=BOOTLOG,
        chrome=chrome(i), footer=footer(i)) + f'\n<script>{js}</script><script type="module" src="{CUTOUT}"></script>'

EARLY = '<script>try{const t=localStorage.getItem("blume-theme");if(t)document.documentElement.dataset.theme=t}catch{}</script>'

def HEAD(i, title, desc, at, en=None, zh=None, og=False):
    alts = f'<link rel="alternate" hreflang="en" href="{en}"><link rel="alternate" hreflang="zh-CN" href="{zh}"><link rel="alternate" hreflang="x-default" href="{en}">' if en and zh else ''
    og_tags = ''
    if og:
        og_img = f'{SITE}/og-image.png'
        og_url = f'{SITE}{"/zh" if i else "/"}'
        og_t = html.escape(['Blade — Say what you want to build', 'Blade — 说出你要做什么，一小时后它已经上线'][i], quote=True)
        og_d = html.escape(desc, quote=True)
        og_tags = (f'<meta property="og:type" content="website"><meta property="og:site_name" content="Blade">'
                   f'<meta property="og:title" content="{og_t}"><meta property="og:description" content="{og_d}">'
                   f'<meta property="og:url" content="{og_url}"><meta property="og:image" content="{og_img}">'
                   f'<meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">'
                   f'<meta property="og:image:alt" content="{og_t}"><meta name="twitter:card" content="summary_large_image">'
                   f'<meta name="twitter:title" content="{og_t}"><meta name="twitter:description" content="{og_d}">'
                   f'<meta name="twitter:image" content="{og_img}">')
    return f'<!doctype html>\n<html lang="{["en", "zh-CN"][i]}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"><link rel="canonical" href="{at}">{alts}{og_tags}<meta name="robots" content="noindex"><title>{title}</title><meta name="description" content="{desc}"><link rel="icon" href="{read("icon.txt")}">{EARLY}'

FIELD = hashed('field.js', '\n'.join(read(f) for f in ('grass.js', 'flat.js', 'field.js')).encode())
js = '\n'.join(read(f) for f in ('chrome.js', 'site.js')).replace('{field}', FIELD)
DESC = ('Say what you want to build. An hour later it’s online. The full-stack Java framework for coding agents.', '说出你要做什么，一小时后它已经上线。给编程 Agent 的 Java 全栈框架。')
PICS = json.loads((M/'cutout/out/pictures.json').read_text())['small']
HERO_PRELOAD = ''.join(f'<link rel="preload" as="image" type="image/avif" imagesrcset="{v["mob"]} 680w, {v["page"]} 960w, {v["big"]} 1440w" imagesizes="(max-width:640px) calc(100vw - 32px), 640px" fetchpriority="high">' for k, v in PICS.items() if '/dog.' in k)

HOME_FULL = (f'{SITE}/', f'{SITE}/zh')
for i, name in enumerate(('index.html', 'zh/index.html')):
    (OUT/name).parent.mkdir(exist_ok=True)
    (OUT/name).write_text(HEAD(i, 'Blade', DESC[i], HOME_FULL[i], HOME_FULL[0], HOME_FULL[1], og=True) + f'{HERO_PRELOAD}<link rel="preload" href="/m/fonts/geist.woff2" as="font" type="font/woff2" crossorigin><style>{own_css("cutout")}{read("chrome.css")}{read("site.css")}</style></head><body>\n{page(i)}</body></html>')

(OUT/'fonts').mkdir(exist_ok=True)
for f in (M/'fonts').glob('*.woff2'):
    shutil.copy2(f, OUT/'fonts'/f.name)
if (OUT/'fonts'/'OFL.txt').exists():
    (OUT/'fonts'/'OFL.txt').unlink()
shutil.copy2(D/'public'/'favicon.svg', OUT/'favicon.svg')
if (M/'src'/'favicon.ico').exists():
    shutil.copy2(M/'src'/'favicon.ico', OUT/'favicon.ico')
if (M/'src'/'og-image.png').exists():
    shutil.copy2(M/'src'/'og-image.png', OUT/'og-image.png')
if (M/'src'/'verify').is_dir():
    for f in (M/'src'/'verify').glob('*.txt'):
        shutil.copy2(f, OUT/f.name)
if (BLADE/'.github'/'assets').is_dir():
    (OUT/'assets').mkdir(exist_ok=True)
    for f in (BLADE/'.github'/'assets').glob('readme-header-*.png'):
        shutil.copy2(f, OUT/'assets'/f.name)

# docs: EN from blade-cli/src/main/resources/dev/bladejava/cli/docs/*.md, ZH from site/docs/pages/zh/*.md
url = lambda s, i: f'{SITE}{"/zh" * i}/docs/{s}.md'
front = lambda title, desc: f'---\ntitle: {json.dumps(title, ensure_ascii=False)}\ndescription: {json.dumps(desc, ensure_ascii=False)}\nmode: custom\n---\n\n'

def listed(i, h='##', parts=PARTS):
    return '\n\n'.join(f'{h} {name[i]}' + ''.join((f'\n\n{h}# {gn[i]}' if gn else '') + '\n\n' + '\n'.join(f'- [{info(s, i)[0]}]({url(s, i)}): {info(s, i)[1]}' for s in slugs.split()) for _, gn, slugs in groups) for _, name, _, groups in parts)

def listed_groups(i, groups, h='##'):
    return '\n\n'.join(f'{h} {gn[i]}\n\n' + '\n'.join(f'- [{info(s, i)[0]}]({url(s, i)}): {info(s, i)[1]}' for s in slugs.split()) for _, gn, slugs in groups)

def landing_md(i, title, desc, groups):
    blocks = []
    for gid, gn, slugs in groups:
        items = ''.join(f'<li><a href="{DOCS[i]}{s}"><b>{html.escape(info(s, i)[0])}</b><span>{html.escape(info(s, i)[1])}</span></a></li>' for s in slugs.split())
        blocks.append(f'## {gn[i]}\n\n<div class="parts"><section style="border-top:0;padding:4px 0 12px"><div class="groups"><div><ul>{items}</ul></div></div></section></div>')
    return front(title, desc) + '\n\n'.join(blocks) + '\n'

def landing_raw(i, title, desc, groups):
    return f'# {title}\n\n{desc}\n\n{listed_groups(i, groups)}\n'

LANDINGS = {
    '': (('Documentation', '文档'), ('Get running in five minutes, then learn every feature and its limits.', '五分钟先跑起来，再系统了解每个功能和限制。'), TABS[0][4]),
    'guides': (('Guides', '指南'), ('Every feature of Blade: how to use it, and its limits.', 'Blade 每个功能的完整用法与限制说明。'), TABS[0][4][1:]),
    'examples': (TABS[1][2], TABS[1][3], TABS[1][4]),
    'deploy': (TABS[2][2], TABS[2][3], [('deploy-list', ('Deployment guides', '部署指南'), TABS[2][4][0][2])]),
    'reference': (TABS[3][2], TABS[3][3], [('ref-list', ('API and lookup', 'API 与速查'), TABS[3][4][0][2])]),
}

shutil.rmtree(D/'content', ignore_errors=True)
for i, at in enumerate(('content/docs', 'content/zh/docs')):
    (D/at).mkdir(parents=True)
    for slug, (titles, descs, groups) in LANDINGS.items():
        fname = 'index.md' if slug == '' else f'{slug}.md'
        (D/at/fname).write_text(landing_md(i, titles[i], descs[i], groups))
    prefix = '/zh/docs/' if i else '/docs/'
    for (s, j), t in SRC.items():
        if i == j:
            parts = t.split('\n', 4)
            body = re.sub(r'\]\(([\w-]+)\.md(#[\w-]+)?\)', rf']({prefix}\1\2)', parts[4] if len(parts) > 4 else '')
            (D/at/(s + '.md')).write_text(front(*info(s, i)) + body)

where = {s: [tid, g, gn[0]] for tid, _, _, _, groups in TABS for g, gn, slugs in groups for s in slugs.split()}
group_names = {g: list(gn) for _, _, _, _, groups in TABS for g, gn, _ in groups}
tab_meta = {tid: dict(slug=slug, name=list(name)) for tid, slug, name, _, _ in TABS}
order = {tid: [dict(slug=s, title=[info(s, 0)[0], info(s, 1)[0]]) for _, _, slugs in groups for s in slugs.split()] for tid, _, _, _, groups in TABS}
sidebars = {tid: [tab_sidebar(tid, 0), tab_sidebar(tid, 1)] for tid, *_ in TABS}
icons_json = {k: ico(k) for k in ('list', 'down', 'edit', 'file', 'prev', 'arrow', 'copy', 'check')}

(D/'chrome.json').write_text(json.dumps(dict(
    css=read('chrome.css'),
    js=read('chrome.js'),
    repo=REPO,
    site=SITE,
    where=where,
    groupNames=group_names,
    tabMeta=tab_meta,
    order=order,
    sidebars=sidebars,
    icons=icons_json,
    header=[re.sub(r'<a class="skip".*?</a>', '', chrome(i, '{toc}', other='{other}')) for i in (0, 1)],
    copy=[copy_doc(i, PAGE[i].format(at='{at}', start=SITE + '/llms.txt')) for i in (0, 1)],
    footer=[footer(i) for i in (0, 1)],
), ensure_ascii=False))

# Single agent entrypoint: /llms.txt (quickstart guide + full EN & ZH docs index)
if R['released']:
    install_steps = (
        f"1. Ask the person what they want to build, if they have not said it. If there is a `PRODUCT.md`, read it.\n"
        f"2. Install Blade. It brings its own Java 27 into `~/.blade` and changes nothing else.\n"
        f"   - macOS, Linux: `curl -fsSL {SITE}/install.sh | sh`\n"
        f"   - Windows: `irm {SITE}/install.ps1 | iex`\n"
        f"3. Run `blade new <name>` and enter the folder.\n"
        f"4. Read `AGENTS.md` there, then follow `./blade docs`.\n"
    )
else:
    install_steps = (
        f"1. Ask the person what they want to build, if they have not said it. If there is a `PRODUCT.md`, read it.\n"
        f"2. Build and install Blade {R['version']} from source into the local Maven cache (source builds require JDK 27, Node 24+, and Postgres 16+; official release installers bundle Java 27 automatically):\n"
        f"   - `git clone {REPO}.git && cd blade`\n"
        f"   - `DATABASE_URL=postgres://postgres:blade@127.0.0.1:5432/postgres ./mvnw install`\n"
        f"3. Create and enter a project: `java -jar blade-cli/target/blade-cli.jar new <name> && cd <name>`\n"
        f"4. Read `AGENTS.md` there, run `./blade run` (default port `{PORT}`), and follow `./blade docs`.\n"
    )

AGENT_GUIDE = f"""# Blade

> {DESC[0]}

Blade is a full-stack Java framework for coding agents: Postgres 16+, login, typed React pages (TanStack Query via `blade.ts` and `blade.react.ts`), durable jobs, multi-provider AI models, and Streamable HTTP MCP in one project.

## Quickstart for coding agents

Is there already a `./blade` in the project folder? Run `./blade docs` and `./blade docs --find <word>` — the offline docs shipped with the project are the source of truth.

Otherwise, start a new project:

{install_steps}
Key conventions:
- Package: `dev.bladejava.*` (`@Read`, `@Write`, `Db.one` / `Db.list` / `Db.run` / `Db.page` / `Db.after`, `Job`, `User`, `Upload`, `Cache`, `Mail`, `Settings`, `Problem`).
- Tests: `Blade.run(...)` against Postgres, named in plain words.
- Frontend: `web/src/blade.ts` (zero-dependency client) and `web/src/blade.react.ts` (`query(...)`, `mutation(...)`, `usePages(...)`, `useJob(...)`).
- Default HTTP port: `{PORT}` (override with `PORT`).
- Source repository: {REPO}

{listed(0)}

# 中文

{listed(1)}
"""
(OUT/'llms.txt').write_text(AGENT_GUIDE)

if 'docs' in sys.argv:
    subprocess.run(['npx', 'blume', 'build'], cwd=D, check=True, env=os.environ | {'BLADE_BASE': '/' if PUBLIC else '/m'})
    for target in (OUT/'docs', OUT/'zh/docs', OUT/'_astro'):
        shutil.rmtree(target, ignore_errors=True)
    shutil.copytree(D/'dist'/'docs', OUT/'docs')
    shutil.copytree(D/'dist'/'zh'/'docs', OUT/'zh'/'docs')
    if (D/'dist'/'_astro').exists():
        shutil.copytree(D/'dist'/'_astro', OUT/'_astro')
        for f in OUT.glob('_astro/PageActions*.js'):
            f.unlink()
    if (D/'dist'/'blume-search.json').exists():
        shutil.copy2(D/'dist'/'blume-search.json', OUT/'blume-search.json')
    for f in [*OUT.glob('docs/**/*.mdx'), *OUT.glob('zh/docs/**/*.mdx'), *OUT.glob('docs/**/llms*.txt'), *OUT.glob('zh/docs/**/llms*.txt')]:
        f.unlink()
    for (s, i), t in SRC.items():
        base_dir = OUT/'zh'/'docs' if i else OUT/'docs'
        (base_dir/(s + '.md')).write_text(t)
    for i, root_names in enumerate((('docs.md', 'docs/index.md'), ('zh/docs.md', 'zh/docs/index.md'))):
        titles, descs, groups = LANDINGS['']
        raw = landing_raw(i, titles[i], descs[i], groups)
        for n in root_names:
            (OUT/n).write_text(raw)
        base_dir = OUT/'zh'/'docs' if i else OUT/'docs'
        for slug, (lt, ld, lg) in LANDINGS.items():
            if slug:
                (base_dir/(slug + '.md')).write_text(landing_raw(i, lt[i], ld[i], lg))
    gone = '<main class="w" id="main" style="padding:18vh 0;min-height:70vh"><h1>This page does not exist.</h1><p class="sub">Try the <a href="/m/docs">docs</a> or the <a href="/m/">homepage</a>.</p></main>'
    (OUT/'docs/404.html').write_text(HEAD(0, 'Not found - Blade', '', f'{SITE}/docs') + f'<style>{read("chrome.css")}{read("site.css")}</style></head><body>{chrome(0)}{gone}{footer(0)}<script>{read("chrome.js")}</script></body></html>')

if PUBLIC:
    if 'docs' in sys.argv:
        shutil.copy2(OUT/'docs/404.html', OUT/'404.html')
    blade_ver = R['version']
    blade_sha = os.environ.get('BLADE_CLI_SHA256', '').strip() or R.get('sha256', '')
    blade_sh = (BLADE/'blade-cli/src/main/resources/dev/bladejava/cli/blade').read_text().replace('@BLADE_VERSION@', blade_ver).replace('@BLADE_SHA256@', blade_sha).rstrip('\n')
    blade_cmd = (BLADE/'blade-cli/src/main/resources/dev/bladejava/cli/blade.cmd').read_text().replace('@BLADE_VERSION@', blade_ver).replace('@BLADE_SHA256@', blade_sha).rstrip('\r\n')
    for f in ('install.sh', 'install.ps1'):
        if (M/'src'/f).exists():
            rendered = (M/'src'/f).read_text().replace('@BLADE_VERSION@', blade_ver).replace('@BLADE_SHA256@', blade_sha).replace('@BLADE_SCRIPT@', blade_sh).replace('@BLADE_CMD_SCRIPT@', blade_cmd)
            (OUT/f).write_text(rendered)
    (OUT/'_headers').write_text(
        '/a/*\n  Cache-Control: public, max-age=31536000, immutable\n'
        '/_astro/*\n  Cache-Control: public, max-age=31536000, immutable\n'
        '/fonts/*\n  Cache-Control: public, max-age=604800\n'
        '/*\n  X-Content-Type-Options: nosniff\n  Referrer-Policy: strict-origin-when-cross-origin\n'
        '/*.md\n  Content-Type: text/markdown; charset=utf-8\n  Cache-Control: public, max-age=300\n'
        '/*.txt\n  Content-Type: text/plain; charset=utf-8\n  Cache-Control: public, max-age=300\n'
        '/*.sh\n  Content-Type: text/plain; charset=utf-8\n  Cache-Control: public, max-age=300\n'
        '/*.ps1\n  Content-Type: text/plain; charset=utf-8\n  Cache-Control: public, max-age=300\n'
        '/*.json\n  Content-Type: application/json; charset=utf-8\n'
        '/*.xml\n  Content-Type: application/xml; charset=utf-8\n'
    )
    NOINDEX = os.environ.get('NOINDEX') == '1' or '.workers.dev' in SITE
    if NOINDEX:
        (OUT/'robots.txt').write_text('User-agent: *\nDisallow: /\n')
    else:
        (OUT/'robots.txt').write_text(f'User-agent: *\nAllow: /\nSitemap: {SITE}/sitemap.xml\n')
        urls = [f'{SITE}/', f'{SITE}/zh', f'{SITE}/docs', f'{SITE}/zh/docs']
        for slug in ('guides', 'examples', 'deploy', 'reference'):
            urls.extend([f'{SITE}/docs/{slug}', f'{SITE}/zh/docs/{slug}'])
        for s in sorted({s for s, _ in SRC}):
            urls.extend([f'{SITE}/docs/{s}', f'{SITE}/zh/docs/{s}'])
        xml = ['<?xml version="1.0" encoding="UTF-8"?>', '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">']
        xml.extend(f'  <url><loc>{u}</loc></url>' for u in urls)
        xml.append('</urlset>\n')
        (OUT/'sitemap.xml').write_text('\n'.join(xml))
    inside = []
    for f in OUT.rglob('*'):
        if f.suffix not in ('.html', '.js', '.css', '.json', '.md', '.txt', '.svg', '.xml'):
            continue
        t = re.sub(r'(?<![\w.-])/m(?=/)', '', f.read_text())
        if not NOINDEX:
            t = re.sub(r'<meta name="robots" content="noindex"\s*/?>', '', t)
        f.write_text(t)
        inside += [f'{f.relative_to(OUT)}: {x}' for x in re.findall(r'(?:https?:)?//(?:100\.114|127\.0\.0\.1)[^\s"\'<)]*', t)] if f.suffix != '.js' or '/a/' in str(f) else []
    if inside:
        sys.exit('links into our own network:\n' + '\n'.join(inside))

print('script gzip', len(gzip.compress(js.encode())), 'page gzip', len(gzip.compress((OUT/'index.html').read_bytes())))
