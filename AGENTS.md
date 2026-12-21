# OWC (CourseWatch) Project Context & Cloud Workflow

This file carries the core architecture, hardware targets, and user conventions so Antigravity Remote Agents (cloud sessions) can pick up work immediately with full context.

## Repository Structure
- `:shared`: Pure Kotlin core (`ScheduleModels.kt`, `ScheduleEngine.kt`, 5 parsers, BLE framing, 15 JUnit tests in `SharedTests.kt`).
- `:phone`: Native Kotlin Android companion app (`arm64-v8a` only, ~13.5 MB with offline ML Kit Chinese OCR, `minSdk 26`, `compileSdk/targetSdk 35`).
- `:watch`: Zero-dependency native Kotlin watch app (~67 KB, `minSdk/targetSdk 27`) built for **OPPO Watch 2 42mm eSIM (`OW20W2`, Android 8.1 / ColorOS Watch)**.
- `web/index.html`: Zero-dependency Web Bluetooth companion deployed to `https://yufenghub.github.io/CourseWatch/`.

## Target Devices & Critical Firmware Quirks
- **Phone**: Xiaomi 14 Pro (`shennong`, Android 16 / HyperOS 3).
  - Live Island (`PhoneAlarm.kt`) uses standard Android 16 Promoted Ongoing Live Updates (`POST_PROMOTED_NOTIFICATIONS`, `EXTRA_REQUEST_PROMOTED_ONGOING`, `setShortCriticalText(String)` via reflection, `Notification.ProgressStyle`).
  - Do NOT pass dynamic `Bitmap` to `setSmallIcon` (HyperOS falls back to app launcher icon); keep static `R.drawable.ic_notif_schedule`.
  - Collapsed island: icon on left, classroom location on right. Expanded cover: course name + time on left, plain transparent white classroom text on right (`setLargeIcon`), 2-segment progress bar, no action buttons.
- **Watch**: OPPO Watch 2 (`OW20W2`, Android 8.1).
  - ColorOS `ProcessController` force-stops background cached apps (`adj=900`) on screen-off, wiping all `AlarmManager` alarms. `ReminderWindowService` stays alive as a silent `IMPORTANCE_MIN` standby foreground service (`fg-service`, zero wake locks, zero polling) whenever a schedule is loaded.
  - `AlarmManager.setAlarmClock` registered while `!power.isInteractive` is downgraded to non-wakeup `type=1`; `MainActivity` and `ReminderWindowService` upgrade `pendingReschedule` once interactive.
  - Post-reboot recovery uses `EXTRA_BOOT_INIT` launching `MainActivity` briefly (~400ms) then `moveTaskToBack(true)`.

## Key UX Conventions
- **Consecutive identical classes**: `ScheduleEngine.mergeConsecutiveSameCourses` automatically merges same-day, same-week courses with identical name/room/teacher and gap `<= 30` min into one class for both watch and phone.
- **Phone Today & Week Grid**:
  - Today hero card shows the current class until `endEpochMs` (end of class).
  - Single-tap course card launches system native camera (`CoursePhotoProvider` + `ACTION_IMAGE_CAPTURE`, zero `CAMERA` permission); album import uses privacy-safe Photo Picker (`ACTION_PICK_IMAGES` / SAF `ACTION_OPEN_DOCUMENT`, zero storage permission).
  - Week Grid: single-tap = camera, double-tap = edit course, long-press drag = copy course, tap bottom-right thumbnail = photo gallery / zoom / document enhance / copy across weeks or courses.
  - Home screen widgets append `有备注` when a course occurrence has photos.
- **Watch UI**: Pure black `#000000` full-bleed OLED typography with no card boxes or pill backgrounds; bold `62sp` clock, adaptive `36/30/24sp` course name, bold `22sp` time, bold `24/19sp` location (no "课前提醒" badge, no countdown toggle).

## Cloud Build & Release (GitHub Actions)
- Workflow: `.github/workflows/build.yml` (`Build & Deploy OWC`).
- Signing keystore is stored in GitHub Actions Secrets (`OWC_KEYSTORE_BASE64`, `OWC_KEYSTORE_PASSWORD`, `OWC_KEY_ALIAS`, `OWC_KEY_PASSWORD`) matching the existing local certificate so cloud APKs overwrite existing installs cleanly without data loss.
- Push to `main`: runs `:shared:test`, builds signed Release APKs, uploads `owc-release-apks-*` artifact, and deploys `web/` to GitHub Pages.
- Push a `v*` tag (e.g. `git tag v2.1.1 && git push --tags`) or trigger `workflow_dispatch` with `release_tag`: automatically publishes a GitHub Release with both signed APKs attached.
