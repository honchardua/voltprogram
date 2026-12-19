# VOLT-OS — прошивка для M5Stick

M5Stick становится мини-сервером: создаёт свою Wi-Fi сеть **VOLT-OS** (пароль `volt8pass`)
и принимает команды от приложения VOLT-8. Разбитый экран не мешает — подсветка выключается.

## Как прошить (один раз)
1. Скачай **Arduino IDE 2** с arduino.cc/en/software и установи.
2. **File → Preferences → Additional boards manager URLs**, вставь:
   `https://espressif.github.io/arduino-esp32/package_esp32_index.json`
3. **Tools → Board → Boards Manager** → найди **esp32** (Espressif Systems) → Install.
4. **Tools → Manage Libraries** → установи **M5Unified** и **IRremoteESP8266**.
5. Открой файл `VOLT-OS/VOLT-OS.ino`.
6. **Tools → Board → esp32** → выбери свою модель: `M5StickCPlus`, `M5StickC` или `M5StickCPlus2`.
7. Подключи M5Stick кабелем USB-C, в **Tools → Port** выбери появившийся COM-порт.
8. Нажми **→ Upload**. Когда напишет «Done uploading», M5Stick пискнет и мигнёт светодиодом.

Если порт не появляется — поставь драйвер CH9102/CP210x (на сайте M5Stack, раздел USB driver).

## Как пользоваться
- Подключи телефон к Wi-Fi **VOLT-OS**, на вопрос «нет интернета — остаться?» ответь «Да».
- В приложении VOLT-8 открой **VOLT-OS модуль**.
- Или в любом браузере открой **192.168.4.1** — там веб-панель.
- Кнопка A на M5Stick — бип и счётчик, кнопка B — светодиод.
- Терминал также работает через **Tools → Serial Monitor** (115200) в Arduino IDE.

## Команды
`help`, `info`, `uptime`, `led on|off|toggle`, `beep 1000 200`, `ir lg power`,
`ir samsung vol+`, `imu`, `ls`, `write заметка.txt текст`, `cat заметка.txt`, `rm файл`, `wifi`, `reboot`

## Управление с ноутбука по USB
Открой `laptop/VOLT-OS-console.html` в **Chrome** или **Edge** → «Подключить» → выбери COM-порт M5Stick.
Wi-Fi не нужен. Закрой Serial Monitor в Arduino IDE, иначе порт будет занят.

## VOLT-OS 0.3 — помощник телефона (Bluetooth)
Перед Upload: **Tools → Partition Scheme** → вариант, где **APP 3MB** или больше
(например «Huge APP» или «8M with spiffs (3MB APP)»). Иначе будет ошибка «Sketch too big».
После смены схемы файлы и VOLTcoin на стике обнулятся — это нормально.

В приложении VOLT-8: **Помощник M5 → Подключить стик**. Wi-Fi на телефоне переключать не надо.
- A коротко — фонарик телефона; A держать — телефон звонит
- Охрана — тревога на телефоне, если стик сдвинули
- Поводок — пищат оба, если связь пропала
- ИК-пульт в приложении работает через стик, если в телефоне нет ИК
