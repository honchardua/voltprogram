// =====================================================================
//  VOLT-OS 0.3.1 — мини-сервер для M5StickC / StickC Plus / StickC Plus2
//  Работает и с разбитым экраном: всё управление — с телефона.
//
//  Библиотеки (Arduino IDE → Library Manager):
//    - M5Unified
//    - IRremoteESP8266
//  Partition Scheme: выбери вариант, где APP 3MB или больше (иначе "Sketch too big")
//  Плата: Boards Manager → "esp32" (Espressif) → выбрать M5StickCPlus / M5StickC / M5StickCPlus2
// =====================================================================
#include <M5Unified.h>
#include <WiFi.h>
#include <WebServer.h>
#include <LittleFS.h>
#include <IRremoteESP8266.h>
#include <IRsend.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLE2902.h>

const char* AP_SSID = "VOLT-OS";
const char* AP_PASS = "volt8pass";   // пароль Wi-Fi модуля (можешь поменять, минимум 8 символов)
const char* OS_VER  = "VOLT-OS 0.3.1";

WebServer server(80);
IRsend* ir = nullptr;
int  ledPin = -1;
bool ledActiveLow = true;
bool ledOn = false;
int  btnCount = 0;
String boardName = "ESP32";

// ---------- Помощник телефона (Bluetooth LE) ----------
#define SVC_UUID "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID  "6e400002-b5a3-f393-e0a9-e50e24dcca9e"   // телефон -> стик (команды)
#define TX_UUID  "6e400003-b5a3-f393-e0a9-e50e24dcca9e"   // стик -> телефон (ответы и события)
BLECharacteristic* bleTx = nullptr;
volatile bool bleConn = false;
volatile bool bleLost = false;
volatile bool blePending = false;
String bleCmd;
bool guardOn = false;     // охрана: тревога, если стик сдвинули
bool leashOn = false;     // поводок: пищать, если телефон пропал
int  steps = 0;           // шагомер

// ---------- SHA-256 (своя реализация, без внешних библиотек) ----------
static const uint32_t SHA_K[64] = {
  0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
  0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
  0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
  0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
  0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
  0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
  0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
  0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
#define SHA_ROR(x,n) (((x) >> (n)) | ((x) << (32 - (n))))

static void sha256Block(uint32_t* h, const uint8_t* p) {
  uint32_t w[64];
  for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[i*4] << 24 | (uint32_t)p[i*4+1] << 16 | (uint32_t)p[i*4+2] << 8 | p[i*4+3];
  for (int i = 16; i < 64; i++) {
    uint32_t s0 = SHA_ROR(w[i-15], 7) ^ SHA_ROR(w[i-15], 18) ^ (w[i-15] >> 3);
    uint32_t s1 = SHA_ROR(w[i-2], 17) ^ SHA_ROR(w[i-2], 19) ^ (w[i-2] >> 10);
    w[i] = w[i-16] + s0 + w[i-7] + s1;
  }
  uint32_t a=h[0],b=h[1],c=h[2],d=h[3],e=h[4],f=h[5],g=h[6],k=h[7];
  for (int i = 0; i < 64; i++) {
    uint32_t t1 = k + (SHA_ROR(e,6) ^ SHA_ROR(e,11) ^ SHA_ROR(e,25)) + ((e & f) ^ (~e & g)) + SHA_K[i] + w[i];
    uint32_t t2 = (SHA_ROR(a,2) ^ SHA_ROR(a,13) ^ SHA_ROR(a,22)) + ((a & b) ^ (a & c) ^ (b & c));
    k=g; g=f; f=e; e=d+t1; d=c; c=b; b=a; a=t1+t2;
  }
  h[0]+=a; h[1]+=b; h[2]+=c; h[3]+=d; h[4]+=e; h[5]+=f; h[6]+=g; h[7]+=k;
}

void sha256(const uint8_t* data, size_t len, uint8_t* out) {
  uint32_t h[8] = {0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19};
  size_t i = 0;
  for (; i + 64 <= len; i += 64) sha256Block(h, data + i);
  uint8_t last[128] = {0};
  size_t rest = len - i;
  memcpy(last, data + i, rest);
  last[rest] = 0x80;
  size_t blocks = (rest + 9 > 64) ? 2 : 1;
  uint64_t bits = (uint64_t)len * 8;
  for (int j = 0; j < 8; j++) last[blocks * 64 - 1 - j] = (uint8_t)(bits >> (j * 8));
  for (size_t j = 0; j < blocks; j++) sha256Block(h, last + j * 64);
  for (int j = 0; j < 8; j++) { out[j*4] = h[j] >> 24; out[j*4+1] = h[j] >> 16; out[j*4+2] = h[j] >> 8; out[j*4+3] = h[j]; }
}

// ---------- Учебный майнер (как в Bitcoin: proof-of-work на SHA-256) ----------
String prevHash = "0000000000000000";   // хеш прошлого блока — так блоки связаны в цепочку
int blocks = 0;                          // сколько блоков найдено = баланс VOLTcoin

String toHex(const uint8_t* h, int n) {
  String s; char b[3];
  for (int i = 0; i < n; i++) { sprintf(b, "%02x", h[i]); s += b; }
  return s;
}

int hexZeros(const uint8_t* h) {        // сколько нулей в начале хеша (в 16-ричном виде)
  int z = 0;
  for (int i = 0; i < 32; i++) {
    if (h[i] == 0) { z += 2; continue; }
    if ((h[i] >> 4) == 0) z++;
    break;
  }
  return z;
}

void saveWallet() {
  File f = LittleFS.open("/wallet.txt", "w");
  if (f) { f.print(String(blocks) + "\n" + prevHash); f.close(); }
}

void loadWallet() {
  File f = LittleFS.open("/wallet.txt", "r");
  if (!f) return;
  blocks = f.readStringUntil('\n').toInt();
  String p = f.readString(); p.trim();
  if (p.length()) prevHash = p;
  f.close();
}

String mine(int diff) {
  if (diff < 1) diff = 1;
  if (diff > 6) diff = 6;
  String base = "VOLT#" + String(blocks + 1) + "|" + prevHash + "|";
  uint8_t out[32];
  char buf[96];
  unsigned long t0 = millis();
  uint32_t nonce = 0;
  setLed(true);
  while (true) {
    int len = snprintf(buf, sizeof(buf), "%s%lu", base.c_str(), (unsigned long)nonce);
    sha256((const uint8_t*)buf, len, out);
    if (hexZeros(out) >= diff) break;
    nonce++;
    if ((nonce & 1023) == 0) {
      yield();
      if (millis() - t0 > 20000) {
        setLed(false);
        return "Не нашёл за 20 секунд (" + String(nonce) + " попыток). Попробуй сложность поменьше.";
      }
    }
  }
  setLed(false);
  float sec = (millis() - t0) / 1000.0;
  if (sec < 0.001) sec = 0.001;
  blocks++;
  prevHash = toHex(out, 8);
  saveWallet();
  beep(2500, 60); delay(80); beep(3000, 60);
  return "Блок #" + String(blocks) + " найден!\n"
         "Данные: " + base + String(nonce) + "\n"
         "Хеш:    " + toHex(out, 32) + "\n"
         "Попыток: " + String(nonce + 1) + "  за " + String(sec, 2) + " с\n"
         "Скорость: " + String((int)((nonce + 1) / sec)) + " хешей/с\n"
         "Награда: +1 VOLTcoin (учебная). Баланс: " + String(blocks);
}

// ---------- ИК-коды (свои телевизоры) ----------
struct IrKey { const char* brand; const char* key; uint32_t code; };
const IrKey IR_KEYS[] = {
  {"lg", "power", 0x20DF10EF}, {"lg", "vol+", 0x20DF40BF}, {"lg", "vol-", 0x20DFC03F},
  {"lg", "ch+", 0x20DF00FF},   {"lg", "ch-", 0x20DF807F},  {"lg", "mute", 0x20DF906F},
  {"samsung", "power", 0xE0E040BF}, {"samsung", "vol+", 0xE0E0E01F}, {"samsung", "vol-", 0xE0E0D02F},
  {"samsung", "ch+", 0xE0E048B7},   {"samsung", "ch-", 0xE0E008F7},  {"samsung", "mute", 0xE0E0F00F},
};

void setLed(bool on) {
  ledOn = on;
  if (ledPin < 0) return;
  pinMode(ledPin, OUTPUT);
  digitalWrite(ledPin, ledActiveLow ? !on : on);
}

void beep(int f, int ms) { M5.Speaker.tone(f, ms); }

bool sendIr(const String& brand, uint32_t code) {
  if (!ir) return false;
  if (brand == "samsung") ir->sendSAMSUNG(code, 32); else ir->sendNEC(code, 32);
  setLed(ledOn);  // на Plus2 ИК и светодиод на одном пине — вернуть состояние
  return true;
}

String path(String f) { return f.startsWith("/") ? f : "/" + f; }

void bleSend(const String& msg) {
  if (!bleConn || !bleTx) return;
  String m = msg + "\x1E";                 // символ 0x1E = конец сообщения
  for (unsigned int i = 0; i < m.length(); i += 20) {
    String part = m.substring(i, i + 20);
    bleTx->setValue((uint8_t*)part.c_str(), part.length());
    bleTx->notify();
    delay(4);
  }
}

void event(const String& e) { bleSend("EVT:" + e); }

void alarmBeep(int times) {
  for (int i = 0; i < times; i++) { beep(2800, 120); setLed(true); delay(180); setLed(false); delay(120); }
}

class SrvCb : public BLEServerCallbacks {
  void onConnect(BLEServer* s) override { bleConn = true; }
  void onDisconnect(BLEServer* s) override { bleConn = false; bleLost = true; BLEDevice::startAdvertising(); }
};

class RxCb : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    String v = String(c->getValue().c_str());
    v.trim();
    if (v.length()) { bleCmd = v; blePending = true; }   // выполняем в loop(), не здесь
  }
};

void startBle() {
  BLEDevice::init("VOLT-OS");
  BLEServer* srv = BLEDevice::createServer();
  srv->setCallbacks(new SrvCb());
  BLEService* svc = srv->createService(SVC_UUID);
  bleTx = svc->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  bleTx->addDescriptor(new BLE2902());
  BLECharacteristic* rx = svc->createCharacteristic(RX_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rx->setCallbacks(new RxCb());
  svc->start();
  BLEAdvertising* adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SVC_UUID);
  adv->setScanResponse(true);
  BLEDevice::startAdvertising();
}

String infoJson() {
  String s = "{";
  s += "\"os\":\"" + String(OS_VER) + "\",";
  s += "\"board\":\"" + boardName + "\",";
  s += "\"uptime\":" + String(millis() / 1000) + ",";
  s += "\"battery\":" + String(M5.Power.getBatteryLevel()) + ",";
  s += "\"mv\":" + String(M5.Power.getBatteryVoltage()) + ",";
  s += "\"heap\":" + String(ESP.getFreeHeap()) + ",";
  s += "\"clients\":" + String(WiFi.softAPgetStationNum()) + ",";
  s += "\"led\":" + String(ledOn ? "true" : "false") + ",";
  s += "\"btn\":" + String(btnCount) + ",";
  s += "\"coins\":" + String(blocks) + ",";
  s += "\"steps\":" + String(steps) + ",";
  s += "\"guard\":" + String(guardOn ? "true" : "false") + ",";
  s += "\"leash\":" + String(leashOn ? "true" : "false") + ",";
  s += "\"ble\":" + String(bleConn ? "true" : "false");
  s += "}";
  return s;
}

String imuJson() {
  float ax = 0, ay = 0, az = 0, gx = 0, gy = 0, gz = 0;
  M5.Imu.getAccel(&ax, &ay, &az);
  M5.Imu.getGyro(&gx, &gy, &gz);
  char b[160];
  snprintf(b, sizeof(b), "{\"ax\":%.2f,\"ay\":%.2f,\"az\":%.2f,\"gx\":%.1f,\"gy\":%.1f,\"gz\":%.1f}", ax, ay, az, gx, gy, gz);
  return String(b);
}

// ---------- Оболочка команд (сердце VOLT-OS) ----------
String runCmd(String line) {
  line.trim();
  int sp = line.indexOf(' ');
  String cmd = sp < 0 ? line : line.substring(0, sp);
  String arg = sp < 0 ? "" : line.substring(sp + 1);
  arg.trim();
  cmd.toLowerCase();

  if (cmd == "" || cmd == "help") {
    return "Команды VOLT-OS:\n"
           "  info              — состояние модуля\n"
           "  uptime            — сколько работает\n"
           "  led on|off|toggle — светодиод\n"
           "  beep [Гц] [мс]    — звук (если есть пищалка)\n"
           "  ir lg|samsung <кнопка>  — power vol+ vol- ch+ ch- mute\n"
           "  imu               — датчик движения\n"
           "  ls                — файлы\n"
           "  write <файл> <текст> — записать заметку\n"
           "  cat <файл>        — прочитать\n"
           "  rm <файл>         — удалить\n"
           "  mine [1-6]        — майнить блок (сложность = нули в хеше)\n"
           "  wallet            — баланс VOLTcoin\n"
           "  find              — найти стик (пищит)\n"
           "  guard on|off      — охрана от сдвига\n"
           "  leash on|off      — поводок с телефоном\n"
           "  steps [reset]     — шагомер\n"
           "  wifi              — сеть модуля\n"
           "  reboot            — перезагрузка";
  }
  if (cmd == "info") return infoJson();
  if (cmd == "uptime") { unsigned long s = millis() / 1000; return String(s / 3600) + " ч " + String(s / 60 % 60) + " мин " + String(s % 60) + " с"; }
  if (cmd == "led") {
    if (arg == "on") setLed(true); else if (arg == "off") setLed(false); else setLed(!ledOn);
    return ledOn ? "LED: горит" : "LED: выключен";
  }
  if (cmd == "beep") {
    int s2 = arg.indexOf(' ');
    int f = arg.length() ? arg.substring(0, s2 < 0 ? arg.length() : s2).toInt() : 1000;
    int ms = s2 < 0 ? 200 : arg.substring(s2 + 1).toInt();
    if (f < 50) f = 1000;
    if (ms <= 0 || ms > 3000) ms = 200;
    beep(f, ms);
    return "Бип " + String(f) + " Гц";
  }
  if (cmd == "ir") {
    int s2 = arg.indexOf(' ');
    if (s2 < 0) return "Пример: ir lg power";
    String brand = arg.substring(0, s2); brand.toLowerCase();
    String key = arg.substring(s2 + 1); key.toLowerCase(); key.trim();
    for (auto& k : IR_KEYS) {
      if (brand == k.brand && key == k.key) return sendIr(brand, k.code) ? "ИК отправлен: " + brand + " " + key : "ИК не найден";
    }
    return "Нет такой кнопки. Есть: power vol+ vol- ch+ ch- mute";
  }
  if (cmd == "imu") return imuJson();
  if (cmd == "find") { alarmBeep(6); return "Пищу! Я здесь"; }
  if (cmd == "guard") { guardOn = (arg == "on"); return guardOn ? "Охрана ВКЛ: не двигай стик" : "Охрана выключена"; }
  if (cmd == "leash") { leashOn = (arg == "on"); return leashOn ? "Поводок ВКЛ" : "Поводок выключен"; }
  if (cmd == "steps") { if (arg == "reset") steps = 0; return "Шаги: " + String(steps); }
  if (cmd == "mine") return mine(arg.length() ? arg.toInt() : 4);
  if (cmd == "wallet") return "Баланс: " + String(blocks) + " VOLTcoin\nПоследний хеш: " + prevHash;
  if (cmd == "ls") {
    String out;
    File root = LittleFS.open("/");
    File f = root.openNextFile();
    while (f) { out += String(f.name()) + "  " + String(f.size()) + " байт\n"; f = root.openNextFile(); }
    return out.length() ? out : "(пусто)";
  }
  if (cmd == "write") {
    int s2 = arg.indexOf(' ');
    if (s2 < 0) return "Пример: write заметка.txt привет";
    File f = LittleFS.open(path(arg.substring(0, s2)), "w");
    if (!f) return "Не получилось записать";
    f.print(arg.substring(s2 + 1)); f.close();
    return "Записано";
  }
  if (cmd == "cat") {
    File f = LittleFS.open(path(arg), "r");
    if (!f) return "Нет такого файла";
    String s = f.readString(); f.close();
    return s;
  }
  if (cmd == "rm") return LittleFS.remove(path(arg)) ? "Удалено" : "Нет такого файла";
  if (cmd == "wifi") return "Сеть: " + String(AP_SSID) + "\nIP: " + WiFi.softAPIP().toString() + "\nПодключено: " + String(WiFi.softAPgetStationNum());
  if (cmd == "reboot") { server.send(200, "text/plain; charset=utf-8", "Перезагрузка…"); delay(300); ESP.restart(); }
  return "Не знаю команду '" + cmd + "'. Напиши help";
}

// ---------- Веб-панель (открывается в любом браузере по 192.168.4.1) ----------
const char PANEL[] PROGMEM = R"HTML(<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>VOLT-OS</title>
<style>body{margin:0;background:#2747d6;color:#fff;font:16px monospace;padding:16px}
.c{background:#cdeedd;color:#0b2b22;border-radius:14px;padding:14px;margin:10px 0}
button{background:#ff6a4d;color:#fff;border:0;border-radius:10px;padding:12px 14px;margin:4px;font:bold 15px monospace}
input{width:100%;box-sizing:border-box;padding:10px;font:16px monospace;border-radius:8px;border:1px solid #0b2b22}
pre{white-space:pre-wrap;margin:0}</style></head><body>
<h2>VOLT-OS</h2><div class="c"><pre id="i">...</pre></div>
<div class="c"><button onclick="c('led toggle')">LED</button><button onclick="c('beep 1000 200')">Бип</button>
<button onclick="c('ir lg power')">LG вкл</button><button onclick="c('ir samsung power')">Samsung вкл</button></div>
<div class="c"><input id="t" placeholder="команда, например help" onkeydown="if(event.key=='Enter')c(this.value)">
<pre id="o"></pre></div>
<script>
async function c(x){let r=await fetch('/api/cmd?c='+encodeURIComponent(x));document.getElementById('o').textContent=await r.text()}
async function u(){try{let r=await fetch('/api/info');document.getElementById('i').textContent=JSON.stringify(await r.json(),null,1)}catch(e){}}
setInterval(u,2000);u();
</script></body></html>)HTML";

void cors() { server.sendHeader("Access-Control-Allow-Origin", "*"); }

void setup() {
  auto cfg = M5.config();
  cfg.fallback_board = m5::board_t::board_M5StickCPlus2;   // если плата не определилась — считаем, что это Plus2
  M5.begin(cfg);
  Serial.begin(115200);

  switch (M5.getBoard()) {
    case m5::board_t::board_M5StickCPlus2: boardName = "M5StickC Plus2"; ledPin = 19; ledActiveLow = false; ir = new IRsend(19); break;
    case m5::board_t::board_M5StickCPlus:  boardName = "M5StickC Plus";  ledPin = 10; ledActiveLow = true;  ir = new IRsend(9);  break;
    case m5::board_t::board_M5StickC:      boardName = "M5StickC";       ledPin = 10; ledActiveLow = true;  ir = new IRsend(9);  break;
    default: boardName = "M5StickC Plus2 (?)"; ledPin = 19; ledActiveLow = false; ir = new IRsend(19); break;
  }
  if (ir) ir->begin();
  setLed(false);

  M5.Display.setBrightness(0);  // экран разбит — выключаем подсветку, бережём батарею
  LittleFS.begin(true);
  loadWallet();

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);

  server.on("/", []() { server.send_P(200, "text/html; charset=utf-8", PANEL); });
  server.on("/api/info", []() { cors(); server.send(200, "application/json", infoJson()); });
  server.on("/api/imu",  []() { cors(); server.send(200, "application/json", imuJson()); });
  server.on("/api/cmd",  []() { cors(); server.send(200, "text/plain; charset=utf-8", runCmd(server.arg("c"))); });
  server.onNotFound([]() { server.send(404, "text/plain", "404"); });
  server.begin();
  startBle();

  beep(1500, 80); delay(120); beep(2000, 80);   // звук запуска
  for (int i = 0; i < 3; i++) { setLed(true); delay(80); setLed(false); delay(80); }
  Serial.println(String(OS_VER) + " запущена. Wi-Fi: " + AP_SSID + "  IP: " + WiFi.softAPIP().toString());
  Serial.println("Пиши команды сюда (help).");
}

String serialLine;

unsigned long lastImu = 0, lastStep = 0, lastMove = 0;
float pax = 0, pay = 0, paz = 0;
bool stepArmed = false;

void sensors() {
  unsigned long now = millis();
  if (now - lastImu < 20) return;               // 50 раз в секунду
  lastImu = now;
  float ax, ay, az;
  M5.Imu.getAccel(&ax, &ay, &az);
  float mag = sqrt(ax * ax + ay * ay + az * az);
  // шагомер: всплеск ускорения больше 1.25g, не чаще чем раз в 0.3 с
  if (!stepArmed && mag > 1.25 && now - lastStep > 300) { steps++; lastStep = now; stepArmed = true; }
  if (mag < 1.05) stepArmed = false;
  // охрана: резкое изменение положения
  float d = fabs(ax - pax) + fabs(ay - pay) + fabs(az - paz);
  if (guardOn && pax != 0 && d > 0.15 && now - lastMove > 4000) {
    lastMove = now;
    event("moved");
    alarmBeep(3);
  }
  pax = ax; pay = ay; paz = az;
}

void loop() {
  M5.update();
  server.handleClient();
  sensors();

  if (M5.BtnA.wasHold()) { event("findphone"); beep(1800, 300); }          // держать A — найти телефон
  else if (M5.BtnA.wasClicked()) { btnCount++; beep(1200, 60); event("btnA"); }  // нажать A — фонарик телефона
  if (M5.BtnB.wasClicked()) setLed(!ledOn);

  if (blePending) { blePending = false; String c = bleCmd; bleSend(runCmd(c)); }

  if (bleLost) { bleLost = false; if (leashOn) alarmBeep(5); }

  while (Serial.available()) {
    char ch = Serial.read();
    if (ch == '\n') { Serial.println(runCmd(serialLine)); serialLine = ""; }
    else if (ch != '\r') serialLine += ch;
  }
  delay(2);
}
