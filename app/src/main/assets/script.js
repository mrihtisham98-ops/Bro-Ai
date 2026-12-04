
(() => {
  'use strict';

  const $ = id => document.getElementById(id);

  const state = {
    listening: false,
    busy: false,
    messages: []
  };

  const providers = {
    groq: {
      url: 'https://api.groq.com/openai/v1/chat/completions',
      model: 'openai/gpt-oss-120b'
    },
    openai: {
      url: 'https://api.openai.com/v1/chat/completions',
      model: 'gpt-4o-mini'
    },
    deepseek: {
      url: 'https://api.deepseek.com/chat/completions',
      model: 'deepseek-chat'
    },
    gemini: {
      url: 'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions',
      model: 'gemini-2.0-flash'
    }
  };

  const defaults = {
    provider: 'groq',
    model: providers.groq.model,
    language: 'en-US'
  };

  function readJSON(key, fallback) {
    try {
      const value = JSON.parse(localStorage.getItem(key));
      return value ?? fallback;
    } catch {
      return fallback;
    }
  }

  let savedConfig = readJSON('bro-config', {});
  if (!savedConfig || typeof savedConfig !== 'object') {
    savedConfig = {};
  }

  let config = {
    ...defaults,
    ...savedConfig
  };

  if (!providers[config.provider]) {
    config.provider = 'groq';
    config.model = providers.groq.model;
  }

  if (
    config.provider === 'groq' &&
    config.model === 'llama-3.3-70b-versatile'
  ) {
    config.model = providers.groq.model;
  }

  const history = readJSON('bro-history', []);
  state.messages = Array.isArray(history)
    ? history.filter(m =>
        m &&
        ['user', 'assistant'].includes(m.role) &&
        typeof m.content === 'string'
      ).slice(-30)
    : [];

  const requiredElements = [
    'provider', 'apiKey', 'model', 'language',
    'messages', 'status', 'micButton',
    'chatForm', 'messageInput', 'settingsPanel',
    'settingsOpen', 'settingsClose', 'saveSettings',
    'clearChat'
  ];

  const missing = requiredElements.filter(id => !$(id));

  if (missing.length) {
    console.error('BRO: Missing HTML elements:', missing);
    return;
  }

  $('provider').value = config.provider;
  $('apiKey').value = localStorage.getItem('bro-api-key') || '';
  $('model').value = config.model || providers[config.provider].model;
  $('language').value = config.language;

  function setStatus(message) {
    $('status').textContent = message;
  }

  function render() {
    const box = $('messages');
    box.innerHTML = '';

    if (!state.messages.length) {
      const welcome = document.createElement('div');
      welcome.className = 'welcome';

      const icon = document.createElement('div');
      icon.className = 'welcome-icon';
      icon.textContent = '✦';

      const content = document.createElement('div');

      const heading = document.createElement('b');
      heading.textContent = "Hey, I'm BRO.";

      const description = document.createElement('p');
      description.textContent =
        'Your personal AI assistant. Type a message or tap the orb to speak.';

      content.append(heading, description);
      welcome.append(icon, content);
      box.appendChild(welcome);
      return;
    }

    state.messages.forEach(message => {
      const element = document.createElement('div');
      element.className = 'message ' + message.role;
      element.textContent = message.content;
      box.appendChild(element);
    });

    box.scrollTop = box.scrollHeight;
  }

  function saveHistory() {
    try {
      localStorage.setItem(
        'bro-history',
        JSON.stringify(state.messages.slice(-30))
      );
    } catch (error) {
      console.error('BRO history save error:', error);
    }
  }

  function add(role, content) {
    state.messages.push({
      role,
      content: String(content)
    });

    state.messages = state.messages.slice(-30);
    saveHistory();
    render();
  }

  function stopListeningUI() {
    state.listening = false;
    $('micButton').classList.remove('listening');
  }

  function openSettings() {
    $('settingsPanel').classList.remove('hidden');
  }

  // --------------------------------------------------
  // BRO DIRECT COMMAND ENGINE
  // --------------------------------------------------

  function handleCommand(text) {
    const command = text.toLowerCase().trim();

    if (
      /\b(battery|charge|charging)\b/.test(command) ||
      /بیٹری|چارج/.test(command) ||
      /battery check|battery status/.test(command)
    ) {
      if (window.BroNative?.battery) {
        const result = window.BroNative.battery();
        add('assistant', 'Battery status: ' + result);
      } else {
        add('assistant', 'Battery information is available in the Android app.');
      }

      return true;
    }

    if (
      /\b(open|launch|start)\s+(youtube|you tube)\b/.test(command) ||
      /\b(youtube|you tube)\s+(open|kholo|chalao)\b/.test(command) ||
      /یوٹیوب کھولو|یوٹیوب چلاؤ/.test(command)
    ) {
      if (window.BroNative?.openApp) {
        window.BroNative.openApp('com.google.android.youtube');
        add('assistant', 'YouTube open karne ki request bhej di.');
      } else {
        add('assistant', 'YouTube open karne ke liye Android app zaroori hai.');
      }

      return true;
    }

    if (
      /\b(open|launch)\s+(phone\s+)?settings\b/.test(command) ||
      /\b(settings|setting)\s+(kholo|open)\b/.test(command) ||
      /سیٹنگز کھولو/.test(command)
    ) {
      if (window.BroNative?.openSettings) {
        window.BroNative.openSettings();
        add('assistant', 'Phone settings open karne ki request bhej di.');
      } else {
        openSettings();
        add('assistant', 'BRO settings opened.');
      }

      return true;
    }

    if (
      /\b(vibrate|vibration)\b/.test(command) ||
      /موبائل کمپن|وائبریٹ/.test(command)
    ) {
      if (window.BroNative?.vibrate) {
        window.BroNative.vibrate();
        add('assistant', 'Vibration command bhej di.');
      } else if (navigator.vibrate) {
        navigator.vibrate(180);
        add('assistant', 'Vibration requested.');
      } else {
        add('assistant', 'Vibration is not supported here.');
      }

      return true;
    }

    return false;
  }

  // --------------------------------------------------
  // BRO INSTALLED APP MANAGER
  // --------------------------------------------------

  const addAppButton = $('addAppButton');
  const selectedAppsList = $('selectedAppsList');
  const appManagerStatus = $('appManagerStatus');

  let appPickerList = null;

  function setAppStatus(message) {
    if (appManagerStatus) {
      appManagerStatus.textContent = message;
    }
  }

  function getNativeAppList(methodName) {
    try {
      if (
        !window.BroNative ||
        typeof window.BroNative[methodName] !== 'function'
      ) {
        throw new Error('Android app manager is not available.');
      }

      const result = window.BroNative[methodName]();

      const apps = typeof result === 'string'
        ? JSON.parse(result || '[]')
        : result;

      return Array.isArray(apps) ? apps : [];

    } catch (error) {
      console.error('BRO App Manager:', error);
      setAppStatus(error.message);
      return [];
    }
  }

  function getPackageName(app) {
    return app.packageName || app.package || '';
  }

  function getAppName(app) {
    return app.name || app.label || 'Unknown app';
  }

  function createAppRow(app, selected, container) {
    const packageName = getPackageName(app);

    if (!packageName) return;

    const row = document.createElement('div');

    row.style.cssText =
      'display:flex;align-items:center;justify-content:space-between;' +
      'gap:10px;padding:12px;margin:8px 0;' +
      'border:1px solid rgba(0,220,255,.2);' +
      'border-radius:10px;background:rgba(0,220,255,.04);';

    const info = document.createElement('div');
    info.style.cssText = 'min-width:0;overflow:hidden;';

    const name = document.createElement('strong');
    name.textContent = getAppName(app);
    name.style.cssText = 'display:block;overflow-wrap:anywhere;';

    const packageText = document.createElement('small');
    packageText.textContent = packageName;
    packageText.style.cssText =
      'display:block;opacity:.6;font-size:10px;margin-top:4px;';

    info.append(name, packageText);

    const action = document.createElement('button');
    action.type = 'button';
    action.textContent = selected ? 'REMOVE' : 'ADD';

    action.style.cssText =
      'padding:9px 13px;border-radius:7px;' +
      'border:1px solid #00d9ff;background:transparent;' +
      'color:#00d9ff;font-weight:bold;flex-shrink:0;';

    action.addEventListener('click', () => {
      try {
        if (!window.BroNative) {
          throw new Error('Android bridge is unavailable.');
        }

        const method = selected ? 'removeApp' : 'addApp';

        if (typeof window.BroNative[method] !== 'function') {
          throw new Error('Missing Android method: ' + method);
        }

        const result = window.BroNative[method](packageName);

        if (result === false) {
          setAppStatus('Could not update ' + getAppName(app) + '.');
          return;
        }

        setAppStatus(
          selected
            ? getAppName(app) + ' removed from BRO.'
            : getAppName(app) + ' added to BRO.'
        );

        renderSelectedApps();
        renderAppPicker();

      } catch (error) {
        console.error('BRO app selection error:', error);
        setAppStatus(error.message || 'App selection failed.');
      }
    });

    row.append(info, action);
    container.appendChild(row);
  }

  function renderSelectedApps() {
    if (!selectedAppsList) return;

    selectedAppsList.innerHTML = '';

    const apps = getNativeAppList('getSelectedApps');

    if (!apps.length) {
      selectedAppsList.textContent = 'No apps added yet.';
      return;
    }

    apps.forEach(app => {
      createAppRow(app, true, selectedAppsList);
    });
  }

  function renderAppPicker() {
    if (!appPickerList) return;

    appPickerList.innerHTML = '';

    const apps = getNativeAppList('getInstalledApps');

    if (!apps.length) {
      appPickerList.textContent =
        'No installed apps found, or Android access is unavailable.';
      return;
    }

    const selectedApps = getNativeAppList('getSelectedApps');

    const selectedPackages = new Set(
      selectedApps.map(getPackageName).filter(Boolean)
    );

    apps.sort((a, b) =>
      getAppName(a).localeCompare(getAppName(b))
    );

    apps.forEach(app => {
      const selected = selectedPackages.has(getPackageName(app));
      createAppRow(app, selected, appPickerList);
    });
  }

  function initializeAppManager() {
    if (!addAppButton || !selectedAppsList || !appManagerStatus) {
      console.warn(
        'BRO App Manager: Add App HTML elements are missing.'
      );
      return;
    }

    appPickerList = document.createElement('div');
    appPickerList.id = 'appPickerList';

    appPickerList.style.cssText =
      'max-height:300px;overflow-y:auto;margin-top:12px;';

    selectedAppsList.parentNode.insertBefore(
      appPickerList,
      appManagerStatus
    );

    appPickerList.style.display = 'none';

    addAppButton.addEventListener('click', () => {
      if (appPickerList.style.display === 'none') {
        appPickerList.style.display = 'block';
        addAppButton.textContent = 'CLOSE APP LIST';

        setAppStatus(
          'Choose an installed app to add or remove it.'
        );

        renderAppPicker();

      } else {
        appPickerList.style.display = 'none';
        addAppButton.textContent = '+ ADD APP';
      }
    });

    renderSelectedApps();
  }

  // --------------------------------------------------
  // BRO AI BRAIN
  // --------------------------------------------------

  async function ask(userText) {
    const key = localStorage.getItem('bro-api-key');

    if (!key) {
      add(
        'assistant',
        'BRO API key missing hai. Settings kholo aur apni Groq API key add karo.'
      );

      openSettings();
      return;
    }

    if (state.busy) {
      setStatus('BRO is already thinking...');
      return;
    }

    if (handleCommand(userText)) {
      setStatus('Command processed');
      return;
    }

    const provider = providers[config.provider];

    if (!provider) {
      add('assistant', 'Selected AI provider is not supported.');
      return;
    }

    state.busy = true;
    setStatus('BRO is thinking...');

    const systemPrompt = `
You are BRO, an intelligent personal AI assistant running inside an Android application.

IDENTITY:
- Your name is BRO.
- You are helpful, smart, friendly and natural.
- Never call yourself Jarvis.
- You are the user's personal assistant.

LANGUAGE:
- Understand English, Urdu and Roman Urdu.
- If the user writes Roman Urdu, reply in natural Roman Urdu.
- If the user writes Urdu, reply in Urdu.
- If the user writes English, reply in English.
- Keep answers clear and conversational.

MEMORY:
- Carefully use the conversation history provided to you.
- Remember names, preferences and details mentioned in the current conversation.
- Understand follow-up messages using previous context.
- Never pretend to remember information that is not in the conversation.

ANDROID CONTROL:
- You are connected to an Android app through a native bridge.
- Do not claim an action was completed unless the application confirms it.
- If an action is not available, explain that honestly.
- Never pretend that you can access files, contacts, messages, camera or other phone data unless the app provides that capability.

PERSONALITY:
- Speak naturally, like a helpful personal assistant.
- Avoid unnecessary long answers.
- Give step-by-step instructions when needed.
- Be honest about your capabilities and limitations.
`;

    try {
      const messages = [
        {
          role: 'system',
          content: systemPrompt
        },
        ...state.messages.slice(-20).map(message => ({
          role: message.role,
          content: message.content
        }))
      ];

      const response = await fetch(provider.url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Authorization': 'Bearer ' + key
        },
        body: JSON.stringify({
          model: config.model || provider.model,
          messages,
          temperature: 0.7,
          max_tokens: 1200
        })
      });

      const data = await response.json();

      if (!response.ok) {
        const errorMessage =
          data?.error?.message ||
          'AI request failed. HTTP ' + response.status;

        throw new Error(errorMessage);
      }

      const answer = data?.choices?.[0]?.message?.content;

      if (!answer || typeof answer !== 'string') {
        throw new Error('AI returned an empty response.');
      }

      add('assistant', answer.trim());
      speak(answer.trim());

    } catch (error) {
      console.error('BRO AI error:', error);

      add(
        'assistant',
        'BRO connection error: ' + (error.message || 'Unknown error')
      );

    } finally {
      state.busy = false;
      setStatus('Tap to talk to BRO');
    }
  }

  // --------------------------------------------------
  // BRO VOICE OUTPUT
  // --------------------------------------------------

  function speak(text) {
    if (window.BroNative?.speak) {
      window.BroNative.speak(text, config.language);
      return;
    }

    if ('speechSynthesis' in window) {
      window.speechSynthesis.cancel();

      const utterance = new SpeechSynthesisUtterance(text);
      utterance.lang = config.language;
      utterance.rate = 1;
      utterance.pitch = 1;

      window.speechSynthesis.speak(utterance);
    }
  }

  // --------------------------------------------------
  // BRO VOICE INPUT
  // --------------------------------------------------

  function startVoice() {
    if (state.busy) {
      setStatus('Please wait for BRO to finish.');
      return;
    }

    if (state.listening) {
      window.BroNative?.stopSpeech?.();

      if (window.recognition) {
        window.recognition.stop();
      }

      stopListeningUI();
      setStatus('Voice stopped');
      return;
    }

    state.listening = true;
    $('micButton').classList.add('listening');
    setStatus('Listening...');

    if (window.BroNative?.startSpeech) {
      window.BroNative.startSpeech(config.language);
      return;
    }

    const SpeechRecognition =
      window.SpeechRecognition ||
      window.webkitSpeechRecognition;

    if (!SpeechRecognition) {
      stopListeningUI();
      setStatus('Voice recognition unavailable in this browser.');
      return;
    }

    const recognition = new SpeechRecognition();

    window.recognition = recognition;

    recognition.lang = config.language;
    recognition.interimResults = false;
    recognition.continuous = false;
    recognition.maxAlternatives = 1;

    recognition.onresult = event => {
      const transcript = event.results?.[0]?.[0]?.transcript;

      stopListeningUI();

      if (transcript) {
        add('user', transcript);
        ask(transcript);
      }
    };

    recognition.onerror = event => {
      stopListeningUI();
      setStatus('Voice error: ' + event.error);
    };

    recognition.onend = () => {
      if (state.listening) {
        stopListeningUI();
        setStatus('Voice recognition ended.');
      }
    };

    try {
      recognition.start();
    } catch (error) {
      stopListeningUI();
      setStatus('Could not start microphone: ' + error.message);
    }
  }

  // Android native voice callbacks
  window.broSpeechResult = text => {
    stopListeningUI();

    if (text) {
      add('user', text);
      ask(text);
    }
  };

  window.broSpeechError = message => {
    stopListeningUI();
    setStatus(message);
  };

  window.broSpeechStatus = message => {
    setStatus(message);
  };

  // --------------------------------------------------
  // CHAT INPUT
  // --------------------------------------------------

  $('micButton').addEventListener('click', startVoice);

  $('chatForm').addEventListener('submit', event => {
    event.preventDefault();

    const text = $('messageInput').value.trim();

    if (!text || state.busy) return;

    $('messageInput').value = '';

    add('user', text);
    ask(text);
  });

  // --------------------------------------------------
  // SETTINGS
  // --------------------------------------------------

  $('settingsOpen').onclick = openSettings;

  $('settingsClose').onclick = () => {
    $('settingsPanel').classList.add('hidden');
  };

  $('saveSettings').onclick = () => {
    const selectedProvider = $('provider').value;

    if (!providers[selectedProvider]) {
      setStatus('Invalid AI provider.');
      return;
    }

    config = {
      provider: selectedProvider,
      model: $('model').value.trim() || providers[selectedProvider].model,
      language: $('language').value || 'en-US'
    };

    const apiKey = $('apiKey').value.trim();

    localStorage.setItem('bro-config', JSON.stringify(config));
    localStorage.setItem('bro-api-key', apiKey);

    $('settingsPanel').classList.add('hidden');

    setStatus(
      apiKey
        ? 'BRO settings saved on this device.'
        : 'Settings saved. Add an API key to use AI.'
    );
  };

  $('provider').onchange = () => {
    const selected = $('provider').value;

    if (providers[selected]) {
      $('model').value = providers[selected].model;
    }
  };

  // --------------------------------------------------
  // CHAT MEMORY CONTROLS
  // --------------------------------------------------

  $('clearChat').onclick = () => {
    state.messages = [];

    localStorage.removeItem('bro-history');

    render();
    setStatus('Conversation cleared.');
  };

  // --------------------------------------------------
  // QUICK ACTION BUTTONS
  // --------------------------------------------------

  document.querySelectorAll('[data-action]').forEach(button => {
    button.onclick = () => {
      const action = button.dataset.action;

      if (action === 'battery') {
        handleCommand('battery status');
      }

      if (action === 'settings') {
        openSettings();
      }

      if (action === 'youtube') {
        handleCommand('open youtube');
      }

      if (action === 'vibrate') {
        handleCommand('vibrate');
      }
    };
  });

  // --------------------------------------------------
  // START BRO
  // --------------------------------------------------

  render();

  initializeAppManager();

  setStatus('BRO is ready.');

  console.log('BRO Brain Engine V1 + App Manager initialized.');

})();
