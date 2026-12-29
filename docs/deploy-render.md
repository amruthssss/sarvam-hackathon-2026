# Deploy the NativeGuide backend on Render

> **Status: untested on Render.** The files (`render.yaml`, `backend/Dockerfile`,
> `backend/.dockerignore`) have not yet been deployed to Render. Remove this line once the
> owner has deployed and checked the steps below.

The hosted backend runs on Render's free web plan as one Docker service. It holds **no Sarvam
key**: it runs with `KEY_MODE=user`, and each person types their own Sarvam API key into the
app. The key goes with each request in the `X-Sarvam-Key` header. The server uses it only for
that request's Sarvam calls, and never stores or logs it.

Your own Sarvam key is only for local testing (in `backend/.env` on your computer). Do not add it
to Render. Even if it were added, `KEY_MODE=user` would never use it.

## What the Blueprint creates

`render.yaml` (repo root) describes one free web service:

- **Name:** `nativeguide-backend`.
- **Build:** Docker, from `backend/Dockerfile`.
- **Region:** Singapore, the closest region to India. The region can't be changed later.
- **Health check:** `/healthz`.
- **Instances:** one. Sessions live in memory, so the service must not be scaled out.
- **Environment:**
  - `KEY_MODE` = `user`
  - `LOG_LEVEL` = `INFO`
  - `PORT` = `10000` (Render's default web port)
  - `ADMIN_TOKEN` and `DEMO_TOKEN`: Render asks for these when the Blueprint is first created. They are never stored in the repo.

## Owner steps

1. **Create a Render account.** Go to <https://render.com> and sign up. Signing up with GitHub saves a step.
2. **Connect GitHub.** In the Render Dashboard, connect your GitHub account and give Render access to the NativeGuide repository (only this repository is enough).
3. **Make a New Blueprint.**
   - In the Dashboard choose **New → Blueprint**, then pick the NativeGuide repository and the branch to deploy (usually `main`).
   - Render reads `render.yaml` and shows one service, `nativeguide-backend`.
4. **Set `ADMIN_TOKEN`.** Render asks for the values of `ADMIN_TOKEN` and `DEMO_TOKEN` before it creates the service.
   - `ADMIN_TOKEN`: a long random value of at least 16 characters, for your own status page. To make one, run
     `python -c "import secrets; print(secrets.token_urlsafe(32))"` and paste the output. Keep it private, for example in your password manager.
   - `DEMO_TOKEN`: leave it **empty**. Each person then pays for Sarvam with their own key. The normal app sends no demo token, so any value here locks out every normal app; a demo token works only with a developer build (dev settings on), which has a "Demo token (if needed)" box. If Render won't let you leave it empty, create the service with any value, then delete `DEMO_TOKEN` in the service's **Environment** tab.
   - Then click **Apply** (or **Deploy Blueprint**). The first build takes a few minutes.
5. **Build the https URL into the app.**
   - When the service shows **Live**, copy its URL from the top of the service page. It looks like `https://nativeguide-backend-xxxx.onrender.com`.
   - Check it in a browser: `https://<your-url>/healthz` should show `{"status":"ok","sarvam":"live"}`.
   - Put the URL in `android/local.properties` (git-ignored, never commit it) as `nativeguide.backendUrl=https://<your-url>`, or set the environment variable `NATIVEGUIDE_BACKEND_URL`, then build the app (`.\gradlew.bat :app:assembleDebug` in `android/`). The app uses only that URL. It must be `https://`, and the app never shows it.
   - On the phone, type your Sarvam API key into **Your Sarvam API key**, tap **Save**, then **Check key**. It should report that the key is OK.

## After deploying

- **Status page (counts only).** The response holds installs, steps and transcriptions today, errors today and uptime. It never holds goals, screens, keys or install ids.

  ```
  curl -H "X-Admin-Token: <your ADMIN_TOKEN>" https://<your-url>/v1/admin/status
  ```

  - If `ADMIN_TOKEN` is not set, this page does not exist (404).
  - The counts live in memory. They reset at 00:00 UTC (05:30 IST), and whenever the service restarts or wakes from sleep.
- **Sleep.** The free plan sleeps after 15 minutes without requests. The next request wakes it in about a minute. While it wakes, the app may say the server could not be reached, or "Check key" may report that Sarvam is unavailable. Wait a minute and try again.
- **Limits.** Each install (the app sends an anonymous random id) gets 30 requests a minute and 600 a day, and "Check key" is limited to 60 a minute for all installs together; more get `429 rate_limited`. Change them with the `RATE_PER_MINUTE`, `RATE_PER_DAY` and `KEY_CHECK_PER_MINUTE` environment variables in the service's **Environment** tab.
- **Updates.** Every push to the deployed branch that changes files under `backend/` rebuilds and redeploys the service.
- **Parallel planner calls.** `PLANNER_PARALLEL` (default `2`, range 1 to 3) starts that many identical planner calls for each step and uses the first valid reply. `2` roughly doubles the planner tokens per step, paid from each person's own key; set it to `1` in the service's **Environment** tab to turn it off.
- **Changing tokens later.** Render asks for `ADMIN_TOKEN` and `DEMO_TOKEN` only when the Blueprint is first created. To change them later, edit them in the service's **Environment** tab; Render then redeploys the service.

## Run the same image locally (optional)

With Docker running, from the repo root. These commands use no key at all:

```
docker build -t nativeguide-backend backend
docker run --rm -e PORT=8000 -p 8000:8000 nativeguide-backend
curl http://localhost:8000/healthz
```

The image never contains `backend/.env`, the tests or any caches (see `backend/.dockerignore`).
Check this with `docker run --rm --entrypoint sh nativeguide-backend -c "ls -a /app"`.
