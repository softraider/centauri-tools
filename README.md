# Centauri Tools
Android client for Klipper/Moonraker printers, tuned for the Centauri Carbon on COSMOS with CANVAS (AFC) and Spoolman.

- `./build.sh` – signed release APK in `app/build/outputs/apk/release/`
- `./build.sh testDebugUnitTest lintDebug` – tests against a fake printer; screenshots land in `app/build/shots`
- `python3 strings.py` – regenerates the English and Ukrainian texts
- `keystore/` – signing key. Keep a backup: without it, updates cannot be installed over the existing app.
- JDK, Gradle and Android SDK live in `/work/android-toolchain`
