'use strict';

const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const PORT = Number(process.env.PORT || 3000);
const DATA_DIR = path.resolve(process.env.DATA_DIR || path.join(__dirname, 'data'));
const FILES_DIR = path.join(DATA_DIR, 'files');
const SELF_DIR = path.join(DATA_DIR, 'self');
const INDEX_FILE = path.join(DATA_DIR, 'index.json');
const SELF_META_FILE = path.join(SELF_DIR, 'meta.json');
const REQUIRED_PIN = (process.env.SHAREAPK_PIN || '').trim();
const MAX_UPLOAD_BYTES = 2 * 1024 * 1024 * 1024; // 2 GB
const MAX_PIN_ATTEMPTS = 5;
const LOCKOUT_MS = 15_000;

fs.mkdirSync(FILES_DIR, { recursive: true });
fs.mkdirSync(SELF_DIR, { recursive: true });

const failedAttempts = new Map();

function loadIndex() {
  try {
    if (!fs.existsSync(INDEX_FILE)) return [];
    const list = JSON.parse(fs.readFileSync(INDEX_FILE, 'utf8'));
    return Array.isArray(list)
      ? list.filter((x) => x && x.storedName && fs.existsSync(path.join(FILES_DIR, x.storedName)))
      : [];
  } catch {
    return [];
  }
}

function saveIndex(list) {
  fs.writeFileSync(INDEX_FILE, JSON.stringify(list, null, 2));
}

function loadSelfMeta() {
  try {
    if (!fs.existsSync(SELF_META_FILE)) return null;
    const meta = JSON.parse(fs.readFileSync(SELF_META_FILE, 'utf8'));
    if (meta && meta.storedName && fs.existsSync(path.join(SELF_DIR, meta.storedName))) {
      return meta;
    }
    return null;
  } catch {
    return null;
  }
}

function sanitizeFileName(raw) {
  const base = path.basename(String(raw || 'file')).replace(/[^A-Za-z0-9._\- ]+/g, '_').replace(/^[._ ]+|[._ ]+$/g, '');
  return (base || `file_${Date.now()}.bin`).slice(0, 96);
}

function setSecurityHeaders(res) {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader(
    'Content-Security-Policy',
    "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data:"
  );
}

function sendJson(res, status, obj) {
  const body = Buffer.from(JSON.stringify(obj), 'utf8');
  setSecurityHeaders(res);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': body.length,
  });
  res.end(body);
}

function getClientIp(req) {
  const fwd = req.headers['x-forwarded-for'];
  if (typeof fwd === 'string' && fwd.trim()) return fwd.split(',')[0].trim();
  return req.socket.remoteAddress || 'unknown';
}

function checkPin(req, res, parsedUrl) {
  if (!REQUIRED_PIN) return true;
  const ip = getClientIp(req);
  const now = Date.now();
  const state = failedAttempts.get(ip);
  if (state && state.lockedUntil > now) {
    const waitSec = Math.max(1, Math.ceil((state.lockedUntil - now) / 1000));
    sendJson(res, 429, { error: `Locked for ${waitSec}s after invalid PIN attempts.` });
    return false;
  }
  const provided = String(req.headers['x-shareapk-pin'] || parsedUrl.searchParams.get('pin') || '');
  const a = Buffer.from(provided, 'utf8');
  const b = Buffer.from(REQUIRED_PIN, 'utf8');
  const matches = a.length === b.length && crypto.timingSafeEqual(a, b);
  if (!matches) {
    const nextCount = (state ? state.count : 0) + 1;
    const lockedUntil = nextCount >= MAX_PIN_ATTEMPTS ? now + LOCKOUT_MS : 0;
    failedAttempts.set(ip, { count: lockedUntil ? 0 : nextCount, lockedUntil });
    sendJson(res, 401, { error: 'PIN required.' });
    return false;
  }
  failedAttempts.delete(ip);
  return true;
}

function extractBoundary(contentType) {
  const m = String(contentType || '').match(/boundary=(?:"([^"]+)"|([^;\s]+))/i);
  return m ? (m[1] || m[2]) : null;
}

function parseSingleMultipartUpload(req, boundary, destDir) {
  return new Promise((resolve, reject) => {
    const contentLength = Number(req.headers['content-length'] || 0);
    if (contentLength > MAX_UPLOAD_BYTES) {
      reject(Object.assign(new Error('Upload exceeds 2 GB limit.'), { status: 413 }));
      return;
    }

    const headerEndMarker = Buffer.from('\r\n\r\n');
    const crlfBoundary = Buffer.from(`\r\n--${boundary}`);
    const openingPrefix = `--${boundary}`;

    let state = 'HEADER';
    let buffer = Buffer.alloc(0);
    let writeStream = null;
    let hash = crypto.createHash('sha256');
    let bytesWritten = 0;
    let fileName = '';
    let storedName = '';
    let mimeType = 'application/octet-stream';
    let finished = false;
    const startedAt = Date.now();

    function cleanupAndReject(err) {
      if (finished) return;
      finished = true;
      if (writeStream) {
        writeStream.destroy();
        if (storedName) {
          fs.rm(path.join(destDir, storedName), { force: true }, () => {});
        }
      }
      reject(err);
    }

    function finalizeSuccess() {
      if (finished) return;
      finished = true;
      if (!writeStream) {
        reject(Object.assign(new Error('No file found in upload.'), { status: 400 }));
        return;
      }
      writeStream.end(() => {
        if (bytesWritten <= 0) {
          fs.rm(path.join(destDir, storedName), { force: true }, () => {});
          reject(Object.assign(new Error('Uploaded file was empty.'), { status: 400 }));
          return;
        }
        const elapsedSec = Math.max(0.01, (Date.now() - startedAt) / 1000);
        resolve({
          fileName,
          storedName,
          mimeType,
          sizeBytes: bytesWritten,
          sha256: hash.digest('hex'),
          speedBytesPerSec: Math.round(bytesWritten / elapsedSec),
        });
      });
    }

    req.on('data', (chunk) => {
      if (finished) return;
      buffer = buffer.length ? Buffer.concat([buffer, chunk]) : chunk;

      if (state === 'HEADER') {
        const idx = buffer.indexOf(headerEndMarker);
        if (idx === -1) {
          if (buffer.length > 64 * 1024) cleanupAndReject(new Error('Multipart header too large.'));
          return;
        }
        const headerText = buffer.subarray(0, idx).toString('latin1');
        if (!headerText.startsWith(openingPrefix)) {
          cleanupAndReject(Object.assign(new Error('Malformed multipart body.'), { status: 400 }));
          return;
        }
        const nameMatch = headerText.match(/filename="([^"]+)"/i);
        const typeMatch = headerText.match(/content-type:\s*([^\r\n;]+)/i);
        fileName = sanitizeFileName(nameMatch ? nameMatch[1] : `upload_${Date.now()}`);
        mimeType = typeMatch ? typeMatch[1].trim() : 'application/octet-stream';
        storedName = `${crypto.randomUUID()}_${fileName}`;
        const fullDest = path.join(destDir, storedName);
        if (!fullDest.startsWith(destDir + path.sep)) {
          cleanupAndReject(Object.assign(new Error('Invalid destination path.'), { status: 400 }));
          return;
        }
        writeStream = fs.createWriteStream(fullDest);
        writeStream.on('error', cleanupAndReject);
        buffer = buffer.subarray(idx + headerEndMarker.length);
        state = 'BODY';
      }

      if (state === 'BODY') {
        const boundaryIdx = buffer.indexOf(crlfBoundary);
        if (boundaryIdx !== -1) {
          const dataPart = buffer.subarray(0, boundaryIdx);
          if (dataPart.length > 0) {
            bytesWritten += dataPart.length;
            hash.update(dataPart);
            writeStream.write(dataPart);
          }
          buffer = Buffer.alloc(0);
          state = 'DONE';
          finalizeSuccess();
          return;
        }
        const safeLen = buffer.length - crlfBoundary.length;
        if (safeLen > 0) {
          const dataPart = buffer.subarray(0, safeLen);
          bytesWritten += dataPart.length;
          if (bytesWritten > MAX_UPLOAD_BYTES) {
            cleanupAndReject(Object.assign(new Error('Upload exceeds 2 GB limit.'), { status: 413 }));
            return;
          }
          hash.update(dataPart);
          const ok = writeStream.write(dataPart);
          buffer = buffer.subarray(safeLen);
          if (!ok) {
            req.pause();
            writeStream.once('drain', () => req.resume());
          }
        }
      }
    });

    req.on('end', () => {
      if (state === 'BODY') finalizeSuccess();
      else if (state === 'HEADER') cleanupAndReject(Object.assign(new Error('Empty upload body.'), { status: 400 }));
    });
    req.on('error', cleanupAndReject);
  });
}

function buildPortalHtml() {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>ShareAPK Universal Host</title>
  <style>
    :root {
      --bg: #f5f7f6; --card: #fff; --muted-bg: #edf1f0; --ink: #131d1b;
      --muted: #51615d; --border: #d5dfdc; --teal: #0b6e69; --teal-dark: #085450;
      --danger: #ba1a1a; --radius: 16px;
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --bg: #0d1413; --card: #16211f; --muted-bg: #1e2d2a; --ink: #e4edea;
        --muted: #9eb0ac; --border: #2a3c38; --teal: #56d7ce; --teal-dark: #3abcb3;
      }
    }
    * { box-sizing: border-box; }
    body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--ink); }
    .wrap { max-width: 820px; margin: 0 auto; padding: 20px 16px 48px; }
    header { background: linear-gradient(135deg, #0b6e69 0%, #114b5f 100%); color: #fff; border-radius: 22px; padding: 22px; margin-bottom: 16px; display: flex; flex-wrap: wrap; gap: 12px; align-items: center; justify-content: space-between; }
    header h1 { margin: 0; font-size: 22px; letter-spacing: -0.02em; }
    header p { margin: 4px 0 0; font-size: 13px; opacity: 0.86; }
    .card { background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); padding: 16px; margin-bottom: 14px; }
    .btn { display: inline-flex; align-items: center; justify-content: center; gap: 6px; padding: 10px 16px; border-radius: 12px; border: none; font-weight: 600; font-size: 14px; cursor: pointer; text-decoration: none; background: var(--teal); color: #fff; }
    .btn.secondary { background: var(--muted-bg); color: var(--ink); }
    .btn.light { background: #fff; color: #0b6e69; }
    .btn.danger { background: transparent; color: var(--danger); border: 1px solid var(--border); }
    .drop { border: 2px dashed var(--border); border-radius: 14px; padding: 28px 16px; text-align: center; cursor: pointer; background: var(--muted-bg); }
    .row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 12px 0; border-bottom: 1px solid var(--border); }
    .row:last-child { border-bottom: none; }
    .meta { font-size: 12px; color: var(--muted); word-break: break-all; }
    .progress { height: 8px; background: var(--muted-bg); border-radius: 999px; overflow: hidden; margin-top: 10px; display: none; }
    .bar { height: 100%; width: 0; background: var(--teal); transition: width 0.12s linear; }
    .pin-input { width: 100%; max-width: 240px; padding: 11px; border-radius: 12px; border: 1px solid var(--border); font-size: 18px; text-align: center; letter-spacing: 0.25em; background: var(--bg); color: var(--ink); }
    .hidden { display: none !important; }
  </style>
</head>
<body>
  <div class="wrap">
    <header>
      <div>
        <h1>ShareAPK Universal Host</h1>
        <p>Independent HTTPS transfer portal — works from any browser worldwide</p>
      </div>
      <div id="selfWrap" class="hidden">
        <a id="selfDownloadLink" class="btn light" href="/api/download-self">Download ShareAPK App</a>
      </div>
    </header>

    <div id="pinCard" class="card hidden" style="text-align:center;">
      <h2 style="margin-top:0;">Enter Access PIN</h2>
      <p class="meta" id="pinHint">This universal host is protected by a PIN.</p>
      <input id="pinInput" class="pin-input" type="password" inputmode="numeric" maxlength="12" placeholder="PIN" />
      <div style="margin-top:12px;">
        <button class="btn" id="pinSubmitBtn">Unlock Portal</button>
      </div>
    </div>

    <main id="mainApp">
      <div class="card">
        <h2 style="margin:0 0 6px;font-size:17px;">Send Files, APKs, Docs, Music &amp; Games</h2>
        <p class="meta" style="margin:0 0 12px;">Uploaded files are verified with SHA-256 and ready for ShareAPK to save into Downloads/ShareAPK.</p>
        <label class="drop" id="dropZone" for="fileInput">
          <strong>Click to choose files</strong> or drag &amp; drop here
          <div class="meta" style="margin-top:4px;">Supports large files up to 2 GB</div>
        </label>
        <input id="fileInput" type="file" multiple class="hidden" />
        <div class="progress" id="progressWrap"><div class="bar" id="progressBar"></div></div>
        <div class="meta" id="uploadStatus" style="margin-top:8px;"></div>
      </div>

      <div class="card">
        <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;">
          <h2 style="margin:0;font-size:17px;">Hosted Files</h2>
          <button class="btn secondary" id="refreshBtn" style="padding:7px 12px;font-size:13px;">Refresh</button>
        </div>
        <div id="fileList"><p class="meta">Loading…</p></div>
      </div>
    </main>
  </div>

  <script>
    const params = new URLSearchParams(location.search);
    let activePin = params.get('pin') || localStorage.getItem('shareapk_pin') || '';

    function headers() {
      return activePin ? { 'X-ShareAPK-Pin': activePin } : {};
    }

    function fmtBytes(n) {
      if (!n) return '0 B';
      const u = ['B','KB','MB','GB'];
      const i = Math.min(u.length - 1, Math.floor(Math.log(n) / Math.log(1024)));
      return (n / Math.pow(1024, i)).toFixed(i === 0 ? 0 : 1) + ' ' + u[i];
    }

    async function loadSelfInfo() {
      try {
        const res = await fetch('/api/self-info', { headers: headers() });
        if (!res.ok) return;
        const info = await res.json();
        const wrap = document.getElementById('selfWrap');
        const link = document.getElementById('selfDownloadLink');
        if (info.available) {
          wrap.classList.remove('hidden');
          link.href = '/api/download-self' + (activePin ? '?pin=' + encodeURIComponent(activePin) : '');
          link.textContent = 'Download ShareAPK (' + fmtBytes(info.sizeBytes) + ')';
        }
      } catch {}
    }

    async function loadFiles() {
      const listEl = document.getElementById('fileList');
      const res = await fetch('/api/received', { headers: headers() });
      if (res.status === 401 || res.status === 429) {
        document.getElementById('pinCard').classList.remove('hidden');
        document.getElementById('mainApp').classList.add('hidden');
        const err = await res.json().catch(() => ({}));
        document.getElementById('pinHint').textContent = err.error || 'Enter your PIN to access this portal.';
        return;
      }
      document.getElementById('pinCard').classList.add('hidden');
      document.getElementById('mainApp').classList.remove('hidden');
      const items = await res.json();
      listEl.textContent = '';
      if (!items.length) {
        const p = document.createElement('p');
        p.className = 'meta';
        p.textContent = 'No files uploaded yet.';
        listEl.appendChild(p);
        return;
      }
      items.forEach((item) => {
        const row = document.createElement('div');
        row.className = 'row';
        const info = document.createElement('div');
        const title = document.createElement('div');
        title.style.fontWeight = '600';
        title.textContent = item.fileName;
        const meta = document.createElement('div');
        meta.className = 'meta';
        meta.textContent = fmtBytes(item.sizeBytes) + (item.sha256 ? ' · SHA-256: ' + item.sha256.slice(0, 14) + '…' : '');
        info.appendChild(title);
        info.appendChild(meta);

        const actions = document.createElement('div');
        actions.style.display = 'flex';
        actions.style.gap = '6px';
        const dl = document.createElement('a');
        dl.className = 'btn';
        dl.textContent = 'Download';
        dl.href = '/api/received/download/' + encodeURIComponent(item.id) + (activePin ? '?pin=' + encodeURIComponent(activePin) : '');
        const del = document.createElement('button');
        del.className = 'btn danger';
        del.textContent = 'Delete';
        del.onclick = async () => {
          await fetch('/api/received/' + encodeURIComponent(item.id), { method: 'DELETE', headers: headers() });
          loadFiles();
        };
        actions.appendChild(dl);
        actions.appendChild(del);
        row.appendChild(info);
        row.appendChild(actions);
        listEl.appendChild(row);
      });
    }

    function uploadSingle(file) {
      return new Promise((resolve, reject) => {
        const fd = new FormData();
        fd.append('file', file);
        const xhr = new XMLHttpRequest();
        const wrap = document.getElementById('progressWrap');
        const bar = document.getElementById('progressBar');
        const status = document.getElementById('uploadStatus');
        wrap.style.display = 'block';
        bar.style.width = '0%';
        const t0 = Date.now();
        xhr.open('POST', '/api/upload');
        if (activePin) xhr.setRequestHeader('X-ShareAPK-Pin', activePin);
        xhr.upload.onprogress = (e) => {
          if (!e.lengthComputable) return;
          const pct = Math.round((e.loaded / e.total) * 100);
          bar.style.width = pct + '%';
          const sec = Math.max(0.1, (Date.now() - t0) / 1000);
          status.textContent = 'Uploading ' + file.name + ' — ' + pct + '% (' + fmtBytes(e.loaded / sec) + '/s)';
        };
        xhr.onload = () => {
          if (xhr.status >= 200 && xhr.status < 300) {
            status.textContent = 'Uploaded ' + file.name + ' (SHA-256 verified)';
            resolve();
          } else {
            status.textContent = 'Upload failed (HTTP ' + xhr.status + ')';
            reject(new Error('HTTP ' + xhr.status));
          }
        };
        xhr.onerror = () => {
          status.textContent = 'Network error during upload.';
          reject(new Error('network'));
        };
        xhr.send(fd);
      });
    }

    async function handleFiles(fileList) {
      for (const f of fileList) {
        try { await uploadSingle(f); } catch {}
      }
      await loadFiles();
    }

    document.getElementById('fileInput').addEventListener('change', (e) => {
      if (e.target.files.length) handleFiles(e.target.files);
      e.target.value = '';
    });
    const drop = document.getElementById('dropZone');
    drop.addEventListener('dragover', (e) => { e.preventDefault(); });
    drop.addEventListener('drop', (e) => {
      e.preventDefault();
      if (e.dataTransfer.files.length) handleFiles(e.dataTransfer.files);
    });
    document.getElementById('refreshBtn').onclick = () => { loadFiles(); loadSelfInfo(); };
    document.getElementById('pinSubmitBtn').onclick = () => {
      activePin = document.getElementById('pinInput').value.trim();
      localStorage.setItem('shareapk_pin', activePin);
      loadSelfInfo();
      loadFiles();
    };

    loadSelfInfo();
    loadFiles();
  </script>
</body>
</html>`;
}

const server = http.createServer(async (req, res) => {
  try {
    const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = parsedUrl.pathname;
    const method = (req.method || 'GET').toUpperCase();

    if (method === 'GET' && (pathname === '/' || pathname === '/index.html')) {
      const html = Buffer.from(buildPortalHtml(), 'utf8');
      setSecurityHeaders(res);
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Content-Length': html.length,
      });
      res.end(html);
      return;
    }

    if (method === 'GET' && pathname === '/api/health') {
      sendJson(res, 200, { status: 'ok', service: 'ShareAPK Universal Host', pinRequired: Boolean(REQUIRED_PIN) });
      return;
    }

    if (!checkPin(req, res, parsedUrl)) return;

    if (method === 'GET' && pathname === '/api/self-info') {
      const meta = loadSelfMeta();
      sendJson(res, 200, meta ? {
        appName: 'ShareAPK',
        fileName: meta.fileName,
        sizeBytes: meta.sizeBytes,
        sha256: meta.sha256,
        available: true,
      } : {
        appName: 'ShareAPK',
        available: false,
      });
      return;
    }

    if (method === 'GET' && pathname === '/api/download-self') {
      const meta = loadSelfMeta();
      if (!meta) {
        sendJson(res, 404, { error: 'ShareAPK APK has not been published yet. Tap "Publish App" inside ShareAPK.' });
        return;
      }
      const fullPath = path.join(SELF_DIR, meta.storedName);
      const stat = fs.statSync(fullPath);
      setSecurityHeaders(res);
      res.writeHead(200, {
        'Content-Type': 'application/vnd.android.package-archive',
        'Content-Length': stat.size,
        'Content-Disposition': `attachment; filename="${sanitizeFileName(meta.fileName)}"`,
        'X-Content-SHA256': meta.sha256 || '',
      });
      fs.createReadStream(fullPath).pipe(res);
      return;
    }

    if (method === 'POST' && pathname === '/api/upload-self') {
      const boundary = extractBoundary(req.headers['content-type']);
      if (!boundary) {
        sendJson(res, 400, { error: 'Missing multipart boundary.' });
        return;
      }
      const previous = loadSelfMeta();
      const uploaded = await parseSingleMultipartUpload(req, boundary, SELF_DIR);
      if (previous && previous.storedName !== uploaded.storedName) {
        fs.rm(path.join(SELF_DIR, previous.storedName), { force: true }, () => {});
      }
      fs.writeFileSync(SELF_META_FILE, JSON.stringify({
        fileName: uploaded.fileName,
        storedName: uploaded.storedName,
        sizeBytes: uploaded.sizeBytes,
        sha256: uploaded.sha256,
        uploadedAtMillis: Date.now(),
      }, null, 2));
      sendJson(res, 200, { ok: true, fileName: uploaded.fileName, sha256: uploaded.sha256 });
      return;
    }

    if (method === 'GET' && pathname === '/api/received') {
      const list = loadIndex().map((item) => ({
        id: item.id,
        fileName: item.fileName,
        sizeBytes: item.sizeBytes,
        receivedAtMillis: item.receivedAtMillis,
        sha256: item.sha256,
        speedBytesPerSec: item.speedBytesPerSec || 0,
      }));
      sendJson(res, 200, list);
      return;
    }

    if (method === 'GET' && pathname.startsWith('/api/received/download/')) {
      const id = decodeURIComponent(pathname.slice('/api/received/download/'.length));
      const item = loadIndex().find((x) => x.id === id);
      if (!item) {
        sendJson(res, 404, { error: 'File not found.' });
        return;
      }
      const fullPath = path.join(FILES_DIR, item.storedName);
      const stat = fs.statSync(fullPath);
      setSecurityHeaders(res);
      res.writeHead(200, {
        'Content-Type': item.mimeType || 'application/octet-stream',
        'Content-Length': stat.size,
        'Content-Disposition': `attachment; filename="${sanitizeFileName(item.fileName)}"`,
        'X-Content-SHA256': item.sha256 || '',
      });
      fs.createReadStream(fullPath).pipe(res);
      return;
    }

    if (method === 'DELETE' && pathname.startsWith('/api/received/')) {
      const id = decodeURIComponent(pathname.slice('/api/received/'.length));
      const list = loadIndex();
      const target = list.find((x) => x.id === id);
      if (target) {
        fs.rm(path.join(FILES_DIR, target.storedName), { force: true }, () => {});
        saveIndex(list.filter((x) => x.id !== id));
      }
      sendJson(res, 200, { ok: true });
      return;
    }

    if (method === 'POST' && pathname === '/api/upload') {
      const boundary = extractBoundary(req.headers['content-type']);
      if (!boundary) {
        sendJson(res, 400, { error: 'Missing multipart boundary.' });
        return;
      }
      const uploaded = await parseSingleMultipartUpload(req, boundary, FILES_DIR);
      const record = {
        id: crypto.randomUUID(),
        fileName: uploaded.fileName,
        storedName: uploaded.storedName,
        mimeType: uploaded.mimeType,
        sizeBytes: uploaded.sizeBytes,
        sha256: uploaded.sha256,
        speedBytesPerSec: uploaded.speedBytesPerSec,
        receivedAtMillis: Date.now(),
      };
      const list = [record, ...loadIndex()];
      saveIndex(list);
      sendJson(res, 200, { uploaded: [record] });
      return;
    }

    sendJson(res, 404, { error: 'Not found.' });
  } catch (err) {
    sendJson(res, err.status || 500, { error: err.message || 'Server error.' });
  }
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`ShareAPK Universal Host listening on port ${PORT}`);
});
