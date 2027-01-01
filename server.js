const express = require('express');
const http = require('http');
const { WebSocketServer } = require('ws');
const crypto = require('crypto');
const path = require('path');

const USER = process.env.USER_NAME || 'admin';
const PASS = process.env.USER_PASS || 'change-me';
const DEVICE = process.env.DEVICE_NAME || 'my-tablet';
const TOKEN_TTL = 12 * 60 * 60 * 1000;

const app = express();
app.use(express.json({ limit: '10mb' }));
app.use(express.static(path.join(__dirname, 'public')));

const tokens = new Map();
const clients = new Set();
let lastFrame = null;

const server = http.createServer(app);
const wss = new WebSocketServer({ server, path: '/ws' });

wss.on('connection', (ws, req) => {
  const url = new URL(req.url, 'http://x');
  const token = url.searchParams.get('token');
  const device = url.searchParams.get('device');

  if (!token || !tokens.has(token) || tokens.get(token) < Date.now()) {
    ws.close(1008, 'bad token');
    return;
  }
  if (device !== DEVICE) {
    ws.close(1008, 'bad device');
    return;
  }

  clients.add(ws);
  if (lastFrame) ws.send(JSON.stringify({ type: 'frame', data: lastFrame }));

  ws.on('message', (msg) => {
    let data;
    try { data = JSON.parse(msg.toString()); } catch { return; }

    if (data.type === 'frame') {
      lastFrame = data.data;
      clients.forEach(c => c.readyState === 1 && c.send(msg.toString()));
    }
    if (data.type === 'tap') {
      clients.forEach(c => c.readyState === 1 && c.send(msg.toString()));
    }
  });

  ws.on('close', () => clients.delete(ws));
});

app.post('/login', (req, res) => {
  const { user, pass } = req.body || {};
  if (user === USER && pass === PASS) {
    const token = crypto.randomBytes(24).toString('hex');
    tokens.set(token, Date.now() + TOKEN_TTL);
    res.json({ token, device: DEVICE });
  } else {
    res.status(401).json({ error: 'auth' });
  }
});

app.get('/health', (_, res) => res.send('ok'));

const port = process.env.PORT || 3000;
server.listen(port, () => console.log('Server on ' + port));