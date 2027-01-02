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

// ===== Хранилище кодов =====
const CODES_FILE = path.join(__dirname, 'codes.json');
function loadCodes() {
  try {
    if (fs.existsSync(CODES_FILE)) return JSON.parse(fs.readFileSync(CODES_FILE, 'utf8'));
  } catch (e) { console.error('loadCodes:', e); }
  return {};
}
function saveCodes(codes) {
  try { fs.writeFileSync(CODES_FILE, JSON.stringify(codes, null, 2)); }
  catch (e) { console.error('saveCodes:', e); }
}

// ===== EmailJS =====
function sendEmail(toEmail, link) {
  return new Promise((resolve) => {
    if (!EMAILJS_SERVICE_ID || !EMAILJS_TEMPLATE_ID || !EMAILJS_PUBLIC_KEY) {
      console.warn('EmailJS не настроен');
      return resolve(false);
    }
    const data = JSON.stringify({
      service_id: EMAILJS_SERVICE_ID,
      template_id: EMAILJS_TEMPLATE_ID,
      user_id: EMAILJS_PUBLIC_KEY,
      accessToken: EMAILJS_PRIVATE_KEY,
      template_params: {
        to_email: toEmail,
        link: link,
        name: 'Remote Motion',
        email: toEmail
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
        resolve(res.statusCode === 200);
      });
    });
    req.on('error', (e) => { console.error('EmailJS req:', e); resolve(false); });
    req.write(data);
    req.end();
  });
}

// ===== Keep-alive =====
setInterval(() => console.log('keep-alive', new Date().toISOString()), 5 * 60 * 1000);

// ===== /ping =====
app.get('/ping', (req, res) => res.json({ ok: true, time: new Date().toISOString() }));

// ===== /auth/email =====
app.post('/auth/email', async (req, res) => {
  try {
    const { email } = req.body;
    if (!email || !email.includes('@')) return res.status(400).json({ error: 'email required' });
    const token = crypto.randomBytes(32).toString('hex');
    const codes = loadCodes();
    codes[token] = { email, createdAt: Date.now() };
    saveCodes(codes);
    const link = `https://remote-motion.onrender.com/confirm?token=${token}`;
    console.log('Ссылка:', link);
    const sent = await sendEmail(email, link);
    if (!sent) return res.status(500).json({ error: 'email not sent' });
    res.json({ ok: true });
  } catch (e) {
    console.error('auth/email:', e);
    res.status(500).json({ error: 'internal error' });
  }
});

// ===== /confirm =====
app.get('/confirm', (req, res) => {
  try {
    const { token } = req.query;
    const codes = loadCodes();
    if (!codes[token]) return res.status(404).send('Ссылка недействительна');
    res.sendFile(path.join(__dirname, 'public', 'confirm.html'));
  } catch (e) {
    console.error('confirm:', e);
    res.status(500).send('Ошибка');
  }
});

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
    if (!r.ok) {
      const text = await r.text();
      return res.status(500).json({ error: text });
    }
    res.json({ ok: true });
  } catch (e) {
    res.status(500).json({ error: e.message });
  }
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

    res.json({ status: 'ready', artifactId: apkArt.id, runId: run.id });
  } catch (e) {
    res.status(500).json({ error: e.message });
  }
});

// ===== /build/download (берёт APK из GitHub Actions) =====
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
  } catch (e) {
    res.status(500).send(e.message);
  }
});

// ===== Старый artifact.apk (убираем, но оставим на всякий) =====
app.get('/artifact', (req, res) => {
  const apk = path.join(__dirname, 'artifact.apk');
  if (!fs.existsSync(apk) || fs.statSync(apk).size === 0) {
    return res.status(404).send('Артефакт ещё не собран');
  }
  res.download(apk);
});

// ===== WebSocket =====
const server = http.createServer(app);
const wss = new WebSocketServer({ server, path: '/ws' });

wss.on('connection', (ws) => {
  console.log('WS connected');
  ws.on('message', (data) => {
    wss.clients.forEach((client) => {
      if (client !== ws && client.readyState === 1) client.send(data);
    });
  });
  ws.on('error', e => console.error('WS error:', e));
  ws.on('close', () => console.log('WS closed'));
});

// ===== Запуск =====
const PORT = process.env.PORT || 3000;
server.listen(PORT, () => console.log('Remote Motion on port', PORT));