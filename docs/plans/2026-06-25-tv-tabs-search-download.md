# TV Tabs Search Download Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Add focus-activated category tabs, recent search keyword tags, and a first-pass offline download flow that can play completed local files.

**Architecture:** Keep the existing Activity-based Android structure. Use `SharedPreferences` for recent searches and download records, app-private external files for downloaded `.ts` videos, and the existing `PlayerActivity` for online and local playback.

**Tech Stack:** Kotlin, Android Views, RecyclerView, Coroutines, OkHttp, Media3.

---

### Task 1: Focus-Activated Category Tabs

**Files:**
- Modify: `app/src/main/java/com/kvms/tv/ui/browse/MainActivity.kt`

**Steps:**
1. Add a helper that selects a category only when it differs from the current one.
2. Call that helper from both focus and click events for the category buttons.
3. Keep existing selected styling via `updateTabs()`.

**Verification:** Run `./gradlew :app:assembleDebug :app:assembleRelease`.

### Task 2: Recent Search Tags

**Files:**
- Create: `app/src/main/java/com/kvms/tv/search/SearchHistoryStore.kt`
- Modify: `app/src/main/java/com/kvms/tv/ui/search/SearchActivity.kt`
- Modify: `app/src/main/res/layout/activity_search.xml`

**Steps:**
1. Store up to 10 unique keywords in recent-first order.
2. Render each keyword as a focusable button below the search input.
3. Selecting a tag fills the input and searches immediately.
4. Persist the last successful/explicit keyword.

**Verification:** Compile both APK variants.

### Task 3: Download Data and Worker

**Files:**
- Create: `app/src/main/java/com/kvms/tv/download/DownloadItem.kt`
- Create: `app/src/main/java/com/kvms/tv/download/DownloadStore.kt`
- Create: `app/src/main/java/com/kvms/tv/download/VideoDownloadManager.kt`

**Steps:**
1. Save download metadata in `SharedPreferences`.
2. Download the first quality m3u8 returned by `ApiClient.play`.
3. Resolve relative segment URLs, strip the PNG header, and append TS payloads into one `.ts` file.
4. Track queued/downloading/completed/failed states and progress.

**Verification:** Compile both APK variants.

### Task 4: Download Page and Entrypoints

**Files:**
- Create: `app/src/main/java/com/kvms/tv/ui/download/DownloadActivity.kt`
- Create: `app/src/main/java/com/kvms/tv/ui/download/DownloadAdapter.kt`
- Create: `app/src/main/res/layout/activity_download.xml`
- Create: `app/src/main/res/layout/item_download.xml`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/java/com/kvms/tv/ui/browse/MainActivity.kt`
- Modify: `app/src/main/res/layout/activity_detail.xml`
- Modify: `app/src/main/java/com/kvms/tv/ui/detail/DetailActivity.kt`

**Steps:**
1. Add a downloads entry button on the home page.
2. Add a download button near play on the detail page.
3. Queue the history episode or first episode from detail.
4. Show downloads in a TV-friendly list with status and progress.
5. Completed items open in `PlayerActivity`.

**Verification:** Compile both APK variants.

### Task 5: Local Playback Support

**Files:**
- Modify: `app/src/main/java/com/kvms/tv/ui/player/PlayerActivity.kt`

**Steps:**
1. Accept a `localVideoPath` intent extra.
2. For local files, create a regular `MediaItem` from file URI and skip online episode loading.
3. Keep playback speed and controller behavior unchanged.

**Verification:** Compile both APK variants.
