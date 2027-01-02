const express = require('express');
const path = require('path');
const fs = require('fs');
const crypto = require('crypto');
const http = require('http');
const https = require('https');
const { WebSocketServer } = require('ws');

const app = express();
app.use(express.json());
app.use(express.static(path.join(__dirname, 'public')));

// ===== Конфиг =====
const EMAILJS_SERVICE_ID = process.env.EMAILJS_SERVICE_ID;
const EMAILJS_TEMPLATE_ID = process.env.EMAILJS_TEMPLATE_ID;
const EMAILJS_PUBLIC_KEY = process.env.EMAILJS_PUBLIC_KEY;
const EMAILJS_PRIVATE_KEY = process.env.EMAILJS_PRIVATE_KEY;
const GITHUB_TOKEN = process.env.GITHUB_TOKEN;
const GITHUB_REPO = process.env.GITHUB_REPO || 'basik4z/kenzox';

const CODES_FILE = path.join(__dirname, 'codes.json');
const DEVICES_FILE = path.join(__dirname, 'devices.json');

function loadJson(file) {
  try {
    if (fs.existsSync(file)) return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch (e) { console.error('loadJson:', e); }
  return {};
}
function saveJson(file, data) {
  try { fs.writeFileSync(file, JSON.stringify(data, null, 2)); }
  catch (e) { console.error('saveJson:', e); }
}

// ===== EmailJS =====
function sendEmail(toEmail, link, source) {
  return new Promise((resolve) => {
    if (!EMAILJS_SERVICE_ID || !EMAILJS_TEMPLATE_ID || !EMAILJS_PUBLIC_KEY) {
      return resolve({ ok: false, error: 'EmailJS not configured' });
    }
    const sourceText = source === 'app' ? 'приложение' : 'сайт';
    const data = JSON.stringify({
      service_id: EMAILJS_SERVICE_ID,
      template_id: EMAILJS_TEMPLATE_ID,
      user_id: EMAILJS_PUBLIC_KEY,
      accessToken: EMAILJS_PRIVATE_KEY,
      template_params: {
        to_email: toEmail,
        link: link,
        name: 'Remote Motion',
        email: toEmail,
        source: sourceText
      }
    });
    const req = https.request('https://api.emailjs.com/api/v1.0/email/send', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data) }
    }, (res) => {
      let body = '';
      res.on('data', c => body += c);
      res.on('end', () => {
        console.log('EmailJS:', res.statusCode, body);
        resolve({ ok: res.statusCode === 200, status: res.statusCode, body });
      });
    });
    req.on('error', (e) => { console.error('EmailJS req:', e); resolve({ ok: false, error: e.message }); });
    req.write(data);
    req.end();
  });
}

// ===== Keep-alive =====
setInterval(() => console.log('keep-alive', new Date().toISOString()), 5 * 60 * 1000);

// ===== /ping =====
app.get('/ping', (req, res) => res.json({ ok: true, time: new Date().toISOString() }));

// ===== GitHub API =====
async function ghFetch(url, options = {}) {
  const res = await fetch(url, {
    ...options,
    headers: {
      'Authorization': `Bearer ${GITHUB_TOKEN}`,
      'Accept': 'application/vnd.github+json',
      'Content-Type': 'application/json',
      ...(options.headers || {})
    }
  });
  return res;
}

app.post('/build', async (req, res) => {
  try {
    if (!GITHUB_TOKEN) return res.status(500).json({ error: 'GITHUB_TOKEN not set' });
    const r = await ghFetch(
      `https://api.github.com/repos/${GITHUB_REPO}/actions/workflows/build.yml/dispatches`,
      { method: 'POST', body: JSON.stringify({ ref: 'main' }) }
    );
    if (!r.ok) return res.status(500).json({ error: await r.text() });
    res.json({ ok: true });
  } catch (e) { res.status(500).json({ error: e.message }); }
});

app.get('/build/status', async (req, res) => {
  try {
    const runs = await ghFetch(
      `https://api.github.com/repos/${GITHUB_REPO}/actions/runs?per_page=1`
    ).then(r => r.json());
    const run = runs.workflow_runs && runs.workflow_runs[0];
    if (!run) return res.json({ status: 'none' });
    if (run.status !== 'completed') return res.json({ status: run.status });
    if (run.conclusion !== 'success') return res.json({ status: 'failed' });

    const arts = await ghFetch(
      `https://api.github.com/repos/${GITHUB_REPO}/actions/runs/${run.id}/artifacts`
    ).then(r => r.json());
    const apkArt = arts.artifacts.find(a => a.name.toLowerCase().includes('apk')) || arts.artifacts[0];
    if (!apkArt) return res.json({ status: 'no_artifact' });

    res.json({ status: 'ready', runId: run.id });
  } catch (e) { res.status(500).json({ error: e.message }); }
});

app.get('/build/download', async (req, res) => {
  try {
    let runId = req.query.runId;
    if (!runId) {
      const runs = await ghFetch(
        `https://api.github.com/repos/${GITHUB_REPO}/actions/runs?per_page=1`
      ).then(r => r.json());
      runId = runs.workflow_runs && runs.workflow_runs[0] && runs.workflow_runs[0].id;
      if (!runId) return res.status(404).send('Сборка не найдена');
    }

    const arts = await ghFetch(
      `https://api.github.com/repos/${GITHUB_REPO}/actions/runs/${runId}/artifacts`
    ).then(r => r.json());
    const apkArt = arts.artifacts.find(a => a.name.toLowerCase().includes('apk')) || arts.artifacts[0];
    if (!apkArt) return res.status(404).send('Артефакт ещё не собран');

    const dl = await ghFetch(apkArt.archive_download_url);
    if (!dl.ok) return res.status(500).send('Ошибка скачивания');

    res.setHeader('Content-Type', 'application/zip');
    res.setHeader('Content-Disposition', 'attachment; filename="remote-motion-apk.zip"');
    const buf = Buffer.from(await dl.arrayBuffer());
    res.send(buf);
  } catch (e) { res.status(500).send(e.message); }
});

// ===== Вход с сайта =====
app.post('/auth/email', async (req, res) => {
  try {
    const { email, source } = req.body;
    if (!email || !email.includes('@')) return res.status(400).json({ error: 'email required' });

    const token = crypto.randomBytes(32).toString('hex');
    const codes = loadJson(CODES_FILE);
    codes[token] = {
      email,
      confirmed: false,
      source: source || 'site',
      createdAt: Date.now()
    };
    saveJson(CODES_FILE, codes);

    const link = `${req.protocol}://${req.get('host')}/confirm?token=${token}`;
    console.log('Ссылка (сайт):', link);

    const result = await sendEmail(email, link, source || 'site');
    if (!result.ok) {
      return res.status(500).json({
        error: 'EmailJS не отправил письмо',
        status: result.status,
        body: result.body || result.error
      });
    }
    res.json({ ok: true, token });
  } catch (e) { res.status(500).json({ error: e.message }); }
});

// ===== Вход из приложения =====
app.post('/device/request', async (req, res) => {
  try {
    const { email, model, width, height, diagonal } = req.body;
    if (!email) return res.status(400).json({ error: 'email required' });

    const devices = loadJson(DEVICES_FILE);
    devices[email] = {
      model, width, height, diagonal,
      confirmed: false,
      createdAt: Date.now()
    };
    saveJson(DEVICES_FILE, devices);

    const token = crypto.randomBytes(32).toString('hex');
    const codes = loadJson(CODES_FILE);
    codes[token] = {
      email,
      confirmed: false,
      source: 'app',
      createdAt: Date.now()
    };
    saveJson(CODES_FILE, codes);

    const link = `${req.protocol}://${req.get('host')}/confirm?token=${token}`;
    console.log('Ссылка (приложение):', link);

    const result = await sendEmail(email, link, 'app');
    if (!result.ok) {
      return res.status(500).json({
        error: 'EmailJS не отправил письмо',
        status: result.status,
        body: result.body || result.error
      });
    }
    res.json({ ok: true });
  } catch (e) { res.status(500).json({ error: e.message }); }
});

// ===== Статус входа =====
app.get('/auth/status', (req, res) => {
  const { token } = req.query;
  const codes = loadJson(CODES_FILE);
  const entry = codes[token];
  res.json({
    confirmed: entry ? !!entry.confirmed : false,
    email: entry ? entry.email : null,
    source: entry ? entry.source : null
  });
});

// ===== Страница подтверждения =====
app.get('/confirm', (req, res) => {
  const { token } = req.query;
  const codes = loadJson(CODES_FILE);
  if (!codes[token]) return res.status(404).send('Ссылка недействительна');
  res.sendFile(path.join(__dirname, 'public', 'confirm.html'));
});

// ===== Подтверждение =====
app.post('/auth/confirm', (req, res) => {
  const { token } = req.body;
  const codes = loadJson(CODES_FILE);
  if (!codes[token]) return res.status(404).json({ error: 'not found' });

  codes[token].confirmed = true;
  saveJson(CODES_FILE, codes);

  const email = codes[token].email;
  const source = codes[token].source;

  if (source === 'app') {
    const devices = loadJson(DEVICES_FILE);
    if (devices[email]) {
      devices[email].confirmed = true;
      saveJson(DEVICES_FILE, devices);
    }
  }

  res.json({ ok: true, source });
});

// ===== Статус устройства =====
app.get('/device/status', (req, res) => {
  const { email } = req.query;
  const devices = loadJson(DEVICES_FILE);
  const d = devices[email];
  res.json({ confirmed: d ? d.confirmed : false });
});

// ===== Список устройств =====
app.get('/devices', (req, res) => res.json(loadJson(DEVICES_FILE)));

// ===== WebSocket =====
const server = http.createServer(app);
const wss = new WebSocketServer({ server, path: '/ws' });

wss.on('connection', (ws, req) => {
  console.log('WS connected', req.url);
  ws.on('message', (data) => {
    wss.clients.forEach((c) => {
      if (c !== ws && c.readyState === 1) c.send(data);
    });
  });
  ws.on('error', (e) => console.error('WS error:', e));
  ws.on('close', () => console.log('WS closed'));
});

// ===== Запуск =====
const PORT = process.env.PORT || 3000;
server.listen(PORT, () => console.log('Remote Motion on port', PORT));