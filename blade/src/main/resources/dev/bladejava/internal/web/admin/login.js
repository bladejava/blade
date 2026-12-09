function msg(t, k) { document.getElementById('msg').innerHTML = t ? '<div class="msg ' + k + '">' + esc(t) + '</div>' : ''; }
function showView(v) {
  ['login','email-code','magic','signup','2fa','reset'].forEach(x => document.getElementById('view-' + x).style.display = x === v ? 'block' : 'none');
  msg('', '');
}
const qs = new URLSearchParams(location.search);
let pendingEmail = '';
const magicToken = qs.get('magic') || '';
if (qs.get('step') === '2fa') showView('2fa');
if (magicToken) showView('magic');
if (qs.get('invite')) { showView('signup'); document.getElementById('invite-field').style.display = 'block'; document.getElementById('invite-input').value = qs.get('invite'); }
if (qs.get('reset')) { showView('reset'); document.getElementById('reset-token').value = qs.get('reset'); }
apiFetch('/api/blade/logins').then(d => {
  const p = document.getElementById('providers');
  (d.logins || []).filter(l => l.hasPage).forEach(l => {
    p.innerHTML += '<a class="btn" href="/api/blade/login/' + encodeURIComponent(l.name) + '">Sign in with ' + esc(l.name) + '</a>';
  });
}).catch(() => {});
async function doLogin(ev) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  try {
    const res = await apiFetch('/api/blade/login', { method: 'POST', body: JSON.stringify({ email: fd.get('email'), password: fd.get('password') }) });
    if (res.requires2fa) { showView('2fa'); return; }
    location.href = res.admin ? '/blade' : '/blade/account';
  } catch (e) { msg(e.message, 'err'); }
}
async function doSignup(ev) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  const body = { name: fd.get('name'), email: fd.get('email'), password: fd.get('password') };
  if (fd.get('invite')) body.invite = fd.get('invite');
  try {
    const res = await apiFetch('/api/blade/signup', { method: 'POST', body: JSON.stringify(body) });
    location.href = res.admin ? '/blade' : '/blade/account';
  } catch (e) { msg(e.message, 'err'); }
}
async function do2fa(ev) {
  ev.preventDefault();
  try {
    const res = await apiFetch('/api/blade/login/2fa', { method: 'POST', body: JSON.stringify({ code: new FormData(ev.target).get('code') }) });
    location.href = res.admin ? '/blade' : '/blade/account';
  } catch (e) { msg(e.message, 'err'); }
}
async function doReset(ev) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  try {
    await apiFetch('/api/blade/reset', { method: 'POST', body: JSON.stringify({ token: fd.get('token'), newPassword: fd.get('newPassword') }) });
    showView('login');
    msg('Password updated. Sign in with your new password.', 'ok');
  } catch (e) { msg(e.message, 'err'); }
}
async function doEmailRequest(ev) {
  ev.preventDefault();
  const email = new FormData(ev.target).get('email');
  try {
    await apiFetch('/api/blade/login/email', { method: 'POST', body: JSON.stringify({ email }) });
    pendingEmail = String(email);
    document.getElementById('email-verify-form').style.display = 'block';
    msg('Check your inbox for the 6-digit code.', 'ok');
  } catch (e) { msg(e.message, 'err'); }
}
async function doEmailVerify(ev) {
  ev.preventDefault();
  const code = new FormData(ev.target).get('code');
  try {
    const res = await apiFetch('/api/blade/login/email/verify', { method: 'POST', body: JSON.stringify({ email: pendingEmail, code }) });
    if (res.requires2fa) { showView('2fa'); return; }
    location.href = res.admin ? '/blade' : '/blade/account';
  } catch (e) { msg(e.message, 'err'); }
}
async function doMagicVerify() {
  try {
    const res = await apiFetch('/api/blade/login/email/verify', { method: 'POST', body: JSON.stringify({ token: magicToken }) });
    if (res.requires2fa) { showView('2fa'); return; }
    location.href = res.admin ? '/blade' : '/blade/account';
  } catch (e) { msg(e.message, 'err'); }
}
