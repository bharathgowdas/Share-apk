# ShareAPK Universal Independent Host

Deploy this zero-dependency Node.js server once to get your own permanent `https://` website that works from anywhere in the world — **no phone IP address required**.

## Deploy in 2 minutes (Free HTTPS included)

### Option 1: Render
1. Push this project to GitHub.
2. On [render.com](https://render.com), choose **New → Blueprint** and select your repo.
3. (Optional) Set `SHAREAPK_PIN` to a 6-digit PIN in Environment Variables.
4. Copy the generated `https://<your-app>.onrender.com` URL.

### Option 2: Railway / Fly.io / Google Cloud Run
Deploy the `universal-host/` folder using the included `Dockerfile`. Set an optional `SHAREAPK_PIN` environment variable for PIN protection and mount a persistent volume at `/app/data` if you want uploaded files kept across restarts.

### Option 3: Local / Self-Hosted
```bash
cd universal-host
SHAREAPK_PIN=123456 node server.js
```
Put it behind Caddy, Nginx, or Cloudflare Tunnel to serve over `https://`.

## Connect in ShareAPK Android App
1. Open the **Web** tab in ShareAPK.
2. Enter your permanent `https://` domain in **Universal Independent Host** (and optional PIN).
3. Tap **Connect Universal Host**.
4. Tap **Publish App** to make your APK download link live at `https://<your-domain>/api/download-self`.
