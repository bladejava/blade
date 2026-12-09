async function doReset(ev) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  try {
    await apiFetch('/api/blade/reset', { method: 'POST', body: JSON.stringify({ token: TOKEN, newPassword: fd.get('newPassword') }) });
    document.getElementById('msg').innerHTML = '<div class="msg ok">Password updated. <a href="/blade/login">Sign in</a> with your new password.</div>';
    document.getElementById('reset-card').style.display = 'none';
  } catch (e) { document.getElementById('msg').innerHTML = '<div class="msg err">' + esc(e.message) + '</div>'; }
}
