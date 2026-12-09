async function doSetup(ev) {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  try {
    await apiFetch('/api/blade/setup', { method: 'POST', body: JSON.stringify({ token: TOKEN, name: fd.get('name'), email: fd.get('email'), password: fd.get('password') }) });
    location.href = '/blade';
  } catch (e) { document.getElementById('msg').innerHTML = '<div class="msg err">' + esc(e.message) + '</div>'; }
}
