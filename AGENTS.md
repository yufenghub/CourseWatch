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
- **Phone UI (v2.2.0 Native Clean Architecture)**:
  - Pure native HyperOS / iOS Calendar visual tokens (`#F5F6F8` light / `#000000` OLED dark, `#FFFFFF` / `#14171E` surfaces with 1px hairline borders, single accent `#1677FF`/`#3B82F6`, solid pastel-blended course tiles, zero fake glass/gradients/pill soup).
  - Flush 3-tab bottom bar: **课表** (default home, remembers viewed week, remembers scroll position, auto-scrolls to current time band), **今日** (unified deduplicated chronological timeline with dimmed finished classes + highlighted current/next class + tomorrow preview), **更多** (clean 5-group system-settings layout).
  - Week Grid: lunch/dinner break bands (`gap >= 60m`), 0-delay single tap opens **Course Quick Sheet** (full course details + live week photo strip + 1-tap `拍照`/`相册`/`编辑`, with optional `quickCameraTap` toggle in `⋯` menu), 2-tap anti-misclick empty slot (pre-fills 2 periods), smooth `translationX/Y` drag-to-copy and swipe-week, compact 5-column week picker grid.
  - Camera uses `CoursePhotoProvider` + `ACTION_IMAGE_CAPTURE` (zero `CAMERA` permission); album import uses privacy-safe Photo Picker (`ACTION_PICK_IMAGES` / SAF `ACTION_OPEN_DOCUMENT`, zero storage permission); full-screen photo viewer supports swipe navigation, pinch-zoom, document enhance with in-session undo, and 1-layer cross-week/course copy.
  - Home screen widgets append `有备注` when a course occurrence has photos.
- **Watch UI**: Pure black `#000000` full-bleed OLED typography with no card boxes or pill backgrounds; bold `62sp` clock, adaptive `36/30/24sp` course name, bold `22sp` time, bold `24/19sp` location (no "课前提醒" badge, no countdown toggle).

## Cloud Build, Local ADB Debug & Release (GitHub Actions)
- Preferred workflow: edit & debug locally (ADB logcat/install), build strictly in the cloud via GitHub Actions.
- Helper script: `scripts/cloud-install.ps1` (watches latest cloud run, downloads signed APKs from `owc-release-apks-*`, and runs `adb install -r`).
- Workflow: `.github/workflows/build.yml` (`Build & Deploy OWC`).
- Signing keystore is stored in GitHub Actions Secrets (`OWC_KEYSTORE_BASE64`, `OWC_KEYSTORE_PASSWORD`, `OWC_KEY_ALIAS`, `OWC_KEY_PASSWORD`) matching the existing local certificate so cloud APKs overwrite existing installs cleanly without data loss.
- Push to `main`: runs `:shared:test`, builds signed Release APKs, uploads `owc-release-apks-*` artifact, and deploys `web/` to GitHub Pages.
- Push a `v*` tag (e.g. `git tag v2.1.1 && git push --tags`) or trigger `workflow_dispatch` with `release_tag`: automatically publishes a GitHub Release with both signed APKs attached.
