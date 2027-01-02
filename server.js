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

// ===== Конфиг из Environment Variables (Render) =====
const EMAILJS_SERVICE_ID = process.env.EMAILJS_SERVICE_ID;
const EMAILJS_TEMPLATE_ID = process.env.EMAILJS_TEMPLATE_ID;
const EMAILJS_PUBLIC_KEY = process.env.EMAILJS_PUBLIC_KEY;
const EMAILJS_PRIVATE_KEY = process.env.EMAILJS_PRIVATE_KEY;

console.log('ENV check:', {
  service: !!EMAILJS_SERVICE_ID,
  template: !!EMAILJS_TEMPLATE_ID,
  publicKey: !!EMAILJS_PUBLIC_KEY,
  privateKey: !!EMAILJS_PRIVATE_KEY
});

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
      return resolve({ ok: false, error: 'EmailJS not configured' });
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

// ===== /auth/email =====
app.post('/auth/email', async (req, res) => {
  try {
    const { email } = req.body;
    if (!email || !email.includes('@')) return res.status(400).json({ error: 'email required' });

    if (!EMAILJS_SERVICE_ID || !EMAILJS_TEMPLATE_ID || !EMAILJS_PUBLIC_KEY) {
      return res.status(500).json({ error: 'EmailJS не настроен на сервере' });
    }

    const token = crypto.randomBytes(32).toString('hex');
    const codes = loadCodes();
    codes[token] = { email, createdAt: Date.now() };
    saveCodes(codes);

    // Динамическая ссылка под текущий домен
    const host = req.get('host');
    const protocol = req.protocol;
    const link = `${protocol}://${host}/confirm?token=${token}`;
    console.log('Ссылка:', link);

    const result = await sendEmail(email, link);
    if (!result.ok) {
      return res.status(500).json({
        error: 'EmailJS не отправил письмо',
        status: result.status,
        body: result.body || result.error
      });
    }
    res.json({ ok: true });
  } catch (e) {
    console.error('auth/email:', e);
    res.status(500).json({ error: e.message });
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

// ===== HTTP + WebSocket =====
const server = http.createServer(app);
const wss = new WebSocketServer({ server, path: '/ws' });

wss.on('connection', (ws, req) => {
  console.log('WS connected', req.url);
  ws.on('message', (data) => {
    wss.clients.forEach((client) => {
      if (client !== ws && client.readyState === 1) {
        client.send(data);
      }
    });
  });
  ws.on('error', (e) => console.error('WS error:', e));
  ws.on('close', () => console.log('WS closed'));
});

// ===== Запуск =====
const PORT = process.env.PORT || 3000;
server.listen(PORT, () => console.log('Remote Motion on port', PORT));