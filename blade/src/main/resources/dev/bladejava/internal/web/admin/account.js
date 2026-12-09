function msg(t, k) { document.getElementById('msg').innerHTML = t ? '<div class="msg ' + k + '">' + esc(t) + '</div>' : ''; }
async function logout() { await apiFetch('/api/blade/logout', { method: 'POST', body: '{}' }); location.href = '/blade/login'; }
async function loadTokens() {
  const tokens = await apiFetch('/api/blade/tokens');
  document.getElementById('tokens').innerHTML = tokens.map(t =>
    '<div class="row" style="justify-content:space-between;padding:6px 0;border-bottom:1px solid var(--border)"><span>' + esc(t.name) + '</span><button class="btn danger" onclick="delTok(' + t.id + ')">Delete</button></div>'
  ).join('') || '<span class="muted">No tokens yet.</span>';
}
async function createTok(ev) {
  ev.preventDefault();
  const res = await apiFetch('/api/blade/createToken', { method: 'POST', body: JSON.stringify({ name: new FormData(ev.target).get('name') }) });
  msg('New token (copy now): ' + res.token, 'ok');
  loadTokens();
}
async function delTok(id) { await apiFetch('/api/blade/deleteToken', { method: 'POST', body: JSON.stringify({ id }) }); loadTokens(); }
async function setup2fa() {
  const res = await apiFetch('/api/blade/setup2fa', { method: 'POST', body: '{}' });
  document.getElementById('tfa-box').innerHTML = '<p class="mono">Secret: ' + esc(res.secret) + '</p><form onsubmit="enable2fa(event)" class="row"><input type="text" name="code" placeholder="6-digit code" required><button class="btn primary" type="submit">Enable</button></form>';
}
async function enable2fa(ev) {
  ev.preventDefault();
  try {
    const res = await apiFetch('/api/blade/enable2fa', { method: 'POST', body: JSON.stringify({ code: new FormData(ev.target).get('code') }) });
    document.getElementById('tfa-box').innerHTML = '<p>Save these 10 one-time recovery codes:</p><pre>' + esc(res.recoveryCodes.join('\n')) + '</pre>';
  } catch (e) { msg(e.message, 'err'); }
}
loadTokens();
