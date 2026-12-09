let activeTab = 'questions';
function showMsg(text, kind) {
  const b = document.getElementById('banner');
  b.innerHTML = text ? '<div class="msg ' + kind + '">' + esc(text) + '</div>' : '';
}
async function logout() {
  await apiFetch('/api/blade/logout', { method: 'POST', body: '{}' });
  location.href = '/blade/login';
}
const tabButtons = Array.from(document.querySelectorAll('.tab'));
tabButtons.forEach((btn, idx) => {
  btn.addEventListener('click', () => selectTab(btn.dataset.tab));
  btn.addEventListener('keydown', (ev) => {
    if (ev.key === 'ArrowRight' || ev.key === 'ArrowLeft') {
      ev.preventDefault();
      const next = tabButtons[(idx + (ev.key === 'ArrowRight' ? 1 : tabButtons.length - 1)) % tabButtons.length];
      next.focus();
      selectTab(next.dataset.tab);
    }
  });
});
function selectTab(tab) {
  activeTab = tab;
  showMsg('', '');
  tabButtons.forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === tab)));
  render();
}
async function render() {
  const el = document.getElementById('panel');
  el.innerHTML = '<div class="muted">Loading...</div>';
  try {
    if (activeTab === 'questions') await renderQuestions(el);
    else if (activeTab === 'settings') await renderSettings(el);
    else if (activeTab === 'jobs') await renderJobs(el);
    else if (activeTab === 'users') await renderUsers(el);
    else if (activeTab === 'tables') await renderTables(el);
    else if (activeTab === 'actions') await renderActions(el);
    else if (activeTab === 'mail') await renderMail(el);
    else if (activeTab === 'errors') await renderErrors(el);
    else if (activeTab === 'usage') await renderUsage(el);
    else if (activeTab === 'tokens') await renderTokens(el);
  } catch (e) {
    showMsg(e.message, 'err');
    el.innerHTML = '';
  }
}
async function renderQuestions(el) {
  const data = await apiFetch('/api/blade/questions');
  if (!data.questions.length) { el.innerHTML = '<div class="card">No pending questions.</div>'; return; }
  el.innerHTML = data.questions.map(q =>
    '<div class="card"><div class="row"><strong>Job #' + q.job + '</strong><span class="badge">' + esc(q.action) + '</span>'
    + (q.role ? '<span class="badge">role: ' + esc(q.role) + '</span>' : '')
    + '</div><p>' + esc(q.question) + '</p><div class="row">'
    + '<button class="btn primary" onclick="answerJob(' + q.job + ',true)">Approve</button>'
    + '<button class="btn danger" onclick="answerJob(' + q.job + ',false)">Decline</button></div></div>'
  ).join('');
}
async function answerJob(id, yes) {
  try {
    await apiFetch('/api/blade/jobs/' + id, { method: 'POST', body: JSON.stringify({ answer: yes }) });
    showMsg('Answered job #' + id, 'ok');
    render();
  } catch (e) { showMsg(e.message, 'err'); }
}
async function renderSettings(el) {
  const data = await apiFetch('/api/blade/settings');
  el.innerHTML = data.settings.map(s => {
    const fields = s.fields.map(f => {
      const lock = f.lockedByEnv ? ' <span class="badge warn">Fixed by ' + esc(f.envName) + '</span>' : '';
      const unread = f.unreadable ? '<div class="msg err">' + esc(f.error || 'Cannot decrypt with current BLADE_SECRET') + '</div>' : '';
      let input = '';
      const dis = f.lockedByEnv ? ' disabled' : '';
      if (f.type === 'boolean') {
        input = '<select name="' + esc(f.name) + '"' + dis + '><option value="">--</option><option value="true"' + (f.value === true ? ' selected' : '') + '>true</option><option value="false"' + (f.value === false ? ' selected' : '') + '>false</option></select>';
      } else if (f.options && f.options.length) {
        input = '<select name="' + esc(f.name) + '"' + dis + '><option value="">--</option>' + f.options.map(o => '<option value="' + esc(o) + '"' + (f.value === o ? ' selected' : '') + '>' + esc(o) + '</option>').join('') + '</select>';
      } else if (f.secret) {
        const ph = f.unreadable ? 'Unreadable: enter new secret to replace' : (f.hasValue ? 'Set (leave blank to keep unchanged)' : 'Enter secret');
        input = '<input type="password" name="' + esc(f.name) + '" placeholder="' + esc(ph) + '" autocomplete="off"' + dis + '>';
      } else {
        input = '<input type="text" name="' + esc(f.name) + '" value="' + esc(f.value ?? '') + '"' + dis + '>';
      }
      return '<div class="field"><label>' + esc(f.name) + (f.optional ? ' <span class="muted">(optional)</span>' : '') + lock + '</label>' + unread + input + '</div>';
    }).join('');
    const miss = s.missing.length ? '<span class="badge warn">Missing: ' + esc(s.missing.join(', ')) + '</span>' : '<span class="badge ok">Configured</span>';
    return '<form class="card" onsubmit="saveSetting(event,' + JSON.stringify(s.name) + ',' + s.version + ')"><div class="row"><h3>' + esc(s.name) + '</h3>' + miss + '<span class="muted">v' + s.version + '</span></div>' + fields + '<button type="submit" class="btn primary">Save ' + esc(s.name) + '</button></form>';
  }).join('');
}
async function saveSetting(ev, name, version) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  const values = {};
  for (const [k, v] of fd.entries()) values[k] = v;
  try {
    await apiFetch('/api/blade/settings/' + encodeURIComponent(name), { method: 'POST', body: JSON.stringify({ version, values }) });
    showMsg('Saved ' + name, 'ok');
    render();
  } catch (e) { showMsg(e.message, 'err'); }
}
async function renderJobs(el) {
  const data = await apiFetch('/api/blade/jobs');
  if (!data.jobs.length) { el.innerHTML = '<div class="card">No jobs yet.</div>'; return; }
  el.innerHTML = data.jobs.map(j => {
    const cls = j.state === 'stuck' || j.state === 'failed' ? 'danger' : (j.state === 'unset' || j.state === 'asking' ? 'warn' : 'ok');
    let controls = '';
    if (j.answers) {
      controls = '<div class="row">' + j.answers.map(a => {
        if (a === 'happened') return '<button class="btn primary" onclick="settleHappened(' + j.job + ')">Happened</button>';
        if (a === 'not happened') return '<button class="btn" onclick="settleJob(' + j.job + ',{happened:false})">Not happened</button>';
        if (a === 'retry') return '<button class="btn primary" onclick="settleJob(' + j.job + ',{retry:true})">Retry</button>';
        if (a === 'stop') return '<button class="btn danger" onclick="settleJob(' + j.job + ',{stop:true})">Stop</button>';
        return '';
      }).join('') + '</div>';
    }
    return '<div class="card"><div class="row"><strong>#' + j.job + ' ' + esc(j.action) + '</strong><span class="badge ' + cls + '">' + esc(j.state) + '</span>'
      + '<button class="btn" onclick="showJobSteps(' + j.job + ',this)">Steps</button></div>'
      + (j.reason ? '<p class="muted">' + esc(j.reason) + '</p>' : '')
      + (j.error ? '<p class="muted">' + esc(j.error) + '</p>' : '')
      + controls + '<div id="steps-' + j.job + '"></div></div>';
  }).join('');
}
async function showJobSteps(id) {
  const detail = await apiFetch('/api/blade/jobs/' + id);
  document.getElementById('steps-' + id).innerHTML = '<pre>' + esc(JSON.stringify(detail.steps || [], null, 2)) + '</pre>';
}
async function settleJob(id, body) {
  try {
    await apiFetch('/api/blade/jobs/' + id, { method: 'POST', body: JSON.stringify(body) });
    showMsg('Updated job #' + id, 'ok');
    render();
  } catch (e) { showMsg(e.message, 'err'); }
}
async function settleHappened(id) {
  const raw = prompt('Enter JSON result (leave empty for null):', 'null');
  if (raw === null) return;
  try {
    await settleJob(id, { happened: true, result: raw.trim() ? JSON.parse(raw) : null });
  } catch (e) { showMsg(e.message, 'err'); }
}
async function renderUsers(el) {
  const data = await apiFetch('/api/blade/admin/users');
  const roles = data.roles || [];
  const inviteBtn = '<div class="card"><div class="row"><button class="btn primary" onclick="makeInvite()">Create Invite Link</button><span id="invite-out" class="mono"></span></div></div>';
  const rows = data.users.map(u => {
    const roleChecks = roles.map(r => '<label style="margin-right:8px"><input type="checkbox" ' + ((u.roles || []).includes(r) ? 'checked ' : '') + 'onchange="toggleRole(' + u.id + ',' + JSON.stringify(r) + ',this.checked)"> ' + esc(r) + '</label>').join('') || '<span class="muted">none</span>';
    return '<tr><td>' + u.id + '</td><td>' + esc(u.name) + (u.admin ? ' <span class="badge">admin</span>' : '') + (u.blocked ? ' <span class="badge danger">blocked</span>' : '') + '</td><td>' + esc(u.email) + '</td><td>' + roleChecks + '</td><td class="row">'
      + '<button class="btn" onclick="resetUser(' + u.id + ')">Reset link</button>'
      + '<button class="btn ' + (u.blocked ? '' : 'danger') + '" onclick="blockUser(' + u.id + ',' + (!u.blocked) + ')">' + (u.blocked ? 'Unblock' : 'Block') + '</button></td></tr>';
  }).join('');
  el.innerHTML = inviteBtn + '<div class="card scroll"><table><thead><tr><th>ID</th><th>User</th><th>Email</th><th>Roles</th><th>Actions</th></tr></thead><tbody>' + rows + '</tbody></table></div>';
  window._usersCache = data.users;
}
async function makeInvite() {
  const res = await apiFetch('/api/blade/admin/invites', { method: 'POST', body: '{}' });
  document.getElementById('invite-out').textContent = location.origin + res.url;
}
async function resetUser(id) {
  const res = await apiFetch('/api/blade/admin/users/' + id + '/reset', { method: 'POST', body: '{}' });
  showMsg('Password reset link (works once): ' + location.origin + res.url, 'ok');
}
async function blockUser(id, blocked) {
  await apiFetch('/api/blade/admin/users/' + id + '/block', { method: 'POST', body: JSON.stringify({ blocked }) });
  showMsg(blocked ? 'Blocked user #' + id : 'Unblocked user #' + id, 'ok');
  render();
}
async function toggleRole(id, role, on) {
  const u = (window._usersCache || []).find(x => x.id === id);
  const next = new Set(u ? (u.roles || []) : []);
  if (on) next.add(role); else next.delete(role);
  await apiFetch('/api/blade/admin/users/' + id + '/roles', { method: 'POST', body: JSON.stringify({ roles: Array.from(next) }) });
  render();
}
async function renderTables(el) {
  const data = await apiFetch('/api/blade/admin/tables');
  if (!data.tables.length) { el.innerHTML = '<div class="card">No user tables yet.</div>'; return; }
  el.innerHTML = '<div class="card row">' + data.tables.map(t => '<button class="btn" onclick="loadTable(' + JSON.stringify(t.name) + ')">' + esc(t.name) + ' (' + t.rows + ')</button>').join('') + '</div><div id="table-view"></div>';
  loadTable(data.tables[0].name);
}
async function loadTable(name) {
  const data = await apiFetch('/api/blade/admin/tables/' + encodeURIComponent(name));
  const head = data.columns.map(c => '<th>' + esc(c) + '</th>').join('');
  const body = data.rows.map(r => '<tr>' + data.columns.map(c => '<td class="mono">' + esc(r[c] === null || r[c] === undefined ? '' : (typeof r[c] === 'object' ? JSON.stringify(r[c]) : r[c])) + '</td>').join('') + '</tr>').join('');
  document.getElementById('table-view').innerHTML = '<div class="card scroll"><h3>' + esc(name) + '</h3><table><thead><tr>' + head + '</tr></thead><tbody>' + body + '</tbody></table></div>';
}
async function renderActions(el) {
  const data = await apiFetch('/api/blade/admin/actions');
  el.innerHTML = data.actions.map((a, idx) => {
    const props = (a.schema && a.schema.properties) ? Object.keys(a.schema.properties) : [];
    const inputs = props.map(p => '<div class="field"><label>' + esc(p) + '</label><input type="text" name="' + esc(p) + '"></div>').join('');
    return '<form class="card" onsubmit="runAction(event,' + idx + ')"><div class="row"><strong>' + esc(a.name) + '</strong><span class="badge">' + esc(a.method) + ' ' + esc(a.path) + '</span><span class="muted">' + esc(a.who) + (a.role ? ' role:' + esc(a.role) : '') + '</span></div>'
      + (a.about ? '<p class="muted">' + esc(a.about) + '</p>' : '')
      + inputs + '<button type="submit" class="btn primary">Run</button><pre id="act-out-' + idx + '" style="display:none"></pre></form>';
  }).join('');
  window._actions = data.actions;
}
async function runAction(ev, idx) {
  ev.preventDefault();
  const a = window._actions[idx];
  const fd = new FormData(ev.target);
  const args = {};
  for (const [k, v] of fd.entries()) {
    if (v === '') continue;
    const prop = a.schema && a.schema.properties && a.schema.properties[k];
    if (prop && (prop.type === 'integer' || prop.type === 'number')) args[k] = Number(v);
    else if (prop && prop.type === 'boolean') args[k] = (v === 'true');
    else args[k] = v;
  }
  const outEl = document.getElementById('act-out-' + idx);
  outEl.style.display = 'block';
  try {
    let url = a.path;
    for (const [k, v] of Object.entries(Object.assign({}, args))) {
      if (url.includes('{' + k + '}')) { url = url.replace('{' + k + '}', encodeURIComponent(String(v))); delete args[k]; }
    }
    let res;
    if (a.method === 'GET') {
      const qs = new URLSearchParams(Object.entries(args).map(([k, v]) => [k, String(v)])).toString();
      res = await apiFetch(qs ? url + '?' + qs : url);
    } else {
      res = await apiFetch(url, { method: a.method, headers: { 'Idempotency-Key': 'blade-ui-' + Date.now() + '-' + Math.random() }, body: JSON.stringify(args) });
    }
    outEl.textContent = JSON.stringify(res, null, 2);
  } catch (e) { outEl.textContent = 'Error: ' + e.message; }
}
async function renderMail(el) {
  const data = await apiFetch('/api/blade/admin/mail');
  const note = data.smtpConfigured ? '<div class="msg ok">Mail delivery is configured. Queued mail is delivered automatically.</div>' : '<div class="msg">Local mail viewer (no mail provider is configured).</div>';
  if (!data.mail.length) { el.innerHTML = note + '<div class="card">No mail queued yet.</div>'; return; }
  el.innerHTML = note + data.mail.map(m =>
    '<div class="card"><div class="row"><strong>' + esc(m.subject) + '</strong><span class="badge">' + esc(m.state) + '</span><span class="muted">To: ' + esc(m.to) + '</span></div>'
    + (m.lastError ? '<div class="msg err">' + esc(m.lastError) + '</div>' : '')
    + '<pre>' + esc(m.plain) + '</pre></div>'
  ).join('');
}
async function renderErrors(el) {
  const data = await apiFetch('/api/blade/admin/errors');
  if (!data.errors.length) { el.innerHTML = '<div class="card">No errors recorded.</div>'; return; }
  const rows = data.errors.map(e =>
    '<tr><td class="mono">' + esc(e.place) + '</td><td><span class="badge">' + esc(e.source) + '</span></td><td>'
    + esc(e.message) + '</td><td>' + e.count + '</td><td class="mono">' + esc(e.firstSeen) + '</td><td class="mono">' + esc(e.lastSeen) + '</td></tr>'
  ).join('');
  el.innerHTML = '<div class="card scroll"><table><thead><tr><th>Place</th><th>Source</th><th>Message</th><th>Count</th><th>First seen</th><th>Last seen</th></tr></thead><tbody>' + rows + '</tbody></table></div>';
}
let usageWindow = 'today';
function fmtNum(n) { return Number(n || 0).toLocaleString('en-US'); }
function usageStatsCard(title, s) {
  const total = Number(s.totalInputTokens || 0) + Number(s.totalOutputTokens || 0);
  return '<div class="card" style="flex:1 1 260px;margin-bottom:0">'
    + '<div class="row" style="justify-content:space-between"><strong>' + esc(title) + '</strong><span class="badge">' + fmtNum(s.totalCalls) + ' calls</span></div>'
    + '<div class="row" style="margin-top:8px"><span class="badge ok">Total ' + fmtNum(total) + ' tok</span>'
    + '<span class="muted">In ' + fmtNum(s.totalInputTokens) + ' / Out ' + fmtNum(s.totalOutputTokens) + '</span></div>'
    + '<div class="row" style="margin-top:6px"><span class="muted">Users: ' + fmtNum(s.uniqueUsers) + '</span>'
    + '<span class="muted">Duration: ' + fmtNum(s.totalDurationMs) + ' ms</span></div></div>';
}
async function renderUsage(el) {
  window._usageData = await apiFetch('/api/blade/admin/usage');
  drawUsage(el);
}
function setUsageWindow(win) {
  usageWindow = win;
  drawUsage(document.getElementById('panel'));
}
function drawUsage(el) {
  const data = window._usageData;
  if (!data) return;
  const s = usageWindow === 'daily' ? data.daily : data.today;
  const summary = '<div class="row" style="align-items:stretch;margin-bottom:16px">'
    + usageStatsCard('Today (UTC)', data.today)
    + usageStatsCard('Last 24h', data.daily) + '</div>';
  const toggle = '<div class="card row">'
    + '<button type="button" class="btn' + (usageWindow === 'today' ? ' primary' : '') + '" onclick="setUsageWindow(\'today\')">Today (UTC)</button>'
    + '<button type="button" class="btn' + (usageWindow === 'daily' ? ' primary' : '') + '" onclick="setUsageWindow(\'daily\')">Last 24h</button>'
    + '<span class="muted mono">' + esc(s.since) + ' .. ' + esc(s.until) + '</span></div>';
  const modelRows = (s.byModel || []).map(m =>
    '<tr><td class="mono">' + esc(m.model) + '</td><td>' + fmtNum(m.calls) + '</td><td>' + fmtNum(m.inputTokens)
    + '</td><td>' + fmtNum(m.outputTokens) + '</td><td><strong>' + fmtNum(m.inputTokens + m.outputTokens)
    + '</strong></td><td>' + fmtNum(m.totalDurationMs) + '</td><td>' + fmtNum(m.uniqueUsers) + '</td></tr>'
  ).join('');
  const modelsCard = '<div class="card scroll"><h3>By Model</h3>'
    + (modelRows ? '<table><thead><tr><th>Model</th><th>Calls</th><th>Input</th><th>Output</th><th>Total</th><th>Duration (ms)</th><th>Users</th></tr></thead><tbody>' + modelRows + '</tbody></table>'
      : '<div class="muted">No AI model calls in this window.</div>')
    + '</div>';
  const userRows = (s.topUsers || []).map(u =>
    '<tr><td>' + esc(u.name) + (u.guest ? ' <span class="badge">guest</span>' : '') + '</td><td class="mono">' + esc(u.email || '')
    + '</td><td>' + fmtNum(u.calls) + '</td><td>' + fmtNum(u.inputTokens) + '</td><td>' + fmtNum(u.outputTokens)
    + '</td><td><strong>' + fmtNum(u.inputTokens + u.outputTokens) + '</strong></td><td>' + fmtNum(u.totalDurationMs) + '</td></tr>'
  ).join('');
  const usersCard = '<div class="card scroll"><h3>Top Users</h3>'
    + (userRows ? '<table><thead><tr><th>User</th><th>Email</th><th>Calls</th><th>Input</th><th>Output</th><th>Total</th><th>Duration (ms)</th></tr></thead><tbody>' + userRows + '</tbody></table>'
      : '<div class="muted">No user calls in this window.</div>')
    + '</div>';
  el.innerHTML = summary + toggle + modelsCard + usersCard;
}
async function renderTokens(el) {
  const tokens = await apiFetch('/api/blade/tokens');
  const rows = tokens.map(t => '<tr><td>' + esc(t.name) + '</td><td class="mono">' + esc(t.createdAt) + '</td><td><button class="btn danger" onclick="delToken(' + t.id + ')">Delete</button></td></tr>').join('');
  el.innerHTML = '<form class="card" onsubmit="addToken(event)"><div class="field"><label>New API Token Name</label><input type="text" name="name" required placeholder="ci-agent"></div><button class="btn primary" type="submit">Create Token</button><div id="new-token"></div></form>'
    + '<div class="card scroll"><table><thead><tr><th>Name</th><th>Created</th><th></th></tr></thead><tbody>' + rows + '</tbody></table></div>';
}
async function addToken(ev) {
  ev.preventDefault();
  const name = new FormData(ev.target).get('name');
  const res = await apiFetch('/api/blade/createToken', { method: 'POST', body: JSON.stringify({ name }) });
  showMsg('Token created (shown once): ' + res.token, 'ok');
  render();
}
async function delToken(id) {
  await apiFetch('/api/blade/deleteToken', { method: 'POST', body: JSON.stringify({ id }) });
  render();
}
render();
