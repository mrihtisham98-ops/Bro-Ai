(() => {
  const $ = id => document.getElementById(id);
  const state = { listening: false, busy: false, messages: [] };
  const defaults = { provider: 'groq', model: 'llama-3.3-70b-versatile', language: 'en-US' };
  let config = { ...defaults, ...(JSON.parse(localStorage.getItem('bro-config') || '{}')) };
  const providers = {
    groq: { url: 'https://api.groq.com/openai/v1/chat/completions', model: 'llama-3.3-70b-versatile' },
    openai: { url: 'https://api.openai.com/v1/chat/completions', model: 'gpt-4o-mini' },
    deepseek: { url: 'https://api.deepseek.com/chat/completions', model: 'deepseek-chat' },
    gemini: { url: 'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions', model: 'gemini-2.0-flash' }
  };
  const history = JSON.parse(localStorage.getItem('bro-history') || '[]');
  state.messages = history.slice(-30);
  $('provider').value = config.provider; $('apiKey').value = localStorage.getItem('bro-api-key') || '';
  $('model').value = config.model || providers[config.provider].model; $('language').value = config.language;
  function render() {
    const box = $('messages'); box.innerHTML = '';
    if (!state.messages.length) { box.innerHTML = '<div class="welcome"><div class="welcome-icon">✦</div><div><b>Hey, I\'m BRO.</b><p>Your personal AI assistant. Type a message or tap the orb to speak.</p></div></div>'; return; }
    state.messages.forEach(m => { const el = document.createElement('div'); el.className = 'message ' + m.role; el.textContent = m.content; box.appendChild(el); }); box.scrollTop = box.scrollHeight;
  }
  function add(role, content) { state.messages.push({ role, content }); state.messages = state.messages.slice(-30); localStorage.setItem('bro-history', JSON.stringify(state.messages)); render(); }
  function setStatus(t) { $('status').textContent = t; }
  async function ask(text) {
    const key = localStorage.getItem('bro-api-key'); if (!key) { add('assistant', 'Please open Settings and add your own AI API key first.'); $('settingsPanel').classList.remove('hidden'); return; }
    if (state.busy) return; state.busy = true; setStatus('BRO is thinking...');
    try {
      const p = providers[config.provider]; const model = config.model || p.model;
      const response = await fetch(p.url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + key }, body: JSON.stringify({ model, messages: [{ role: 'system', content: 'You are BRO, a helpful personal assistant. Reply clearly and naturally. If the user writes Urdu in Roman script, respond in Roman Urdu. Never claim you performed a phone action unless the app confirms it.' }, ...state.messages.slice(-20)], temperature: 0.7 }) });
      const data = await response.json(); if (!response.ok) throw new Error(data.error?.message || 'AI request failed (' + response.status + ')');
      const answer = data.choices?.[0]?.message?.content || 'I could not create a response.'; add('assistant', answer); speak(answer);
    } catch (e) { add('assistant', 'Connection error: ' + e.message); }
    finally { state.busy = false; setStatus('Tap to talk to BRO'); }
  }
  function speak(text) {
    if (window.BroNative?.speak) { window.BroNative.speak(text, config.language); return; }
    if ('speechSynthesis' in window) { speechSynthesis.cancel(); const u = new SpeechSynthesisUtterance(text); u.lang = config.language; speechSynthesis.speak(u); }
  }
  function startVoice() {
    if (state.listening) { window.BroNative?.stopSpeech?.(); if (window.recognition) window.recognition.stop(); state.listening = false; $('micButton').classList.remove('listening'); setStatus('Tap to talk to BRO'); return; }
    state.listening = true; $('micButton').classList.add('listening'); setStatus('Listening...');
    if (window.BroNative?.startSpeech) { window.BroNative.startSpeech(config.language); return; }
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SR) { state.listening = false; $('micButton').classList.remove('listening'); setStatus('Voice recognition unavailable in this browser'); return; }
    const rec = new SR(); window.recognition = rec; rec.lang = config.language; rec.interimResults = false; rec.onresult = e => { const t = e.results[0][0].transcript; state.listening = false; $('micButton').classList.remove('listening'); add('user', t); ask(t); }; rec.onerror = e => { state.listening = false; $('micButton').classList.remove('listening'); setStatus('Voice error: ' + e.error); }; rec.onend = () => { if (state.listening) { state.listening = false; $('micButton').classList.remove('listening'); } }; rec.start();
  }
  window.broSpeechResult = text => { state.listening = false; $('micButton').classList.remove('listening'); add('user', text); ask(text); };
  window.broSpeechError = message => { state.listening = false; $('micButton').classList.remove('listening'); setStatus(message); };
  window.broSpeechStatus = setStatus;
  $('micButton').addEventListener('click', startVoice);
  $('chatForm').addEventListener('submit', e => { e.preventDefault(); const t = $('messageInput').value.trim(); if (!t) return; $('messageInput').value = ''; add('user', t); ask(t); });
  $('settingsOpen').onclick = () => $('settingsPanel').classList.remove('hidden'); $('settingsClose').onclick = () => $('settingsPanel').classList.add('hidden');
  $('saveSettings').onclick = () => { config = { provider: $('provider').value, model: $('model').value.trim() || providers[$('provider').value].model, language: $('language').value }; localStorage.setItem('bro-config', JSON.stringify(config)); localStorage.setItem('bro-api-key', $('apiKey').value.trim()); $('settingsPanel').classList.add('hidden'); setStatus('Settings saved on this device'); };
  $('provider').onchange = () => { $('model').value = providers[$('provider').value].model; };
  $('clearChat').onclick = () => { state.messages = []; localStorage.removeItem('bro-history'); render(); };
  document.querySelectorAll('[data-action]').forEach(btn => btn.onclick = () => {
    const action = btn.dataset.action;
    if (action === 'battery') { const value = window.BroNative?.battery?.() || 'Battery details are available in the Android app.'; add('assistant', 'Battery: ' + value); }
    if (action === 'settings') { if (window.BroNative?.openSettings) window.BroNative.openSettings(); else $('settingsPanel').classList.remove('hidden'); }
    if (action === 'youtube') { if (window.BroNative?.openApp) window.BroNative.openApp('com.google.android.youtube'); else window.open('https://youtube.com', '_blank'); }
    if (action === 'vibrate') { if (window.BroNative?.vibrate) window.BroNative.vibrate(); else navigator.vibrate?.(180); }
  });
  render();
})();
