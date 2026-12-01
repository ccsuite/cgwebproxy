(() => {
const sleep = ms => new Promise(r => setTimeout(r, ms));
const until = async (f, ms, what) => { const t = Date.now(); for (;;) { const v = await f(); if (v) return v; if (Date.now() - t > ms) throw new Error('timeout: ' + what); await sleep(400); } };
let tok = null, tokAt = 0;
const headers = async () => {
  if (!tok || Date.now() - tokAt > 240000) { tok = (await (await fetch('/api/auth/session')).json()).accessToken; tokAt = Date.now(); }
  const did = document.cookie.match(/oai-did=([^;]+)/)?.[1];
  return { Authorization: 'Bearer ' + tok, 'oai-device-id': did, 'oai-did': did, 'OAI-Language': 'en-US', 'Content-Type': 'application/json' };
};
const api = async (path, init = {}) => {
  const r = await fetch('/backend-api' + path, { ...init, headers: { ...(await headers()), ...(init.headers || {}) } });
  if (!r.ok) throw new Error(path.split('?')[0] + ' -> HTTP ' + r.status);
  return r;
};
const limits = async () => {
  const j = await (await api('/conversation/init', { method: 'POST', body: JSON.stringify({ conversation_id: null, gizmo_id: null, requested_default_model: null, system_hints: null, timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, timezone_offset_min: new Date().getTimezoneOffset() }) })).json();
  return { limits: Object.fromEntries(j.limits_progress.map(l => [l.feature_name, { remaining: l.remaining, resetAfter: l.reset_after }])), blocked: j.blocked_features };
};
const bytes = b64 => Uint8Array.from(atob(b64), c => c.charCodeAt(0));
const composer = () => document.querySelector('form .ProseMirror');
const sendBtn = () => document.querySelector('button[data-testid=send-button]') || document.querySelector('form button[aria-label^="Send"]');
const attach = async (b64, mime, name) => {
  const input = [...document.querySelectorAll('input[type=file]')].find(i => i.accept === 'image/*') || document.querySelector('input[type=file]');
  const dt = new DataTransfer(); dt.items.add(new File([bytes(b64)], name, { type: mime }));
  input.files = dt.files; input.dispatchEvent(new Event('change', { bubbles: true }));
};
const typeText = async text => {
  const pm = composer(); pm.focus();
  document.execCommand('selectAll'); document.execCommand('insertText', false, text);
};
const chatId = () => location.pathname.match(/^\/c\/([0-9a-f-]{36})/)?.[1] || null;
const assistantText = m => (m.content?.parts || []).filter(p => typeof p === 'string').join('\n');
const outcome = (conv, since) => {
  const ms = conv.messages || [];
  const fresh = ms.filter(m => (m.create_time || 0) >= since);
  const images = fresh.filter(m => m.author?.role === 'tool').flatMap(m => (m.content?.parts || []).filter(p => p.content_type === 'image_asset_pointer').map(p => ({ fileId: p.asset_pointer.replace(/^.*:\/\//, ''), width: p.width, height: p.height, bytes: p.size_bytes, title: m.metadata?.image_gen_title })));
  const last = ms.filter(m => m.author?.role === 'assistant' && m.content?.content_type === 'text' && assistantText(m)).at(-1);
  const done = !document.querySelector('[data-testid=stop-button]') && fresh.some(m => m.author?.role === 'assistant' && m.status === 'finished_successfully' && m.end_turn !== false) && (images.length || last);
  return { done: !!done, images, text: last && (last.create_time || 0) >= since ? assistantText(last) : '' };
};
const send = async ({ prompt, refB64, refMime, refName, timeoutMs }) => {
  await until(composer, 30000, 'composer');
  const before = await limits();
  if (refB64) await attach(refB64, refMime || 'image/png', refName || 'reference.png');
  await typeText(prompt);
  const btn = await until(() => { const b = sendBtn(); return b && !b.disabled && b; }, 90000, 'send button enabled');
  const since = Date.now() / 1000 - 2;
  btn.click();
  const id = await until(chatId, 40000, 'conversation id');
  let res = { done: false };
  await until(async () => {
    const conv = await (await api('/conversations/' + id)).json();
    res = { ...outcome(conv, since), currentNode: conv.current_node };
    return res.done;
  }, timeoutMs || 240000, 'generation');
  const after = await limits();
  return { conversationId: id, ...res, before: before.limits, after: after.limits };
};
const image = async (fileId, conversationId) => {
  const info = await (await api('/files/download/' + fileId + '?conversation_id=' + conversationId + '&download_intent=false')).json();
  const url = info.download_url.startsWith('http') ? info.download_url : location.origin + info.download_url;
  const r = await fetch(url, { headers: await headers() });
  const buf = new Uint8Array(await r.arrayBuffer()); let s = '';
  for (let i = 0; i < buf.length; i += 32768) s += String.fromCharCode.apply(null, buf.subarray(i, i + 32768));
  return { mime: r.headers.get('content-type'), name: info.file_name, b64: btoa(s) };
};
const inspect = async (id, since = 0) => outcome(await (await api('/conversations/' + id)).json(), since);
window.__cgw = { v: 2, limits, send, image, chatId, inspect };
return 'ok';
})()
