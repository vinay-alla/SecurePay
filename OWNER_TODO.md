# Owner to-do

Steps that need your account, key or decision. The code for each is finished and tested; nothing here is needed to run
the project locally. Never put a real key in the repository: enter it in the Render dashboard.

Render: open https://dashboard.render.com, choose the **securepay** service, then **Environment**. After adding a
variable choose **Save, rebuild, and deploy**.

## 1. Move the database before about 17 January 2027 (required)

Render deletes a free database 30 days after it was created, plus a short grace period. Without this step the live site
stops working.

1. Create a free account at https://neon.com.
2. Follow [docs/DATABASE_MOVE.md](docs/DATABASE_MOVE.md). The commands were rehearsed on throwaway databases, including
   the way back.

## 2. Send real email (recommended)

Without this, sign-in codes appear on screen and alerts stay inside the app. Render's free plan blocks the normal mail
ports, so use Resend, which works over HTTPS.

1. Create an account at https://resend.com and add an API key with *Sending access*.
2. To email anyone other than yourself you must verify a domain you own (**Domains → Add domain**, then add the DNS
   records it shows). Without a domain, Resend only delivers to your own address.
3. On Render set `RESEND_API_KEY` to the key and `MAIL_FROM` to `SecurePay <alerts@your-domain>`.
4. Check: register with your own address on the live site. The code should arrive by email and no longer show on screen.

## 3. Card top-ups with Razorpay test keys (optional)

1. In https://dashboard.razorpay.com switch to **Test mode**, then **Account & Settings → API keys → Generate test key**.
2. **Webhooks → Add**: URL `https://securepay-d72d.onrender.com/api/webhooks/razorpay`, a long random secret, and the events
   `payment.captured`, `payment.authorized`, `payment.failed` and `order.paid`.
3. On Render set `RAZORPAY_KEY_ID` (must start with `rzp_test_`; the app refuses a live key), `RAZORPAY_KEY_SECRET` and
   `RAZORPAY_WEBHOOK_SECRET`.
4. Check: **Add money → Add by card** with one of Razorpay's published test cards.

## 4. Train the fraud model on PaySim (optional)

The dataset is not in this repository, so every published number is still labelled *synthetic data*.

1. Sign in to Kaggle, open https://www.kaggle.com/datasets/ealaxi/paysim1 and choose **Download** (about 180 MB zipped).
2. Unzip it, rename the CSV to `paysim.csv` and put it at `ml-service/datasets/paysim.csv` (Git ignores it).
3. Train into the folder the live service uses:

   ```powershell
   cd ml-service
   .venv\Scripts\python training\train.py --source paysim --models-dir pretrained
   ```

4. Copy `pretrained/metrics.json` to `results/metrics.json`, update the two result tables in `README.md` from it, and commit
   `pretrained/` and `results/`. Render then serves this model instead of training one.

## 5. Encryption key (check once)

`DATA_ENCRYPTION_KEY` should exist on the Render service. `render.yaml` generates it for a new Blueprint; a service created
before that was added may not have it. If it is missing, add it with 48 or more random characters and leave `JWT_SECRET`
as it is: values encrypted before are still readable and are re-encrypted at the next start. After that, never change or
delete `DATA_ENCRYPTION_KEY`.

## 6. Your own domain (optional)

Set `APP_URL` to the new address, for example `https://pay.example.com`. Passkeys belong to one address: those added at the
`onrender.com` address stop working, and people add them again. Without a custom domain there is nothing to set.

## 7. More than one server (optional, paid plan)

Create a Key Value (Redis) instance on Render and set `REDIS_URL` on the service to its internal URL. The log then shows
"Connected to Redis". With one server leave it unset.
