# คู่มือ Deploy ขึ้นใช้งานจริง (Production Deployment Guide)

คู่มือนี้อธิบายขั้นตอนนำ **Meridian Ledger** ขึ้นออนไลน์แบบครบระบบ โดยไม่ต้องแก้โค้ดฐานข้อมูล (ใช้ **MySQL 8** เดิม ไม่ต้องเปลี่ยนไป Supabase) รองรับทั้งสายฟรี (**Vercel + Render + Aiven**) และสายรัน 24/7 สำหรับเชื่อม MT5 ตลอดเวลา (**Vercel + Railway**)

---

## ภาพรวมสถาปัตยกรรม Production

```text
[Browser / Mobile] ──HTTPS──▶ Vercel (Frontend React SPA)
                                  │
                                  ▼ HTTPS (VITE_API_BASE_URL)
[MT5 Terminal EA]  ──HTTPS──▶ Render / Railway (Backend Docker Java 21)
                                  │
                                  ▼ TLS (DB_SSL_MODE=REQUIRED)
                              Aiven / Railway (Managed MySQL 8.0 UTC)
```

---

## ขั้นตอนที่ 0: เตรียม GitHub Repository และสร้าง Secret Keys

1. ตรวจสอบว่าไฟล์ `.env` และ `frontend/.env` ไม่ถูก commit ขึ้น GitHub (อยู่ใน `.gitignore` แล้ว) แล้ว push โค้ดขึ้น GitHub Repository (แนะนำแบบ Private หรือ Public ก็ได้)
2. สร้างค่า Secret แบบสุ่มบนเครื่อง Mac เพื่อเตรียมไว้ใส่ในระบบ Cloud (ห้ามใช้ค่า dev):
   ```bash
   # สำหรับ JWT_SECRET (>= 32 bytes)
   openssl rand -base64 48

   # สำหรับ MT5_LOGIN_PEPPER (>= 16 bytes)
   openssl rand -hex 32
   ```

---

## ขั้นตอนที่ 1: สร้างฐานข้อมูล MySQL 8.0

### ทางเลือก A: Aiven for MySQL (Free Tier — แนะนำสำหรับสายฟรี)
1. สมัครและล็อกอินที่ https://console.aiven.io/
2. กด **Create service** → เลือก **MySQL** → เลือกแผน **Free** (เลือก Region เช่น Singapore `aws-ap-southeast-1` หรือใกล้ไทยที่สุด)
3. รอสถานะเป็น **Running** แล้วจดค่าจากหน้า **Overview**:
   - `Host` → เตรียมใส่ใน `DB_HOST`
   - `Port` → เตรียมใส่ใน `DB_PORT` (Aiven มักไม่ใช่ 3306 เช่น `12345`)
   - `Database name` (เช่น `defaultdb`) → เตรียมใส่ใน `DB_NAME`
   - `User` (เช่น `avnadmin`) → เตรียมใส่ใน `DB_USER`
   - `Password` → เตรียมใส่ใน `DB_PASSWORD`
4. ตั้งค่า `DB_SSL_MODE=REQUIRED` และ `DB_POOL_MAX=5` (Aiven บังคับเชื่อมต่อผ่าน TLS)

### ทางเลือก B: Railway MySQL (แนะนำสำหรับเชื่อม MT5 24/7 ไม่หลับ)
1. สร้าง Project ใหม่ใน https://railway.app/
2. กด **+ New** → **Database** → **Add MySQL**
3. นำค่า `MYSQLHOST`, `MYSQLPORT`, `MYSQLDATABASE`, `MYSQLUSER`, `MYSQLPASSWORD` ไปผูกกับบริการ Backend (`DB_SSL_MODE=PREFERRED` หรือ `DISABLED` เมื่อต่อผ่าน Private Network ของ Railway)

> **หมายเหตุ Flyway:** ไม่ต้องรัน SQL เอง เมื่อ Backend บูตครั้งแรก Flyway จะสร้างตารางและรัน Migration `V1`–`V3` ให้อัตโนมัติ

---

## ขั้นตอนที่ 2: Deploy Backend (Spring Boot Docker)

### ทางเลือก A: Render (Free Tier / Starter)
โปรเจกต์มีไฟล์ `backend/Dockerfile` และ `render.yaml` เตรียมไว้แล้ว:
1. ไปที่ https://dashboard.render.com/ → กด **New +** → **Web Service** (หรือ **Blueprint** เพื่ออ่านจาก `render.yaml` อัตโนมัติ)
2. เชื่อมต่อ GitHub Repo แล้วตั้งค่า:
   - **Root Directory:** `backend`
   - **Runtime:** `Docker`
   - **Health Check Path:** `/actuator/health`
3. ใส่ **Environment Variables** ให้ครบ:

| ตัวแปร | ค่าที่ใส่ |
| :--- | :--- |
| `DB_HOST` | Host จาก Aiven / Railway |
| `DB_PORT` | Port จาก Aiven / Railway |
| `DB_NAME` | ชื่อ Database (เช่น `defaultdb`) |
| `DB_USER` | Username ของ MySQL |
| `DB_PASSWORD` | Password ของ MySQL |
| `DB_SSL_MODE` | `REQUIRED` (สำหรับ Aiven) |
| `DB_POOL_MAX` | `5` |
| `JWT_SECRET` | ค่าที่สุ่มจาก `openssl rand -base64 48` |
| `MT5_LOGIN_PEPPER` | ค่าที่สุ่มจาก `openssl rand -hex 32` |
| `CORS_ALLOWED_ORIGINS` | ใส่ `http://localhost:5173` ไว้ก่อน แล้วค่อยเพิ่ม URL ของ Vercel ในขั้นตอนที่ 4 |
| `APP_FRONTEND_URL` | ค่อยเปลี่ยนเป็น URL ของ Vercel ในขั้นตอนที่ 4 |
| `AUTH_DEV_RESET_PREVIEW` | `false` |
| `SPRINGDOC_ENABLED` | `false` |
| `AI_DIGEST_MODE` | `template` |

4. กด **Deploy** แล้วทดสอบเปิด `https://<your-api>.onrender.com/actuator/health` — ต้องตอบกลับ `{"status":"UP"}`

### ทางเลือก B: Railway (ไม่หลับ 24/7)
1. ใน Railway Project เดียวกับ MySQL กด **+ New** → **GitHub Repo**
2. ไปที่ **Settings → Source → Root Directory** ตั้งเป็น `backend` (Railway จะตรวจเจอ `backend/Dockerfile` อัตโนมัติ)
3. ไปที่ **Settings → Networking** กด **Generate Domain** เพื่อรับ URL HTTPS
4. ใส่ Environment Variables ตามตารางเดียวกับด้านบน (Railway inject `PORT` ให้อัตโนมัติ `application.yml` รองรับแล้ว)

---

## ขั้นตอนที่ 3: Deploy Frontend บน Vercel

โปรเจกต์มีไฟล์ `frontend/vercel.json` สำหรับ SPA routing และ security headers เตรียมไว้แล้ว:
1. ไปที่ https://vercel.com/new → Import GitHub Repo
2. ตั้งค่า Project:
   - **Framework Preset:** `Vite`
   - **Root Directory:** `frontend` *(สำคัญมาก)*
   - **Build Command:** `npm run build`
   - **Output Directory:** `dist`
3. ใส่ **Environment Variables**:
   - `VITE_API_BASE_URL` = URL ของ Backend จากขั้นตอนที่ 2 (เช่น `https://meridian-ledger-api.onrender.com` ไม่ต้องใส่ `/` ท้าย)
   - `VITE_GOOGLE_CLIENT_ID` = *(เว้นว่างไว้ก่อน แล้วมาเติมในขั้นตอนที่ 5)*
4. กด **Deploy** จะได้ URL จริง เช่น `https://meridian-ledger.vercel.app`

---

## ขั้นตอนที่ 4: เชื่อม CORS ระหว่าง Backend กับ Vercel

กลับไปที่หน้า Environment Variables ของ **Backend (Render / Railway)** แล้วอัปเดต 2 ค่า:
- `CORS_ALLOWED_ORIGINS` = `https://meridian-ledger.vercel.app` *(ถ้าอยากเทสจากเครื่อง local ด้วยให้คั่นด้วยลูกน้ำ เช่น `https://meridian-ledger.vercel.app,http://localhost:5173`)*
- `APP_FRONTEND_URL` = `https://meridian-ledger.vercel.app`

บันทึกและรอ Backend รีสตาร์ต 1 รอบ

---

## ขั้นตอนที่ 5: เปิดใช้ Login / Sign up ด้วย Google (Gmail)

1. ไปที่ [Google Cloud Console → APIs & Services → Credentials](https://console.cloud.google.com/apis/credentials)
2. หากยังไม่เคยตั้ง OAuth consent screen ให้ตั้งค่าประเภท **External** → ใส่ชื่อแอป `Meridian Ledger` → บันทึก (เพิ่มอีเมลทดสอบหรือกด Publish App)
3. กด **+ CREATE CREDENTIALS** → **OAuth client ID** → Application type: **Web application**
4. ใส่ **Authorized JavaScript origins** ทั้ง 2 URL:
   - `https://meridian-ledger.vercel.app` *(URL จริงของ Vercel)*
   - `http://localhost:5173` *(สำหรับทดสอบในเครื่อง)*
5. กด **Create** แล้วคัดลอก **Client ID** (`xxxxx.apps.googleusercontent.com`):
   - ใส่ใน Backend (Render/Railway): `GOOGLE_CLIENT_ID=xxxxx.apps.googleusercontent.com`
   - ใส่ใน Frontend (Vercel): `VITE_GOOGLE_CLIENT_ID=xxxxx.apps.googleusercontent.com` → กด **Redeploy** บน Vercel 1 ครั้ง

---

## ขั้นตอนที่ 6: (ไม่บังคับ) เปิดส่งอีเมลรีเซ็ตรหัสผ่านด้วย Gmail

เพิ่ม Environment Variables ใน **Backend (Render/Railway)**:
```env
SMTP_HOST=smtp.gmail.com
SMTP_PORT=587
SMTP_USERNAME=your_email@gmail.com
SMTP_PASSWORD=<16-char-google-app-password-without-spaces>
MAIL_FROM=your_email@gmail.com
```
*(สร้าง App Password ได้ที่ https://myaccount.google.com/apppasswords)*

---

## ขั้นตอนที่ 7: อัปเดต MetaTrader 5 Expert Advisor ให้ชี้ไปเซิร์ฟเวอร์จริง

1. เปิด MetaTrader 5 → **Tools → Options → Expert Advisors**
2. ติ๊ก **Allow WebRequest for listed URL** แล้วเพิ่ม URL ของ Backend จริง เช่น `https://meridian-ledger-api.onrender.com`
3. ลาก EA `TradingJournalSync` ลงกราฟแล้วแก้ค่า:
   - `InpApiBaseUrl` = `https://meridian-ledger-api.onrender.com`
   - `InpIntegrationToken` = โทเค็นที่สร้างจากหน้า **การเชื่อมต่อ MT5** บนเว็บจริง

---

## เช็กลิสต์ทดสอบหลังขึ้นใช้งานจริง

- [ ] `GET https://<your-backend>/actuator/health` ตอบ `{"status":"UP"}`
- [ ] เปิดหน้าเว็บ Vercel แล้วรีเฟรชหน้า `/calendar`, `/risk`, `/security` ไม่ติด 404
- [ ] สมัครสมาชิกด้วยรหัสผ่านแข็งแรง / เข้าสู่ระบบด้วย Google สำเร็จ
- [ ] ทดลองเปิด 2FA (สแกน QR ด้วย Google Authenticator) แล้วล็อกเอาต์-ล็อกอินใหม่
- [ ] ทดลองกดลืมรหัสผ่าน (ได้รับอีเมลและตั้งรหัสผ่านใหม่ได้)
- [ ] สร้างบัญชี MT5 + เจนโทเค็น → MT5 EA ส่ง Heartbeat ขึ้นสถานะ `เชื่อมต่อแล้ว`
