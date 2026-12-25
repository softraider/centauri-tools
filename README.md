# Centauri Tools

Android app for 3D printers running **Klipper + Moonraker**, made first of all for the
**Elegoo Centauri Carbon with [OpenCentauri COSMOS](https://github.com/OpenCentauri/cosmos)**
firmware and the **CANVAS** multi-colour unit. Any other Moonraker printer works too.

[![Support on Ko-fi](https://img.shields.io/badge/Ko--fi-support%20the%20project-FF5E5B?logo=ko-fi&logoColor=white)](https://ko-fi.com/softraider)

[Українська версія нижче](#українською)

<p>
<img src="docs/1_dashboard.png" width="200"> <img src="docs/2_control.png" width="200">
<img src="docs/3_files.png" width="200"> <img src="docs/4_filament.png" width="200">
</p>

## Download

Get the APK from [Releases](../../releases/latest), open it on the phone and allow the install
(Android 8 or newer). Enter the address you use to open Mainsail or Fluidd, e.g. `192.168.1.50`.
The phone has to be on the same network as the printer (or reach it over a VPN).

## Features

- **Printer**: live camera (MJPEG, full screen with zoom), progress, layer, time left and finish time,
  15-minute temperature chart, pause / resume / cancel, skip a single object,
  speed, flow and Z offset while printing, fans and lights
- **Control**: jog X/Y/Z, homing, preheat presets, extrude / retract, macros with favourites, G-code console,
  emergency stop
- **Files**: thumbnails, folders, search, upload G-code from the phone, start a print
- **Filament**: CANVAS / AFC lanes (load, remove, assign a spool) and [Spoolman](https://github.com/Donkie/Spoolman)
  spools with remaining weight
- **Orca** (optional): plates of the project open in OrcaSlicer with a picture, time and grams; pick the filament
  and the CANVAS lane, slice, print. Needs the [OrcaSlicer MCP build](https://github.com/MaxEllis/OrcaSlicer/releases)
  with Remote API on; enter its address and token in the printer settings
- **History** with totals
- **Notifications** in the background: print finished, paused, error, CANVAS (AFC) error, Klipper stopped,
  connection lost
- **Updates** itself from GitHub releases, never during a print
- Several printers, dark and light theme, **Ukrainian and English**

### Safety checks for the Centauri Carbon

- Refuses to start G-code sliced for the stock Elegoo firmware (`M729` / `M8213`), which makes COSMOS
  do an emergency stop.
- Warns when a tool the file needs has no filament in the CANVAS.
- Printing, homing all axes and changing filament in the nozzle ask you to confirm the plate is empty.
- Every command that cannot be undone asks first.

<p>
<img src="docs/1b_chart.png" width="200"> <img src="docs/3d_sheet_look.png" width="200">
<img src="docs/5_history.png" width="200"> <img src="docs/7_en.png" width="200">
</p>

## Building

JDK 21 and the Android SDK (platform 37.2, build-tools 37.0.0) are needed; `build.sh` expects them in
`/work/android-toolchain`, change the paths there for your machine.

```
./build.sh                          # signed release APK (needs keystore/), else unsigned
./build.sh testDebugUnitTest        # tests against a fake Moonraker, screenshots in app/build/shots
python3 strings.py                  # regenerates the English and Ukrainian texts
```

Kotlin, Jetpack Compose, OkHttp. No analytics, no ads, nothing leaves your network
except requests to your own printer, Spoolman and OrcaSlicer, and the check for new
versions on GitHub (can be turned off in the settings).

## Українською

Застосунок для Android для 3D-принтерів на **Klipper + Moonraker**, зроблений насамперед для
**Elegoo Centauri Carbon із прошивкою OpenCentauri COSMOS** і блока **CANVAS**.

**Встановлення:** завантажте APK зі сторінки [Releases](../../releases/latest), відкрийте його на телефоні
й дозвольте встановлення (Android 8 або новіший). Вкажіть адресу, за якою відкривається Mainsail,
наприклад `192.168.1.50`. Телефон має бути в тій самій мережі, що й принтер (або під’єднаний через VPN).

**Що вміє:** камера, хід друку й час завершення, графік температур, пауза і скасування, пропуск
окремого об’єкта, швидкість і потік, рух осей, макроси й консоль, файли з мініатюрами та завантаженням
з телефону, слоти CANVAS і котушки Spoolman, історія друку, сповіщення у фоні.
Не дає запустити файл, нарізаний для заводської прошивки Elegoo, і перед друком просить підтвердити,
що пластина порожня.

## Support / Підтримка

If the app is useful to you, you can buy me a coffee on [Ko-fi](https://ko-fi.com/softraider). Thank you!

Якщо застосунок вам знадобився, можна підтримати проєкт на [Ko-fi](https://ko-fi.com/softraider). Дякую!

## License

[MIT](LICENSE)
