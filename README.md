# LINE 數獨自動解題 App（Android / Kotlin）

這是一個免 Root 的 Android 自動解題專案，透過 **MediaProjection 螢幕擷取**、**純 Kotlin 棋盤格線偵測**、**ML Kit 數字辨識**、**Bitmask + MRV 數獨求解引擎** 與 **AccessibilityService 模擬點擊**，在手機端直接完成 9×9 數獨關卡。

## 專案架構

- `SudokuSolver.kt`：位元遮罩（Bitmask）搭配最少候選數優先（MRV）回溯求解器，內建盤面合法性檢查與防呆機制。
- `BoardDetector.kt`：純 Kotlin `Bitmap` 投影分析，自動定位 9×9 棋盤位置、81 格中心座標與下方 1–9 數字鍵盤座標，無需額外設定 OpenCV NDK。
- `DigitRecognizer.kt`：自動過濾空白格與細小筆記雜訊，將有效數字格加白邊放大後交由 Google ML Kit 辨識。
- `ScreenCaptureManager.kt`：透過 `MediaProjection` + `ImageReader` 按需擷取單幀畫面。
- `SudokuAccessibilityService.kt`：透過 `dispatchGesture()` 模擬真實點擊，內建隨機座標微偏移（±5px）與點擊間隔控制。
- `OverlayControlService.kt`：Foreground Service 懸浮控制條，支援拖曳、一鍵開始解題、狀態即時顯示與緊急中止。

## 編譯與安裝步驟

1. 使用 **Android Studio（Giraffe / Hedgehog / Jellyfish 或更新版本）** 開啟本資料夾。
2. 等待 Gradle Sync 自動下載 AndroidX 與 ML Kit 套件（需連網）。
3. 連接 Android 手機（Android 10 / API 29 以上）並開啟 USB 偵錯，點擊 **Run**，或從選單選擇 **Build → Build Bundle(s) / APK(s) → Build APK(s)** 產生安裝檔。

## 手機端使用方式

1. 開啟 App，依序授權：
   - **懸浮視窗權限**（顯示在其他應用程式上層）
   - **無障礙服務權限**（開啟「LINE 數獨自動解題」）
   - **螢幕擷取權限**（點擊「啟動懸浮控制器」時允許開始錄製／投放畫面）
2. 切換到 **LINE 數獨** 並進入任一關卡。
3. 確認遊戲處於「一般填答模式」（非筆記模式），點擊懸浮條上的 **▶ 開始**。
4. App 會自動截圖、辨識、求解並依序點擊填完所有空格；過程中隨時可按 **■ 停止** 中斷。

## 常見調整與注意事項

- 若不同手機解析度導致下方 1–9 數字鍵盤位置略有偏差，可在 `BoardDetector.kt` 的 `estimateKeypadCenters()` 調整 `keypadYRatio`。
- 若遊戲動畫較慢導致漏點，可在 App 主畫面調高「點擊間隔（ms）」。
- 自動點擊工具可能違反部分線上遊戲之服務條款，請僅作個人技術研究與離線測試用途。

## 免電腦編譯方式（手機＋GitHub Actions）

專案已內建 `.github/workflows/build-apk.yml`，可直接免費在雲端產生 APK：

1. 用手機瀏覽器登入 GitHub，點右上角 **+** → **New repository** 建立新儲存庫（勾選 *Add a README file* 或直接建立皆可）。
2. 將本壓縮檔解壓縮後的**所有檔案與資料夾**（包含 `.github/workflows/build-apk.yml`、`app/`、`build.gradle.kts` 等）上傳到該儲存庫根目錄並 Commit。
3. 切換到儲存庫上方的 **Actions** 分頁，等待 `Build Android Debug APK` 跑完（約 2–3 分鐘；若未自動觸發可點 **Run workflow**）。
4. 點進該次成功的執行紀錄，滑到最下方 **Artifacts** 區塊，下載 `LineSudokuAutoSolver-debug-apk` 並解壓縮即可取得 `app-debug.apk` 直接安裝。
