package com.example.data

/**
 * Self-contained responsive web portal served by [LocalWebTransferServer].
 * Uses safe DOM textContent insertion (no innerHTML with untrusted data).
 */
object WebPortalHtml {
    fun build(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>ShareAPK Web Transfer</title>
  <style>
    :root {
      --bg: #f5f7f6;
      --card: #ffffff;
      --card-muted: #eef2f0;
      --ink: #131d1b;
      --muted: #4c5d59;
      --border: #d4ddd9;
      --teal: #0b6e69;
      --teal-dark: #085450;
      --teal-soft: #cdeeeb;
      --teal-pill: #d3efec;
      --amber: #c85d1f;
      --amber-soft: #ffe5d4;
      --danger: #ba1a1a;
      --radius: 16px;
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --bg: #0d1413;
        --card: #172220;
        --card-muted: #1e2c29;
        --ink: #e2ebe8;
        --muted: #9eb0ac;
        --border: #2a3b37;
        --teal: #56d7ce;
        --teal-dark: #38bcb3;
        --teal-pill: #0f4c49;
        --amber: #ffb284;
        --amber-soft: #5c2807;
      }
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Inter, sans-serif;
      background: var(--bg);
      color: var(--ink);
      line-height: 1.45;
    }
    .wrap {
      max-width: 920px;
      margin: 0 auto;
      padding: 20px 16px 48px;
    }
    header {
      background: linear-gradient(135deg, #0b6e69 0%, #114b5f 100%);
      color: #fff;
      border-radius: 22px;
      padding: 22px 22px 20px;
      display: flex;
      flex-wrap: wrap;
      gap: 14px;
      align-items: center;
      justify-content: space-between;
      margin-bottom: 18px;
    }
    .brand { display: flex; align-items: center; gap: 12px; }
    .brand-mark {
      width: 44px; height: 44px; border-radius: 12px;
      background: rgba(255,255,255,0.16);
      display: grid; place-items: center;
      font-weight: 800; font-size: 18px; letter-spacing: -0.04em;
    }
    header h1 { margin: 0; font-size: 21px; letter-spacing: -0.02em; }
    header p { margin: 2px 0 0; font-size: 13px; opacity: 0.85; }
    .status-pill {
      display: inline-flex; align-items: center; gap: 7px;
      background: rgba(255,255,255,0.16);
      padding: 7px 13px; border-radius: 999px;
      font-size: 12px; font-weight: 600;
    }
    .dot { width: 8px; height: 8px; border-radius: 999px; background: #6ee7b7; }
    .tabs {
      display: flex; gap: 8px; margin-bottom: 16px;
      background: var(--card-muted); padding: 5px; border-radius: 14px;
    }
    .tab {
      flex: 1; border: none; background: transparent; color: var(--muted);
      padding: 11px 14px; border-radius: 10px; font-weight: 600; font-size: 14px;
      cursor: pointer; transition: 0.15s ease;
    }
    .tab.active {
      background: var(--card); color: var(--ink);
      box-shadow: 0 1px 3px rgba(0,0,0,0.08);
    }
    .card {
      background: var(--card); border: 1px solid var(--border);
      border-radius: var(--radius); padding: 16px;
    }
    .pin-gate {
      max-width: 380px; margin: 40px auto; text-align: center;
      padding: 28px 22px;
    }
    .pin-input {
      width: 100%; font-size: 24px; text-align: center; letter-spacing: 0.35em;
      padding: 12px; border-radius: 12px; border: 1.5px solid var(--border);
      background: var(--bg); color: var(--ink); margin: 14px 0;
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    }
    .search-row { display: flex; gap: 10px; margin-bottom: 14px; flex-wrap: wrap; }
    .search-input {
      flex: 1; min-width: 200px;
      padding: 11px 14px; border-radius: 12px;
      border: 1px solid var(--border); background: var(--card);
      color: var(--ink); font-size: 14px;
    }
    .btn {
      border: none; border-radius: 10px; cursor: pointer;
      padding: 9px 14px; font-size: 13px; font-weight: 600;
      display: inline-flex; align-items: center; justify-content: center; gap: 6px;
      text-decoration: none; transition: 0.15s ease;
    }
    .btn-primary { background: var(--teal); color: #fff; }
    @media (prefers-color-scheme: dark) {
      .btn-primary { color: #003330; }
    }
    .btn-soft { background: var(--teal-pill); color: var(--ink); }
    .btn-outline {
      background: transparent; color: var(--ink);
      border: 1px solid var(--border);
    }
    .grid { display: grid; gap: 10px; }
    .app-row {
      background: var(--card); border: 1px solid var(--border);
      border-radius: var(--radius); padding: 12px 14px;
      display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
    }
    .app-icon {
      width: 48px; height: 48px; border-radius: 12px;
      background: var(--card-muted); object-fit: contain; padding: 3px; flex-shrink: 0;
    }
    .app-meta { flex: 1; min-width: 170px; }
    .app-title { font-weight: 700; font-size: 15px; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
    .badge {
      font-size: 10px; font-weight: 700; padding: 2px 6px; border-radius: 6px;
      background: var(--amber-soft); color: var(--amber);
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    }
    .app-sub {
      font-size: 12px; color: var(--muted); word-break: break-all;
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    }
    .actions { display: flex; gap: 6px; flex-wrap: wrap; }
    .dropzone {
      border: 2px dashed var(--teal);
      border-radius: 18px;
      padding: 34px 20px;
      text-align: center;
      background: var(--card);
      transition: 0.15s ease;
    }
    .dropzone.drag { background: var(--teal-pill); transform: scale(1.01); }
    .dropzone h2 { margin: 0 0 6px; font-size: 18px; }
    .dropzone p { margin: 0 0 16px; color: var(--muted); font-size: 13.5px; }
    .progress-wrap {
      margin-top: 14px; display: none; text-align: left;
    }
    .progress-bar {
      height: 10px; border-radius: 999px; background: var(--card-muted); overflow: hidden;
    }
    .progress-fill {
      height: 100%; width: 0%; background: var(--teal); transition: width 0.15s linear;
    }
    .muted { color: var(--muted); font-size: 13px; }
    .toast {
      position: fixed; bottom: 18px; left: 50%; transform: translateX(-50%);
      background: #131d1b; color: #fff; padding: 10px 18px;
      border-radius: 999px; font-size: 13px; font-weight: 500;
      display: none; box-shadow: 0 6px 20px rgba(0,0,0,0.2); z-index: 50;
    }
    .hidden { display: none !important; }
    .empty { text-align: center; padding: 28px 14px; color: var(--muted); }
    .section-title { font-size: 14px; font-weight: 700; margin: 20px 0 10px; }
  </style>
</head>
<body>
  <div class="wrap">
    <header>
      <div class="brand">
        <div class="brand-mark">SA</div>
        <div>
          <h1>ShareAPK Web Portal</h1>
          <p>Direct browser transfer over local Wi-Fi — no cloud, no limits</p>
        </div>
      </div>
      <div class="status-pill"><span class="dot"></span><span id="connLabel">Connected</span></div>
    </header>

    <div id="pinGate" class="card pin-gate hidden">
      <h2 style="margin:0 0 6px;">Enter 6-Digit Pairing Code</h2>
      <p class="muted" style="margin:0;">Shown in ShareAPK on your phone. Refreshes on every try.</p>
      <input id="pinInput" class="pin-input" type="tel" inputmode="numeric" maxlength="6" placeholder="000000" autocomplete="off" />
      <button id="pinSubmit" class="btn btn-primary" style="width:100%; padding:12px;">Pair &amp; Unlock</button>
      <p id="pinError" style="color:var(--danger); font-size:13px; margin:10px 0 0;"></p>
    </div>

    <main id="portalMain" class="hidden">
      <div id="selfAppBanner" class="card" style="display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:12px; margin-bottom:14px; border-color: var(--teal);">
        <div style="min-width:190px; flex:1;">
          <div style="font-weight:700; font-size:15px;">Get ShareAPK App for Android</div>
          <div id="selfAppMeta" class="muted">Install ShareAPK directly on another phone over Wi-Fi</div>
        </div>
        <div class="actions">
          <a id="downloadSelfBtn" class="btn btn-primary" href="/api/download-self">Download App (.apk)</a>
          <button id="copySelfLinkBtn" class="btn btn-soft" type="button">Copy Link</button>
        </div>
      </div>

      <div class="tabs">
        <button id="tabDownload" class="tab active" type="button">Apps &amp; Games</button>
        <button id="tabFiles" class="tab" type="button">Files &amp; Music</button>
        <button id="tabUpload" class="tab" type="button">Send to Phone</button>
      </div>

      <section id="panelDownload">
        <div class="search-row">
          <input id="searchBox" class="search-input" type="search" placeholder="Search apps, games or package…" />
          <button id="refreshApps" class="btn btn-outline" type="button">Refresh</button>
        </div>
        <div id="appsList" class="grid"></div>
      </section>

      <section id="panelFiles" class="hidden">
        <div class="search-row">
          <input id="fileSearchBox" class="search-input" type="search" placeholder="Search files, docs, music or games…" />
          <button id="refreshFiles" class="btn btn-outline" type="button">Refresh</button>
        </div>
        <div id="sharedFilesList" class="grid"></div>
      </section>

      <section id="panelUpload" class="hidden">
        <div id="dropzone" class="dropzone">
          <h2>Send APK or any file to phone</h2>
          <p>Files are saved straight to <strong>Downloads/ShareAPK</strong> on the phone.</p>
          <input id="fileInput" type="file" multiple style="display:none;" />
          <button id="pickFiles" class="btn btn-primary" type="button" style="padding:12px 22px;">Choose Files</button>
          <div id="progressWrap" class="progress-wrap">
            <div style="display:flex; justify-content:space-between; font-size:12.5px; margin-bottom:5px;">
              <span id="progressLabel">Uploading…</span>
              <span id="progressPct">0%</span>
            </div>
            <div class="progress-bar"><div id="progressFill" class="progress-fill"></div></div>
          </div>
        </div>

        <div class="section-title">Recently Sent to Phone</div>
        <div id="receivedList" class="grid"></div>
      </section>
    </main>
  </div>

  <div id="toast" class="toast"></div>

  <script>
    (function () {
      let sessionToken = sessionStorage.getItem("shareapk_session") || "";
      let initialPin = new URLSearchParams(window.location.search).get("pin") || "";
      let allApps = [];
      let allSharedFiles = [];

      const pinGate = document.getElementById("pinGate");
      const pinInput = document.getElementById("pinInput");
      const pinSubmit = document.getElementById("pinSubmit");
      const pinError = document.getElementById("pinError");
      const portalMain = document.getElementById("portalMain");
      const appsList = document.getElementById("appsList");
      const sharedFilesList = document.getElementById("sharedFilesList");
      const receivedList = document.getElementById("receivedList");
      const searchBox = document.getElementById("searchBox");
      const fileSearchBox = document.getElementById("fileSearchBox");
      const toastEl = document.getElementById("toast");

      function showToast(msg) {
        toastEl.textContent = msg;
        toastEl.style.display = "block";
        clearTimeout(showToast._t);
        showToast._t = setTimeout(() => { toastEl.style.display = "none"; }, 2800);
      }

      function authQuery(prefix) {
        return sessionToken ? prefix + "session=" + encodeURIComponent(sessionToken) : "";
      }

      function fmtBytes(bytes) {
        if (!bytes || bytes <= 0) return "0 B";
        const units = ["B", "KB", "MB", "GB"];
        let i = 0, val = bytes;
        while (val >= 1024 && i < units.length - 1) { val /= 1024; i++; }
        return (val >= 10 || i === 0 ? val.toFixed(0) : val.toFixed(1)) + " " + units[i];
      }

      async function apiFetch(path) {
        const sep = path.includes("?") ? "&" : "?";
        const url = path + authQuery(sep);
        const res = await fetch(url, {
          headers: sessionToken ? { "X-ShareAPK-Session": sessionToken } : {},
          credentials: "same-origin",
        });
        return res;
      }

      async function attemptPair(code) {
        const cleaned = String(code || "").replace(/\D/g, "").slice(0, 6);
        if (cleaned.length !== 6) {
          pinError.textContent = "Enter all 6 digits shown on your phone.";
          return false;
        }
        pinSubmit.disabled = true;
        try {
          const res = await fetch("/api/pair", {
            method: "POST",
            headers: { "Content-Type": "application/json", "X-ShareAPK-Pin": cleaned },
            body: JSON.stringify({ code: cleaned }),
            credentials: "same-origin",
          });
          const data = await res.json().catch(() => ({}));
          if (res.ok && data.paired && data.token) {
            sessionToken = data.token;
            sessionStorage.setItem("shareapk_session", sessionToken);
            pinInput.value = "";
            pinError.textContent = "";
            return await loadApps();
          }
          pinInput.value = "";
          pinError.textContent = data.error || "Invalid code — a new 6-digit code is now shown on your phone.";
          return false;
        } catch (_) {
          pinError.textContent = "Connection error. Please try again.";
          return false;
        } finally {
          pinSubmit.disabled = false;
        }
      }

      async function loadSelfInfo() {
        const res = await apiFetch("/api/self-info");
        if (!res.ok) return;
        const info = await res.json();
        const dlBtn = document.getElementById("downloadSelfBtn");
        const meta = document.getElementById("selfAppMeta");
        const dlPath = "/api/download-self" + authQuery("?");
        dlBtn.href = dlPath;
        if (info.available) {
          meta.textContent = "ShareAPK v" + info.versionName + " • " + fmtBytes(info.sizeBytes) + " • Direct APK installer";
        }
      }

      function copyText(text, label) {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(text).then(() => showToast(label)).catch(() => showToast(text));
        } else {
          const ta = document.createElement("textarea");
          ta.value = text;
          document.body.appendChild(ta);
          ta.select();
          try { document.execCommand("copy"); showToast(label); } catch (_) { showToast(text); }
          ta.remove();
        }
      }

      async function loadApps() {
        const res = await apiFetch("/api/apps");
        if (res.status === 401 || res.status === 429) {
          portalMain.classList.add("hidden");
          pinGate.classList.remove("hidden");
          return false;
        }
        pinGate.classList.add("hidden");
        portalMain.classList.remove("hidden");
        allApps = await res.json();
        renderApps();
        loadSelfInfo();
        loadSharedFiles();
        loadReceived();
        return true;
      }

      async function loadSharedFiles() {
        const res = await apiFetch("/api/files");
        if (!res.ok) return;
        allSharedFiles = await res.json();
        renderSharedFiles();
      }

      function renderSharedFiles() {
        const q = (fileSearchBox.value || "").trim().toLowerCase();
        const filtered = allSharedFiles.filter(f =>
          !q || f.fileName.toLowerCase().includes(q) || (f.category || "").toLowerCase().includes(q)
        );
        sharedFilesList.replaceChildren();
        if (!filtered.length) {
          const empty = document.createElement("div");
          empty.className = "card empty";
          empty.textContent = "No files, docs, or music shared yet. Add them in the Files tab on the phone.";
          sharedFilesList.appendChild(empty);
          return;
        }
        for (const item of filtered) {
          const row = document.createElement("div");
          row.className = "app-row";
          const meta = document.createElement("div");
          meta.className = "app-meta";
          const title = document.createElement("div");
          title.className = "app-title";
          const nameSpan = document.createElement("span");
          nameSpan.textContent = item.fileName;
          const catBadge = document.createElement("span");
          catBadge.className = "badge";
          catBadge.textContent = (item.category || "FILE").toUpperCase();
          title.append(nameSpan, catBadge);
          const sub = document.createElement("div");
          sub.className = "app-sub";
          const hashShort = item.sha256 ? " • SHA-256 " + item.sha256.slice(0, 12) + "…" : "";
          sub.textContent = fmtBytes(item.sizeBytes) + hashShort;
          meta.append(title, sub);
          const actions = document.createElement("div");
          actions.className = "actions";
          const dl = document.createElement("a");
          dl.className = "btn btn-primary";
          dl.textContent = "Download";
          dl.href = "/api/files/download/" + encodeURIComponent(item.id) + authQuery("?");
          actions.appendChild(dl);
          row.append(meta, actions);
          sharedFilesList.appendChild(row);
        }
      }

      async function loadReceived() {
        const res = await apiFetch("/api/received");
        if (!res.ok) return;
        const items = await res.json();
        receivedList.replaceChildren();
        if (!items.length) {
          const empty = document.createElement("div");
          empty.className = "card empty";
          empty.textContent = "No files sent to this phone yet.";
          receivedList.appendChild(empty);
          return;
        }
        for (const item of items) {
          const row = document.createElement("div");
          row.className = "app-row";
          const meta = document.createElement("div");
          meta.className = "app-meta";
          const title = document.createElement("div");
          title.className = "app-title";
          const nameSpan = document.createElement("span");
          nameSpan.textContent = item.fileName;
          title.appendChild(nameSpan);
          if (item.sha256) {
            const vBadge = document.createElement("span");
            vBadge.className = "badge";
            vBadge.textContent = "SHA-256 OK";
            title.appendChild(vBadge);
          }
          const sub = document.createElement("div");
          sub.className = "app-sub";
          const spd = item.speedBytesPerSec > 0 ? " • " + fmtBytes(item.speedBytesPerSec) + "/s" : "";
          const hashShort = item.sha256 ? " • " + item.sha256.slice(0, 12) + "…" : "";
          sub.textContent = fmtBytes(item.sizeBytes) + spd + " • Downloads/ShareAPK" + hashShort;
          meta.append(title, sub);

          const actions = document.createElement("div");
          actions.className = "actions";
          const dl = document.createElement("a");
          dl.className = "btn btn-soft";
          dl.textContent = "Download";
          dl.href = "/api/received/download/" + encodeURIComponent(item.id) + authQuery("?");
          actions.appendChild(dl);

          row.append(meta, actions);
          receivedList.appendChild(row);
        }
      }

      function renderApps() {
        const q = (searchBox.value || "").trim().toLowerCase();
        const filtered = allApps.filter(a =>
          !q || a.label.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q)
        );
        appsList.replaceChildren();
        if (!filtered.length) {
          const empty = document.createElement("div");
          empty.className = "card empty";
          empty.textContent = "No matching apps shared right now.";
          appsList.appendChild(empty);
          return;
        }
        for (const app of filtered) {
          const row = document.createElement("div");
          row.className = "app-row";

          const img = document.createElement("img");
          img.className = "app-icon";
          img.alt = app.label;
          img.loading = "lazy";
          img.src = "/api/icon/" + encodeURIComponent(app.packageName) + authQuery("?");

          const meta = document.createElement("div");
          meta.className = "app-meta";

          const title = document.createElement("div");
          title.className = "app-title";
          const nameSpan = document.createElement("span");
          nameSpan.textContent = app.label;
          title.appendChild(nameSpan);
          if (app.isSplitApk) {
            const badge = document.createElement("span");
            badge.className = "badge";
            badge.textContent = "SPLIT";
            title.appendChild(badge);
          }

          const sub = document.createElement("div");
          sub.className = "app-sub";
          sub.textContent = app.packageName + " • v" + app.versionName + " • " + fmtBytes(app.totalSizeBytes);
          meta.append(title, sub);

          const actions = document.createElement("div");
          actions.className = "actions";

          const primaryFmt = app.isSplitApk ? "apks" : "apk";
          const primaryBtn = document.createElement("a");
          primaryBtn.className = "btn btn-primary";
          primaryBtn.textContent = app.isSplitApk ? "Download .apks" : "Download .apk";
          primaryBtn.href = "/api/download/" + encodeURIComponent(app.packageName) + "?format=" + primaryFmt + authQuery("&");

          const zipBtn = document.createElement("a");
          zipBtn.className = "btn btn-soft";
          zipBtn.textContent = "ZIP";
          zipBtn.href = "/api/download/" + encodeURIComponent(app.packageName) + "?format=zip" + authQuery("&");

          const copyBtn = document.createElement("button");
          copyBtn.className = "btn btn-outline";
          copyBtn.type = "button";
          copyBtn.textContent = "Copy Link";
          copyBtn.addEventListener("click", () => {
            const fullUrl = window.location.origin + primaryBtn.getAttribute("href");
            copyText(fullUrl, "Copied download link for " + app.label);
          });

          actions.append(primaryBtn, zipBtn, copyBtn);
          row.append(img, meta, actions);
          appsList.appendChild(row);
        }
      }

      function uploadSingle(file, index, total) {
        return new Promise((resolve, reject) => {
          const progressLabel = document.getElementById("progressLabel");
          const progressPct = document.getElementById("progressPct");
          const progressFill = document.getElementById("progressFill");
          const startedAt = Date.now();
          const form = new FormData();
          form.append("file", file, file.name);

          progressLabel.textContent = "Sending (" + (index + 1) + "/" + total + "): " + file.name;
          progressPct.textContent = "0%";
          progressFill.style.width = "0%";

          const xhr = new XMLHttpRequest();
          xhr.open("POST", "/api/upload" + authQuery("?"));
          if (sessionToken) xhr.setRequestHeader("X-ShareAPK-Session", sessionToken);

          xhr.upload.onprogress = function (e) {
            if (e.lengthComputable) {
              const pct = Math.round((e.loaded / e.total) * 100);
              const elapsed = Math.max((Date.now() - startedAt) / 1000, 0.05);
              const bps = e.loaded / elapsed;
              progressPct.textContent = pct + "% · " + fmtBytes(bps) + "/s";
              progressFill.style.width = pct + "%";
            }
          };
          xhr.onload = function () {
            if (xhr.status >= 200 && xhr.status < 300) {
              resolve(true);
            } else if (xhr.status === 401 || xhr.status === 429) {
              sessionToken = "";
              sessionStorage.removeItem("shareapk_session");
              portalMain.classList.add("hidden");
              pinGate.classList.remove("hidden");
              pinError.textContent = xhr.status === 429 ? "Too many tries. Wait 15 seconds." : "Session expired. Enter the new 6-digit code.";
              reject(new Error("auth"));
            } else {
              reject(new Error("http_" + xhr.status));
            }
          };
          xhr.onerror = () => reject(new Error("network"));
          xhr.send(form);
        });
      }

      async function uploadFiles(fileList) {
        const files = Array.from(fileList || []);
        if (!files.length) return;
        const progressWrap = document.getElementById("progressWrap");
        const progressLabel = document.getElementById("progressLabel");
        const progressPct = document.getElementById("progressPct");
        const progressFill = document.getElementById("progressFill");
        progressWrap.style.display = "block";

        try {
          for (let i = 0; i < files.length; i++) {
            await uploadSingle(files[i], i, files.length);
          }
          progressPct.textContent = "100% · Verified";
          progressFill.style.width = "100%";
          progressLabel.textContent = "Saved to Downloads/ShareAPK!";
          showToast("Saved " + files.length + " file" + (files.length === 1 ? "" : "s") + " to Downloads/ShareAPK");
          loadReceived();
        } catch (err) {
          progressLabel.textContent = "Upload stopped (" + err.message + ")";
          showToast("Upload failed");
        }
      }

      function selectTab(active) {
        const map = [
          ["tabDownload", "panelDownload"],
          ["tabFiles", "panelFiles"],
          ["tabUpload", "panelUpload"],
        ];
        for (const [t, p] of map) {
          document.getElementById(t).classList.toggle("active", t === active);
          document.getElementById(p).classList.toggle("hidden", t !== active);
        }
        if (active === "tabFiles") loadSharedFiles();
        if (active === "tabUpload") loadReceived();
      }
      document.getElementById("tabDownload").addEventListener("click", () => selectTab("tabDownload"));
      document.getElementById("tabFiles").addEventListener("click", () => selectTab("tabFiles"));
      document.getElementById("tabUpload").addEventListener("click", () => selectTab("tabUpload"));

      document.getElementById("copySelfLinkBtn").addEventListener("click", () => {
        const fullUrl = window.location.origin + "/api/download-self" + authQuery("?");
        copyText(fullUrl, "Copied ShareAPK download link");
      });

      searchBox.addEventListener("input", renderApps);
      fileSearchBox.addEventListener("input", renderSharedFiles);
      document.getElementById("refreshApps").addEventListener("click", loadApps);
      document.getElementById("refreshFiles").addEventListener("click", loadSharedFiles);

      pinSubmit.addEventListener("click", async () => {
        await attemptPair(pinInput.value);
      });
      pinInput.addEventListener("keydown", e => { if (e.key === "Enter") pinSubmit.click(); });

      const dropzone = document.getElementById("dropzone");
      const fileInput = document.getElementById("fileInput");
      document.getElementById("pickFiles").addEventListener("click", () => fileInput.click());
      fileInput.addEventListener("change", () => { uploadFiles(fileInput.files); fileInput.value = ""; });
      ["dragenter", "dragover"].forEach(ev => dropzone.addEventListener(ev, e => {
        e.preventDefault(); dropzone.classList.add("drag");
      }));
      ["dragleave", "drop"].forEach(ev => dropzone.addEventListener(ev, e => {
        e.preventDefault(); dropzone.classList.remove("drag");
      }));
      dropzone.addEventListener("drop", e => uploadFiles(e.dataTransfer.files));

      async function boot() {
        try {
          const res = await fetch("/api/pair-status", {
            headers: sessionToken ? { "X-ShareAPK-Session": sessionToken } : {},
            credentials: "same-origin",
          });
          const status = await res.json().catch(() => ({ requirePin: true, paired: false }));
          if (!status.requirePin || status.paired) {
            await loadApps();
            return;
          }
          if (initialPin) {
            const p = initialPin;
            initialPin = "";
            window.history.replaceState({}, document.title, window.location.pathname);
            await attemptPair(p);
            return;
          }
          portalMain.classList.add("hidden");
          pinGate.classList.remove("hidden");
          pinInput.focus();
        } catch (_) {
          await loadApps();
        }
      }
      boot();
    })();
  </script>
</body>
</html>
    """.trimIndent()
}
