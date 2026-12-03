# คู่มือการติดตั้งและเชื่อมต่อ MT5 EA (Read-Only Sync)

เอกสารนี้อธิบายขั้นตอนการติดตั้ง Expert Advisor `TradingJournalSync.mq5` (`v1.0.1`) เพื่อส่งประวัติการเทรด (Deals) และสถานะพอร์ตจาก MetaTrader 5 มายัง **Trading Journal Platform** แบบอัตโนมัติ

> **คำรับรองความปลอดภัย (Read-Only):**
> EA ตัวนี้ทำงานแบบ **อ่านข้อมูลอย่างเดียว (Read-Only)** ไม่มีการส่งคำสั่งซื้อขาย (`OrderSend`), ไม่มีการรับ Signal และไม่เก็บรหัสผ่านโบรกเกอร์ใดๆ นอกจากนี้จะไม่มีการพิมพ์ค่า Integration Token ลงในแท็บ Experts/Journal

---

## 1. สร้างบัญชีและออก Integration Token จากหน้า Web App
1. เข้าสู่ระบบหน้า Web App (`http://localhost:5173`) แล้วไปที่เมนู **MT5 connections**
2. กดปุ่ม **Manage accounts → Add account** เลือกประเภทข้อมูลเป็น **MT5 Expert Advisor sync (`MT5_SYNC`)** และกรอก:
   * **MT5 server name** (เช่น `ICMarketsSC-Demo`) และ **MT5 login number** ให้ตรงกับพอร์ต MT5 จริงทุกตัวอักษร
   * **Account timezone (IANA)** (เช่น `Asia/Bangkok` หรือ `UTC`) สำหรับตัดรอบวันของกฎ Daily Loss
   * ไม่ต้องระบุ `Hedging` / `Netting` — ระบบจะรับค่า `ACCOUNT_MARGIN_MODE` จาก EA โดยอัตโนมัติ
3. กลับมาหน้า **MT5 connections** กดปุ่ม **Generate EA token** ที่พอร์ตนั้น กำหนดจำนวนวันดึงย้อนหลังครั้งแรก (`Initial import window`, ค่าเริ่มต้น `90` วัน)
4. คัดลอกค่า **`X-Integration-Token`** จากหน้าต่าง **Save your MT5 integration token** (Token แสดงเพียงครั้งเดียว หากลืมหรือหลุดสามารถกด **Rotate token** เพื่อออกค่าใหม่และยกเลิกค่าเดิมทันที)

---

## 2. ขั้นตอนสำคัญ: เปิดสิทธิ์ WebRequest URL Whitelist ใน MT5
MetaTrader 5 บล็อกการเชื่อมต่อ HTTP ออกภายนอกโดยค่าเริ่มต้น หากข้ามขั้นตอนนี้ EA จะขึ้น Error `4014`

1. เปิดโปรแกรม **MetaTrader 5**
2. ไปที่เมนู **Tools → Options** (หรือกด `Ctrl + O`)
3. เลือกแท็บ **Expert Advisors**
4. ติ๊กถูกที่:
   * **Allow algorithmic trading** (จำเป็นเพื่อให้ `OnTimer` ทำงาน แม้ EA จะไม่ได้ส่งออเดอร์)
   * **Allow WebRequest for listed URL**
5. เพิ่ม Base URL ของ Backend ที่ต้องการเชื่อมต่อ เช่น:
   * Local development: `http://127.0.0.1:8080`
   * Production (ต้องเป็น HTTPS เท่านั้น): `https://api.yourdomain.com`
6. กด **OK**

---

## 3. การติดตั้งและคอมไพล์ไฟล์ EA
1. ใน MT5 ไปที่เมนู **File → Open Data Folder**
2. คัดลอกไฟล์ `mt5/Experts/TradingJournalSync.mq5` จากโปรเจกต์ไปวางไว้ในโฟลเดอร์:
   `MQL5/Experts/TradingJournalSync.mq5`
3. เปิด **MetaEditor** (กด `F4` ใน MT5), เปิดไฟล์ `TradingJournalSync.mq5` แล้วกด **Compile (`F7`)** ให้ขึ้น `0 errors, 0 warnings`
4. กลับมาที่ MT5 หน้าต่าง **Navigator → Expert Advisors** คลิกขวาแล้วกด **Refresh**

---

## 4. การตั้งค่าพารามิเตอร์และรัน EA
ลาก `TradingJournalSync` ไปวางบนกราฟใดก็ได้ 1 กราฟ (แนะนำกราฟที่เปิดไว้ตลอด เช่น `EURUSD M15`) แล้วกรอกค่าในแท็บ **Inputs**:

| พารามิเตอร์ | ค่าแนะนำ | คำอธิบาย |
| :--- | :--- | :--- |
| `InpApiBaseUrl` | `http://127.0.0.1:8080` | URL ของ Backend (ต้องตรงกับที่ Whitelist ไว้ในข้อ 2) |
| `InpIntegrationToken` | *(Token จาก Web UI)* | Secret Token ประจำพอร์ต (ระบบจะไม่พิมพ์ค่านี้ใน log) |
| `InpSyncIntervalSec` | `30` | ความถี่ในการส่ง Heartbeat และดึง Deal ใหม่ (15–300 วินาที) |
| `InpOverlapSec` | `300` | ช่วงเวลาซ้อนทับย้อนหลัง (วินาที) เพื่อกันดีลตกหล่น ฝั่ง Backend จะคัดซ้ำอัตโนมัติ |
| `InpBatchSize` | `100` | จำนวนดีลสูงสุดต่อ 1 Batch (ห้ามเกิน 100) |
| `InpInitialImportDays` | `90` | จำนวนวันย้อนหลังสำหรับดึงประวัติครั้งแรกเมื่อยังไม่มีไฟล์ Checkpoint (จะรับค่าจาก server โดยอัตโนมัติถ้าตั้งไว้) |
| `InpCheckpointFile` | *(เว้นว่าง)* | ชื่อไฟล์ Checkpoint ใน `MQL5/Files/` (ถ้าเว้นว่างระบบจะแยกไฟล์ให้อัตโนมัติตาม Server + Login) |

ตรวจสอบปุ่ม **Algo Trading** บนแถบเครื่องมือด้านบนให้เป็นสีเขียว จากนั้นเปิดหน้า **MT5 connections** บนเว็บเพื่อยืนยันว่าสถานะเปลี่ยนจาก `PENDING` เป็น `CONNECTED` พร้อมแสดง `Hedging` / `Netting` และเวลา Heartbeat ล่าสุด

---

## 5. การกู้คืนหลังรีสตาร์ท (Checkpoint & Backoff)
* `OnInit()` ทำงานแบบ Non-blocking โดยตั้ง Timer แรกที่ 1 วินาทีเพื่อให้ UI ของ MT5 ไม่ค้างตอนโหลดกราฟ และตรวจ `!IsStopped()` ตลอดลูปส่งข้อมูล
* ทุกครั้งที่ส่ง Batch สำเร็จ EA จะบันทึก `(server, login, lastSyncedTimeMsc, lastSyncedTicket)` ลงใน `MQL5/Files/tj_sync_checkpoint_<server>_<login>.txt` (แยกตามพอร์ตและตรวจสอบความตรงกันอัตโนมัติ)
* เมื่อปิดและเปิด MT5 ใหม่ EA จะอ่าน Checkpoint เดิม (หรือกู้จาก cursor ล่าสุดบนเซิร์ฟเวอร์ผ่าน `/heartbeat` หากไฟล์หาย) และดึงย้อนหลังเผื่อ `InpOverlapSec` วินาที ดีลที่ซ้ำจะถูกตัดออกฝั่ง Backend แบบ Idempotent
* หากเครือข่ายหรือเซิร์ฟเวอร์ขัดข้อง EA จะหน่วงเวลาแบบ Exponential Backoff (สูงสุด 10 นาที) และกู้คืนอัตโนมัติเมื่อเชื่อมต่อกลับมาได้

---

## 6. การทดสอบโดยไม่ต้องเปิด MT5 (Offline Fixtures)
สามารถจำลองการส่ง Heartbeat, Deal Batches (ฝากเงิน, เทรดปกติ, Partial Close, ขาดทุน, ถอนเงิน) และทดสอบ Idempotency Replay ได้ทันทีด้วยสคริปต์:

```bash
chmod +x fixtures/mt5/seed_phase3.sh
./fixtures/mt5/seed_phase3.sh http://localhost:8080
```

---

## 7. การแก้ไขปัญหาเบื้องต้น (Troubleshooting)
* **Error `4014` (`WebRequest blocked`):** ยังไม่ได้เพิ่ม URL ใน `Tools → Options → Expert Advisors → Allow WebRequest for listed URL`
* **HTTP `401 Unauthorized`:** Token ไม่ถูกต้อง, ถูก Revoke/Rotate แล้ว หรือบัญชีผู้ใช้/พอร์ตถูกปิดใช้งาน (`DISABLED` / `ARCHIVED`)
* **HTTP `403 Forbidden`:** ค่า `ACCOUNT_SERVER` หรือ `ACCOUNT_LOGIN` ของพอร์ต MT5 ที่รัน EA ไม่ตรงกับที่ผูกไว้ในหน้าเว็บ (ป้องกันการส่งข้อมูลผิดพอร์ต)
* **HTTP `409 Conflict` (`ACCOUNT_MODE_CONFLICT`):** พอร์ตส่งค่า `ACCOUNT_MARGIN_MODE` (`HEDGING` / `NETTING`) เปลี่ยนไปจากเดิมหลังจากที่มีดีลเทรดถูกบันทึกไปแล้ว — ตรวจสอบว่าวาง EA ถูกพอร์ตหรือไม่
* **แจ้งเตือน `PARTIAL_BATCH_REJECTION` บนหน้า MT5 connections:** มีบางดีลใน Batch ไม่ผ่านเงื่อนไข validation (เช่น trading deal ที่ไม่มี `position_id` หรือ `volume <= 0`) ขณะที่ดีลปกติยังถูกบันทึกเรียบร้อย สามารถตรวจข้อความรายละเอียดได้จากแถบเตือนบนหน้า **MT5 connections**
