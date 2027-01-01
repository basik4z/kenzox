const express = require('express');
const http = require('http');
const { WebSocketServer } = require('ws');
const path = require('path');

const USER = process.env.USER_NAME;
const PASS = process.env.USER_PASS;
const DEVICE = process.env.DEVICE_NAME;

if (!USER || !PASS || !DEVICE) {
  console.error('Missing env: USER_NAME, USER_PASS, DEVICE_NAME');
}

const app = express();
app.use(express.static(path.join(__dirname, 'public')));

const clients = new Set();
let lastFrame = null;

const server = http.createServer(app);
const wss = new WebSocketServer({ server, path: '/ws', maxPayload: 50 * 1024 * 1024 });

wss.on('connection', (ws, req) => {
  const url = new URL(req.url, 'http://x');
  const user = url.searchParams.get('user');
  const pass = url.searchParams.get('pass');
  const device = url.searchParams.get('device');

  if (user !== USER || pass !== PASS || device !== DEVICE) {
    ws.close(1008, 'auth failed');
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
  ws.on('error', () => clients.delete(ws));
});

app.get('/health', (_, res) => res.send('ok'));

const port = process.env.PORT || 3000;
server.listen(port, () => console.log('Server on ' + port));