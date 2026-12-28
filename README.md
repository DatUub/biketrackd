> [!IMPORTANT]
> **Fork Notice & Upstream Credit**
>
> **Oyolami BikeTrackd** is a fork of **[BikeTrackd](https://github.com/higorslva/biketrackd)** by **Higor Silva**, licensed under the **MIT License**.
> All upstream copyright notices are preserved verbatim in [LICENSE](LICENSE), and third-party attributions live in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
>
> **Changes in this fork:**
> - Distinct Android package ID (`com.oyolami.biketrackd`) and app name (`Oyolami BikeTrackd`) so it installs cleanly alongside upstream BikeTrackd
> - Native Android BLE **CYCLAMI C1 (`C1-A`, `V5.02`) / CSC (`0x1816` / `0x2A5B`)** sensor support (unfiltered `LOW_LATENCY` scan to work around `MeiLanKeJi` non-SIG manufacturer data, `TRANSPORT_LE` connection, sequential GATT reads, no pairing required)
> - **Phone GPS Speed → Wheel RPM** calculation from configurable tire circumference
> - **Front/Rear bike drivetrain configuration**, live estimated gear (`Wheel RPM ÷ Crank RPM`), coasting immunity, time-in-gear bars, and **When the Bike Swapped** shift timeline
> - Built-in **Replay C1 Data** (10 real captured `CYCLAMI-SPD` packets) and **Simulate Geared Ride** demos
> - GitHub Actions workflow to run unit tests and build downloadable debug APKs automatically
> - Updated in-app **About** screen crediting both upstream BikeTrackd and this fork

> [!IMPORTANT]
> Support an open Android ecosystem: [keepandroidopen.org](https://keepandroidopen.org/) ·
> [Change.org — Stop Google from limiting APK file usage](https://www.change.org/p/stop-google-from-limiting-apk-file-usage)

# Oyolami BikeTrackd *(fork of BikeTrackd)*

**Upstream English README** · [Upstream Português (Brasil)](README.pt-BR.md)

A cycling speedometer, GPS tracker, and **CYCLAMI C1 BLE cadence/speed + gear shift tracker** for Android. Built on BikeTrackd with Jetpack Compose + Material 3, MapLibre GL maps, Room, and native Android BLE (`BluetoothLeScanner` + `BluetoothGatt`).

## What's New: Sensors & Gears

Open **SENSORS** in the sidebar to access:
- **Gear & Wheel RPM tab:**
  - Live **Wheel RPM** calculated from GPS speed + tire circumference (or directly from a C1 in Speed mode)
  - Live **Estimated Gear** (`front × rear`, position, ratio, meters of development, gear inches)
  - **Swap Overview** (total swaps, upshifts, downshifts, front/rear counts, most-used gear)
  - **Time in Gear** breakdown bars
  - **When the Bike Swapped** timestamped shift timeline (ride time, distance, speed, cadence, derailleur type)
  - Drivetrain presets (`2×11 Compact`, `2×11 52/36`, `1×11 40/11-42`, `3×8`, `3×7`, `Single Speed`) plus custom front/rear teeth input, saved per bike
  - **Simulate Geared Ride (Demo)** button
- **Sensor tab:**
  - Unfiltered `SCAN_MODE_LOW_LATENCY` / `MATCH_MODE_AGGRESSIVE` BLE scanner (explains why BLE-only `Flags 0x06` sensors don't show up in Android Settings → Bluetooth)
  - Sequential GATT reader for Device Info (`0x180A`), Battery (`0x2A19`), CSC Feature (`0x2A5C`), Sensor Location (`0x2A5D`), and live `0x2A5B` notifications
  - **Show all nearby BLE devices** toggle, **Replay C1 Data** demo, wheel circumference presets/custom `mm`, and live hex diagnostics log

## Highlights (from upstream BikeTrackd)

- **Speedometer & dashboard** — real-time speed, two layouts (Standard and Instruments), battery, slope, altitude, time, distance, and burn-in protection
- **GPS map & navigation** — MapLibre GL with trail, follow mode, rotation, offline maps, and A→B routing via GraphHopper
- **Sessions & statistics** — recording with elevation and moving time, fullscreen session detail with map, GPX import/export, records, and monthly charts
- **Bikes & maintenance** — bikes, parts, wear tracking, and maintenance alerts
- **Apps launcher** — open device apps with a configurable icon grid
- **Device controls & headunit mode** — brightness, volume, location, DND, battery, kiosk hardening, home-app role, and kiosk mode
- **And more** — weather, units, orientation, themes, font size, Portuguese/English, sidebar toggle, and JSON backup

## Build

Via **GitHub Actions** (recommended): check the **Actions** tab on `DatUub/biketrackd` to download the compiled `app-fdroid-debug.apk` artifact automatically.

Locally (requires JDK 17 + Android SDK 34 + Build Tools 36.0.0):

```bash
./gradlew testFdroidDebugUnitTest assembleFdroidDebug
```

## Upstream Documentation

Upstream documentation lives in the [BikeTrackd Wiki](https://github.com/higorslva/biketrackd/wiki).

## Attribution

This app uses OpenStreetMap data, licensed under the [Open Database License (ODbL)](https://www.openstreetmap.org/copyright).

- **Upstream app** — [BikeTrackd](https://github.com/higorslva/biketrackd) © 2026 Higor Silva (MIT)
- **Font** — Manrope (SIL Open Font License 1.1, see `manrope/OFL.txt`)
- **Map data** — © OpenStreetMap contributors
- **Map tiles and style** — [OpenFreeMap](https://openfreemap.org/)
- **Routing** — [GraphHopper](https://graphhopper.com/)
- **City search** — [Nominatim](https://nominatim.org/), a service of the OpenStreetMap Foundation
- **Weather** — [Open-Meteo](https://open-meteo.com/)

The OpenStreetMap credit is displayed on every map and can be tapped to open the licence information.

## License

Source code is licensed under the **MIT License** — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
