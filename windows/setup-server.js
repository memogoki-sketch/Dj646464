'use strict';
/* Kleiner Einrichtungs-Server für das Heimnetz (nur solange der Dialog in DJ64 offen ist). */
const http = require('http');
const os = require('os');
const crypto = require('crypto');

const FIELDS = ['profile', 'server', 'user', 'pass', 'm3u', 'epg'];
const MAX_BODY = 20000;
const MAX_FAILS = 5;
const LOCK_MS = 60000;

const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function localIps() {
  const out = [];
  const nets = os.networkInterfaces();
  for (const name of Object.keys(nets)) {
    for (const n of nets[name] || []) {
      if (n.family === 'IPv4' && !n.internal) out.push(n.address);
    }
  }
  // Heimnetz-Adressen zuerst
  out.sort((a, b) => (/^(192\.168|10\.)/.test(b) ? 1 : 0) - (/^(192\.168|10\.)/.test(a) ? 1 : 0));
  return out;
}

function isLocalAddr(a) {
  a = String(a || '').replace(/^::ffff:/, '');
  if (a === '::1' || a === '127.0.0.1') return true;
  if (/^fe80:/i.test(a) || /^f[cd][0-9a-f]{2}:/i.test(a)) return true;
  const m = /^(\d+)\.(\d+)\.\d+\.\d+$/.exec(a);
  if (!m) return false;
  const x = +m[1];
  const y = +m[2];
  return x === 10 || (x === 172 && y >= 16 && y <= 31) || (x === 192 && y === 168) || (x === 169 && y === 254);
}

function sameKey(a, b) {
  const ha = crypto.createHash('sha256').update(String(a)).digest();
  const hb = crypto.createHash('sha256').update(String(b)).digest();
  return crypto.timingSafeEqual(ha, hb);
}

const CSS = 'body{font-family:system-ui,sans-serif;background:#0B1F4B;color:#fff;margin:0;padding:1rem}main{max-width:30rem;margin:0 auto}' +
  'h1{color:#FFD400;font-size:1.5rem}label{display:block;margin:.9rem 0 .25rem;font-size:.95rem}input{width:100%;box-sizing:border-box;font-size:1.05rem;padding:.7rem;border-radius:.5rem;border:0}' +
  'button{margin-top:1.4rem;width:100%;font-size:1.1rem;padding:.9rem;border:0;border-radius:.5rem;background:#FFD400;color:#0B1F4B;font-weight:700}.s{font-size:.85rem;opacity:.8}.e{background:#8a1c2b;padding:.7rem;border-radius:.5rem}';
const page = (body) => `<!doctype html><html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>DJ64 Einrichtung</title><style>${CSS}</style></head><body><main>${body}</main></body></html>`;

function formPage(msg) {
  const f = (id, label, type, ph) => `<label for="${id}">${label}</label><input id="${id}" name="${id}" type="${type}" autocomplete="off" autocapitalize="off" placeholder="${ph || ''}">`;
  return page(`<h1>DJ64 einrichten</h1>${msg ? `<p class="e">${esc(msg)}</p>` : ''}
<form method="post" action="/save">
${f('key', 'Device Key (steht in DJ64)', 'text', 'z. B. K7MQ4XD9')}
${f('profile', 'Profilname (optional, neu = neues Profil)', 'text')}
<p class="s">Leere Felder ändern nichts.</p>
${f('server', 'Server', 'text', 'http://server.de:8080')}
${f('user', 'Benutzer', 'text')}
${f('pass', 'Passwort', 'password')}
${f('m3u', 'M3U-URL', 'text', 'http://…/playlist.m3u')}
${f('epg', 'EPG-URL', 'text', 'http://…/epg.xml')}
<button type="submit">An DJ64 senden</button></form>
<p class="s">Nur im eigenen WLAN nutzen. Die Daten werden unverschlüsselt im Heimnetz übertragen.</p>`);
}

function createSetupServer() {
  let srv = null;
  let key = '';
  let onSave = null;
  let fails = 0;
  let lockUntil = 0;
  let stopTimer = null;

  function handler(req, res) {
    if (!isLocalAddr(req.socket.remoteAddress)) { res.writeHead(403); res.end(); return; }
    const url = String(req.url || '').split('?')[0];
    if (req.method === 'GET' && url === '/') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
      res.end(formPage(''));
      return;
    }
    if (req.method === 'POST' && url === '/save') {
      let size = 0;
      const chunks = [];
      let dead = false;
      req.on('data', (c) => {
        size += c.length;
        if (size > MAX_BODY) { dead = true; res.writeHead(413); res.end(); req.destroy(); return; }
        chunks.push(c);
      });
      req.on('end', () => {
        if (dead) return;
        if (Date.now() < lockUntil) {
          const s = Math.ceil((lockUntil - Date.now()) / 1000);
          res.writeHead(429, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
          res.end(formPage(`Zu viele falsche Versuche. Bitte ${s} Sekunden warten.`));
          return;
        }
        const p = new URLSearchParams(Buffer.concat(chunks).toString('utf8'));
        if (!sameKey(p.get('key') || '', key)) {
          fails++;
          let msg = 'Falscher Device Key.';
          if (fails >= MAX_FAILS) { lockUntil = Date.now() + LOCK_MS; fails = 0; msg = 'Falscher Device Key. Gesperrt für 60 Sekunden.'; }
          res.writeHead(403, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
          res.end(formPage(msg));
          return;
        }
        fails = 0;
        const data = {};
        for (const f of FIELDS) data[f] = String(p.get(f) || '').trim().slice(0, 2000);
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
        res.end(page('<h1>Fertig ✔</h1><p>Die Daten wurden an DJ64 gesendet. Du kannst dieses Fenster schließen.</p>'));
        try { if (onSave) onSave(data); } catch (e) { /* egal */ }
        stopTimer = setTimeout(() => stop(), 400);
      });
      return;
    }
    res.writeHead(404); res.end();
  }

  /** Startet auf dem ersten freien Port 8080–8090. Gibt { port, ips } zurück. */
  function start(deviceKey, cb, ports) {
    stop();
    key = String(deviceKey);
    onSave = cb;
    fails = 0;
    lockUntil = 0;
    const list = ports || [8080, 8081, 8082, 8083, 8084, 8085, 8086, 8087, 8088, 8089, 8090];
    return new Promise((resolve, reject) => {
      let i = 0;
      const tryNext = () => {
        if (i >= list.length) { reject(new Error('Kein freier Port (8080–8090)')); return; }
        const port = list[i++];
        const s = http.createServer(handler);
        s.once('error', () => { try { s.close(); } catch (e) { /* egal */ } tryNext(); });
        s.listen(port, '0.0.0.0', () => {
          srv = s;
          resolve({ port: s.address().port, ips: localIps() });
        });
      };
      tryNext();
    });
  }

  function stop() {
    clearTimeout(stopTimer);
    if (srv) {
      try { srv.close(); if (srv.closeAllConnections) srv.closeAllConnections(); } catch (e) { /* egal */ }
      srv = null;
    }
    key = '';
    onSave = null;
  }

  return { start, stop, running: () => !!srv };
}

module.exports = { createSetupServer, localIps, isLocalAddr, sameKey };
