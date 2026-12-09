"""The homepage copy. Every pair is (English, Chinese). Code on the page is cut from src/photo/ by make.py."""
# title, text, what the program printed: (from tools/mist.sh and KillTest, 2026-12-09); the last line is the outcome
WHY = [
    (('A wrong name stops at startup', '名字写错，启动不了'),
     ('We misspelled a column. Blade checks every SQL statement against the real tables before it takes a visitor.',
      '我们故意写错一个列名。Blade 启动时拿真实的表核对每一条 SQL，没通过就不接待访客。'),
     'Photos.java:74: keep has SQL that does not fit the tables: update photo set cutuot = ? …\ncolumn "cutuot" of relation "photo" does not exist.'),
    (('A crash never charges twice', '服务器挂了，也只扣一次'),
     ('We killed the server 0.4 seconds after the charge. The job went on from the last finished step.',
      '扣完一张后 0.4 秒，我们强杀了服务器。重启后任务从做完的那一步接着跑。'),
     'kill -9  400 ms after the charge, photo not finished\nrestart  photo finished after 23 s, charged 1 time'),
    (('A bad release stays offline', '会弄坏线上的版本，发不上去'),
     ('The new version drops a column the old one still reads. Blade does not start it, and the old one keeps running.',
      '新版本删了旧版本还在读的列。Blade 不让它启动，旧版本照常运行。'),
     'db/002-tidy.sql would break the version that is running now. …\ncolumn "original" does not exist.\nOnly add in this release, and remove in the next.'),
]

# what people want to know before they try it, the doubt first; answers follow docs/CONTRACT.md
ASK = [
    (('Next.js and Supabase work for me. Why switch?', '我用 Next.js 加 Supabase 挺好，<wbr>为什么换？'),
     ('If they do, stay. Blade is for when your agent writes faster than you can review, and you don’t want customers to find the double charge.',
      '挺好就不用换。Agent 写得比你看得快，不想让客户先撞上重复扣款，再换 Blade。')),
    (('I don’t know Java. Is that a problem?', '我不会 Java，行吗？'),
     ('No. Your agent writes it, and Blade brings Java 27 itself. We chose Java because the compiler catches much of what an agent gets wrong.',
      '行。代码由 Agent 写，Java 27 由 Blade 自带。选 Java，是因为 Agent 写错的很多地方，编译器当场就能挑出来。')),
    (('No model was trained on Blade 3. How can it write it?', '模型没学过 Blade 3，<wbr>怎么会写？'),
     ('The docs are installed along with Blade. Your agent reads the page it needs, and <code>blade check</code> tells it what is still wrong.',
      '文档跟着 Blade 一起装好。Agent 用到哪页读哪页，写完跑 <code>blade check</code>，有错会直接指出。')),
    (('How do I know it works if I don’t read the code?', '不看代码，<wbr>怎么知道它做对了？'),
     ('Your agent writes a test for each thing you ask for, named in plain words. You read the list and click through the site yourself.',
      '你提的每个要求，Agent 都写一条大白话测试。你看清结果，再自己把网站点一遍。')),
    (('What if I need something Blade doesn’t have?', 'Blade 没有的功能怎么办？'),
     ('Add a Java library or a React package, or call another service. The photo site uses a Java library to run its model.',
      '加 Java 库、加 React 组件，或者调别的服务。上面的抠图网站就是加了一个 Java 库来跑模型。')),
    (('Can I trust login and payments written by an agent?', 'Agent 写的登录和收款，<wbr>敢用吗？'),
     ('Your agent doesn’t write the login. Passwords, sessions, two-factor and rate limits come with Blade. Card numbers stay with Stripe.',
      '登录不用 Agent 写，密码、会话、两步验证和限流都是 Blade 自带的。卡号只留在 Stripe。')),
    (('What does it cost, and where does it run?', '要花多少钱？<wbr>跑在哪？'),
     ('Blade is free and open source. You pay for your server and for the models you use. It’s one container and one Postgres.',
      'Blade 免费开源。你付服务器和模型的钱。线上就是一个容器加一个 Postgres。')),
    (('Can I leave?', '以后不想用了呢？'),
     ('Your data is in your own Postgres, in tables you can read with any tool. Pages are plain React. The server code uses Blade, so you would rewrite that part.',
      '数据在你自己的 Postgres 里，什么工具都能读。页面就是普通的 React。服务端用了 Blade 的写法，那部分要重写。')),
]
TODAY = ('Can I use it today?', '今天能用吗？')
TODAY_A = (('Yes — build from source on <a href="{repo}">GitHub</a> today, or watch releases for prebuilt installers of {version}.',
            '可以。现在就能从 <a href="{repo}">GitHub</a> 源码构建体验，也可以关注发版获取 {version} 预编译安装包。'),
           ('Yes. Copy the sentence for your agent; it installs Blade {version} and starts.', '能。把那句话复制给你的 Agent，它会装好 Blade {version} 并开始做。'))
