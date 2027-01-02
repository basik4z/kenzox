const express = require('express');
const path = require('path');
const fs = require('fs');
const crypto = require('crypto');
const app = express();
app.use(express.json());
app.use(express.static(path.join(__dirname, 'public')));

const CODES_FILE = path.join(__dirname, 'codes.json');
function loadCodes() {
  if (fs.existsSync(CODES_FILE)) return JSON.parse(fs.readFileSync(CODES_FILE, 'utf8'));
  return {};
}
function saveCodes(codes) {
  fs.writeFileSync(CODES_FILE, JSON.stringify(codes, null, 2));
}

// Keep-alive каждые 5 минут
setInterval(() => console.log('keep-alive', new Date().toISOString()), 5 * 60 * 1000);

app.get('/ping', (req, res) => res.json({ ok: true }));

app.post('/auth/email', (req, res) => {
  const { email } = req.body;
  if (!email) return res.status(400).json({ error: 'email required' });
  const token = crypto.randomBytes(32).toString('hex');
  const codes = loadCodes();
  codes[token] = { email, createdAt: Date.now() };
  saveCodes(codes);
  const link = `https://remote-motion.onrender.com/confirm?token=${token}`;
  console.log('Ссылка для входа:', link);
  res.json({ ok: true, link });
});

app.get('/confirm', (req, res) => {
  const { token } = req.query;
  const codes = loadCodes();
  if (!codes[token]) return res.status(404).send('Ссылка недействительна');
  res.sendFile(path.join(__dirname, 'public', 'confirm.html'));
});

app.get('/artifact', (req, res) => {
  const apk = path.join(__dirname, 'artifact.apk');
  if (!fs.existsSync(apk) || fs.statSync(apk).size === 0) {
    return res.status(404).send('Артефакт ещё не собран');
  }
  res.download(apk);
});

const PORT = process.env.PORT || 3000;
app.listen(PORT, () => console.log('Remote Motion on port', PORT));