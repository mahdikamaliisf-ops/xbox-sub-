<div align="center">

# 🎮 XboxSub — Real-Time Gaming Subtitle, OCR & Android TV Translator

**مترجم زنده، هوشمند و چندمنظوره بازی‌های کنسولی و ابری (Xbox / PS5 / PC)**  
با موتور OCR نسل ۳ (زیرنویس‌های سفید بدون حاشیه و صحنه‌های شلوغ)، همگام‌سازی تطبیقی زیرنویس‌های فارسی‌ساز، گوینده عصبی آفلاین فارسی و اپلیکیشن اختصاصی **Android TV Overlay**

[![Download Latest APK](https://img.shields.io/badge/⬇️_دانلود_آخرین_نسخه_APK-v3.4.0-00C853?style=for-the-badge&logo=android&logoColor=white)](../../releases/latest)
[![Google Play Mobile](https://img.shields.io/badge/Google_Play-نسخه_موبایل-01875F?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.aistudio.xboxsub.tgvq)
[![Google Play TV](https://img.shields.io/badge/Google_Play-نسخه_اندروید_تی‌وی-01875F?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.aistudio.xboxsub.tv)
[![All Releases](https://img.shields.io/badge/📦_همه_نسخه‌ها_و_تغییرات-v1.0.0_→_v3.4.0-FF6F00?style=for-the-badge&logo=github&logoColor=white)](../../releases)

![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Android TV](https://img.shields.io/badge/Android%20TV-HDMI%20Overlay%20v2.6.0-00D26A?style=for-the-badge&logo=android&logoColor=white)
![Developer](https://img.shields.io/badge/Developer-Mahdi%20Kamali-00E5FF?style=for-the-badge)

[دانلود آخرین نسخه](../../releases/latest) •
[معرفی امکانات](#-امکانات-کلیدی) •
[نسخه‌ها و انتشارها](#-نسخهها-و-انتشارها-github-releases) •
[معماری پروژه](#%EF%B8%8F-معماری-دوماژوله-موبایل--تلویزیون) •
[کتابخانه ۸ بازی](#-کتابخانه-۸-بازی-و-فروشگاه-زیرنویس) •
[ساخت و اجرا](#-نحوه-ساخت-و-نصب-build)

</div>

---

## ✨ معرفی امکانات کلیدی

**XboxSub** یک راه‌حل کامل و بومی اندروید (شامل **اپ موبایل** + **اپ اندروید تی‌وی**) برای فارسی‌سازی و ترجمه آنی بازی‌ها روی کنسول (Xbox / PlayStation)، کلاود گیمینگ و موبایل است؛ طوری طراحی شده که بدون نیاز به کپی‌خور کردن کنسول، تجربه‌ای نزدیک به زیرنویس بومی و یکپارچه ارائه دهد.

### ۱. 🎯 موتور OCR نسل ۳ (بهینه‌سازی‌شده برای بازی‌ها)
- **تشخیص زیرنویس‌های سفید بدون حاشیه (`buildWhiteSubtitleEnhancedBitmap`):** ایزوله‌سازی خودکار متن سفید روی آسمان روشن، برف یا انفجار با بزرگ‌نمایی تطبیقی.
- **حذف‌کننده پس‌زمینه شلوغ (`buildBusySceneStrokeBitmap`):** استفاده از **Integral Image (Summed-Area Table)** دو‌بعدی + تشخیص سایه‌حاشیه (Dark-Halo) و فیلتر خطی برای جدا کردن حروف روی بافت‌های شلوغ (چمن، آجر، رابط کاربری GTA/RDR2).
- **پردازش کم‌مصرف (Zero-GC):** استفاده از بافرهای `ThreadLocal` و اثرانگشت پیکسلی متراکم برای جلوگیری از لگ گوشی حین استریم یا ریموت‌پلی.
- **پشتیبانی از انتخاب‌های چندخطی دیالوگ (Dialogue Choices):** حفظ ساختار خط‌به‌خط گزینه‌های عددی و حرفی (`1. ... / 2. ...`).

### ۲. ⏱️ موتور همگام‌سازی تطبیقی و مخزن زیرنویس (SyncEngine v2)
- **پشتیبانی همه‌فرمتی کنسولی:** `ZIP`, `RAR`, `OXT` (جداول متنی GTA V), `SRT`, `ASS/SSA`, `VTT`, `JSON`, `CSV`, `XML`, `PO`, `TXT`.
- **جستجوی `O(log N)` و باینری تایم‌لاین:** پیدا کردن آنی دیالوگ‌های زمان‌بندی‌شده حتی در بسته‌های چندده‌هزار خطی بدون افت فریم.
- **قفل تطبیقی چندنقطه‌ای (Multi-Anchor Drift Lock):** تنظیم خودکار اختلاف ساعت بر اساس میانه چند دیالوگ متوالی + ریست هوشمند هنگام رد کردن کات‌سین (Skip) و توقف خودکار هنگام Pause بازی.
- **تطبیق مقاوم در برابر خطای OCR:** تبدیل خطاهای رایج حروف (`rn↔m`, `vv↔w`, `0↔o`, `1↔l`) + امتیازدهی n-gram Trigram و بایاس زمانی ±۴۵ ثانیه.
- **پوشه ایزوله برای هر بازی:** هر بسته بازی در پوشه جداگانه `filesDir/game_subtitle_packs/<packId>/` ذخیره و با پروفایل اختصاصی کادرها متصل می‌شود (سوییچ بین بازی‌ها بدون تداخل).

### ۳. 🎮 کتابخانه ۸ بازی، فروشگاه آنلاین و ویژگی‌های الهام‌گرفته از GlossaSub
- **۸ پروفایل و بسته شروع سریع آماده تست داخل برنامه:**
  - **سری Tomb Raider:** `Tomb Raider (2013)` • `Rise of the Tomb Raider` • `Shadow of the Tomb Raider` (دیالوگ‌ها، دست‌نوشته‌ها، کتیبه‌ها و مأموریت‌های جانبی)
  - **سری Red Dead:** `Red Dead Redemption 2` (دیالوگ‌های آرتور و دارودسته، مأموریت‌های جانبی، نامه‌ها، دفترچه خاطرات، Dead Eye و منوها)
  - **سری GTA:** `GTA IV` • `GTA V` (دیالوگ‌ها، راهنمای نقشه، گوشی موبایل و منوهای بازی)
  - **سری Resident Evil:** `Resident Evil 7: Biohazard` • `Resident Evil Village (8)` (دیالوگ‌ها، پرونده‌ها، یادداشت‌ها، معماها و انتخاب‌های داستانی)
- **فروشگاه آنلاین و دانلود مستقیم (`GamePackStoreRepository`):** پشتیبانی از کاتالوگ `JSON` آنلاین (مثل GitHub Raw) و لینک مستقیم فایل‌های کامل `.zip` / `.rar` / `.oxt`.
- **حافظه خودیادگیر (`Auto-Learn`):** هر جمله‌ای که در حالت زنده ترجمه شود به‌صورت خودکار در فایل `auto_learned/learned_cues.json` همان بازی ذخیره شده و دفعه‌های بعدی در **۰ میلی‌ثانیه به‌صورت آفلاین** نمایش داده می‌شود.
- **رنگ‌بندی هوشمند گوینده‌ها (`SpeakerColorFormatter`):** نمایش متمایز نام شخصیت‌ها (مثلاً **آرتور:** طلایی، **لارا:** آبی فیروزه‌ای، **مایکل:** آبی آسمانی، **ترور:** نارنجی) هم روی گوشی و هم روی تلویزیون + رنگ‌آمیزی شماره گزینه‌های انتخاب دیالوگ.

### ۴. 🧠 مترجم گیمینگ فارسی + گوینده صوتی عصبی (Offline TTS)
- **لحن گیمینگ و محاوره‌ای:** تزریق خودکار واژه‌نامه اختصاصی هر بازی (`Dead Eye -> دد آی`, `Survival Instinct -> غریزه بقا`, `Weapon Wheel -> منوی سلاح`) و دستورالعمل لحن داستانی به پرامپت ترجمه + قوانین اصلاح ترجمه‌های خشک.
- **حالت‌های ترجمه انعطاف‌پذیر برای هر پروفایل:**
  1. `PACK_ONLY` (فقط مخزن بازی — تجربه مشابه کنسول کپی‌خور)
  2. `PACK_FIRST_THEN_LIVE` (اولویت مخزن با پشتیبان زنده هوشمند + خودیادگیر)
  3. `LIVE_ONLY` (فقط ترجمه زنده گیمینگ)
- **گوینده صوتی فارسی آفلاین:** ادغام **Sherpa-ONNX (Piper VITS)** با صدای مرد و زن داخل برنامه (آفلاین و بدون نیاز به سرویس خارجی) + پشتیبانی از حالت دوگانه و ابری.

### ۵. 📺 اپلیکیشن هم‌پای اندروید تی‌وی (Android TV Companion + HDMI Overlay)
- **نمایش مستقیم روی ورودی HDMI کنسول:** نمایش ۴ کادر مستقل روی تلویزیون (**زیرنویس**، **راهنما**، **هدف/مأموریت/گوشی**، **آزاد**).
- **ویرایش زنده با ریموت تلویزیون و هماهنگ‌سازی با پروفایل بازی:** تغییر موقعیت (`X, Y`)، طول و عرض (`W, H`) و فونت هر کادر با کنترل تلویزیون و ذخیره همزمان با کادرهای گوشی در پروفایل بازی.
- **ارسال و نصب خودکار از موبایل (Wireless ADB + HTTP):** کشف خودکار تلویزیون در شبکه Wi-Fi، ارسال بسته TV و فعال‌سازی مجوز Overlay از طریق موبایل با تایید کاربر.

### ۶. 🕹️ پلیر تمام‌صفحه داخلی Xbox + کد دستگاه مایکروسافت
- **پلیر داخلی (`XboxStreamPlayerScreen`):** اجرای `xbox.com/play` در حالت تمام‌صفحه افقی با کپچر مستقیم تصویر (`PixelCopy`) بدون پنجره مجوز MediaProjection، دارای ویرایشگر کادرها، دکمه سوییچ پروفایل و **ویرایشگر فایل‌ها و خطوط زیرنویس حین بازی**.

---

## 🏗️ معماری دوماژوله (موبایل + تلویزیون)

```text
XboxSub/
├── app/                                  # ماژول اصلی موبایل (Android Jetpack Compose + Engine)
│   └── src/main/
│       ├── assets/
│       │   ├── default_packs/            # بسته‌های شروع سریع ۸ بازی (GTA IV/V, RDR2, Tomb Raider 1-3, RE7/RE8)
│       │   └── xboxsub-tv.apk            # خروجی خودکار اپ تلویزیون برای ارسال مستقیم به TV از طریق ADB
│       └── java/com/example/
│           ├── engine/
│           │   ├── OcrTextPipeline.kt            # موتور OCR نسل ۳ (Integral Image + Busy-Scene Isolator)
│           │   ├── SubtitleScriptEngine.kt       # موتور SyncEngine v2 (Binary Search + Multi-Anchor Drift Lock)
│           │   ├── GameSubtitlePackRepository.kt # مدیریت پوشه‌های ایزوله، ZIP/RAR/OXT و ویرایشگر زنده
│           │   ├── GameLibraryCatalog.kt         # کاتالوگ ۸ بازی، پروفایل‌ها، رنگ گوینده‌ها و واژه‌نامه‌ها
│           │   ├── GamePackStoreRepository.kt    # فروشگاه آنلاین (JSON/ZIP URL) و کش خودیادگیر Auto-Learn
│           │   ├── SpeakerColorFormatter.kt      # رنگ‌بندی کاراکترها و گزینه‌های دیالوگ (Phone + Compose)
│           │   ├── TranslationPromptEngine.kt    # مهندسی پرامپت گیمینگ و تزریق واژه‌نامه اختصاصی هر بازی
│           │   ├── TranslationEngineManager.kt   # لایه ترکیبی ترجمه (Firebase AI + Online + ML Kit + Offline)
│           │   ├── PersianTtsManager.kt          # گوینده عصبی فارسی (Sherpa-ONNX Piper VITS)
│           │   ├── MicrosoftXboxAuthManager.kt   # احراز هویت واقعی Device Code مایکروسافت
│           │   ├── XboxSubRuntimeHost.kt         # هسته اجرایی پس‌زمینه (Capture + Translation + TV Push)
│           │   └── AdbProtocolClient.kt          # ارتباط مستقیم ADB بی‌سیم با اندروید تی‌وی
│           ├── service/
│           │   ├── FloatingOverlayService.kt     # دکمه شناور، ویرایشگر کادرهای صفحه و باکس زیرنویس گوشی
│           │   └── ScreenCaptureService.kt       # سرویس MediaProjection کم‌مصرف
│           └── ui/
│               ├── screens/                      # HomeScreen, SettingsScreen, XboxStreamPlayerScreen, CameraScreen
│               └── components/                   # SubtitlePackFileEditorSheet (۴ تب + فروشگاه), ExperimentalLabCards
│
├── tv-app/                               # ماژول اختصاصی Android TV Receiver & Overlay
│   └── src/main/java/com/aistudio/xboxsub/tv/
│       ├── TvOverlayService.kt           # سرویس WindowManager روی HDMI با رنگ‌بندی گوینده‌ها
│       ├── TvSubtitleLayoutEditor.kt     # تنظیم ابعاد و مکان ۴ کادر با ریموت کنترل تلویزیون
│       ├── TvHttpServer.kt               # سرور HTTP محلی کم‌تاخیر (دریافت زیرنویس و پروفایل از گوشی)
│       └── TvReceiverManager.kt          # مدیریت وضعیت پخش، Watchdog و ذخیره‌سازی ترجیحات TV
│
├── .github/
│   ├── release.yml                       # دسته‌بندی خودکار یادداشت‌های انتشار در GitHub Releases
│   └── workflows/
│       ├── release.yml                   # ساخت خودکار APK موبایل/تلویزیون و انتشار روی هر تگ (v*.*.*)
│       └── sync-all-releases.yml         # انتشار یک‌کلیکی همه نسخه‌ها (v1.0.0 تا v3.4.0) در GitHub Releases
├── docs/releases/                        # یادداشت کامل، تغییرات و مشخصات فنی تک‌تک نسخه‌ها (v1.0.0 → v3.4.0)
├── gradle/                               # Version Catalog (libs.versions.toml) و Gradle Wrapper
├── CHANGELOG.md                          # تاریخچه کامل و یکپارچه تمامی نسخه‌ها
├── metadata.json                         # شناسنامه پروژه
└── README.md                             # مستندات کامل پروژه
```

---

## 📦 نسخه‌ها و انتشارها (GitHub Releases)

تمامی نسخه‌های **XboxSub** همراه با تغییرات، رفع باگ‌ها و مشخصات فنی کامل در [`CHANGELOG.md`](./CHANGELOG.md) و پوشه [`docs/releases/`](./docs/releases/) آماده شده‌اند:

| نسخه (Tag) | نسخه موبایل (`:app`) | نسخه تلویزیون (`:tv-app`) | حداقل اندروید | خلاصه تغییرات و مشخصات کلیدی | جزئیات کامل |
| :--- | :---: | :---: | :---: | :--- | :---: |
| **`v3.4.0`** *(جدیدترین)* | `11.0` (کد `11`) | `2.6.0` (کد `8`) | API 24 (7.0+) | رفع کرش بومی TTS، رفع توقف ترجمه پس از چند جمله، بازیابی ارتباط TV و اصلاحات RTL/گیمینگ فارسی | [یادداشت v3.4.0](./docs/releases/v3.4.0.md) |
| **`v3.3.0`** | `11.0` (کد `11`) | `2.6.0` (کد `8`) | API 24 (7.0+) | بازطراحی مینیمال گیمینگ Android TV، Auto-Fit بدون بریدگی، کاهش ۴۵٪ حجم TV APK و سیستم خالص XSUB/TSV | [یادداشت v3.3.0](./docs/releases/v3.3.0.md) |
| **`v3.2.0`** | `3.2.0` (کد `9`) | `2.5.0` (کد `7`) | API 24 (7.0+) | پروفایل هر بازی و بهینه‌سازی اساسی سرعت Android TV، موتور هوشمند ۱۰ قانونی دوزبانه و پاکسازی ماژولار کدها | [یادداشت v3.2.0](./docs/releases/v3.2.0.md) |
| **`v3.1.0`** | `3.1.0` (کد `8`) | `2.4.0` (کد `6`) | API 24 (7.0+) | ویرایشگر زنده کادر OCR در پلیر Xbox، بازسازی کامل موتور صوتی داستانی زن/مرد، تشخیص خودکار بازی و هاب زیرنویس گیت‌هاب | [یادداشت v3.1.0](./docs/releases/v3.1.0.md) |
| **`v3.0.0`** | `3.0.0` (کد `7`) | `2.4.0` (کد `6`) | API 24 (7.0+) | بازسازی کامل: کتابخانه ۸ بازی ایزوله، فروشگاه آنلاین، Auto-Learn، رنگ‌بندی گوینده‌ها، OCR v3 و SyncEngine v2 | [یادداشت v3.0.0](./docs/releases/v3.0.0.md) |
| **`v2.4.0`** | `2.4.0` (کد `6`) | `2.4.0` (کد `6`) | API 24 (7.0+) | اصلاح کامل ریموت و ابعاد تلویزیون، کش رندر TV، سبک‌سازی گوشی و بهینه‌سازی متن سفید و ترجمه گیمینگ | [یادداشت v2.4.0](./docs/releases/v2.4.0.md) |
| **`v2.3.0`** | `2.3.0` (کد `5`) | `2.3.0` (کد `5`) | API 24 (7.0+) | ورود مستقیم `ZIP`/`RAR`/`OXT`، پوشه و پروفایل مستقل هر بازی، بسته داخلی GTA V و ویرایشگر درون‌پلیری | [یادداشت v2.3.0](./docs/releases/v2.3.0.md) |
| **`v2.2.0`** | `2.2.0` (کد `4`) | `2.2.0` (کد `4`) | API 24 (7.0+) | باندل خودکار `XboxSub-TV.apk` درون اپ موبایل، Heartbeat مقاوم سه‌مرحله‌ای و تشخیص نسخه TV | [یادداشت v2.2.0](./docs/releases/v2.2.0.md) |
| **`v2.1.0`** | `2.1.0` (کد `3`) | `2.1.0` (کد `3`) | API 24 (7.0+) | گوینده عصبی آفلاین فارسی (Sherpa-ONNX Piper VITS) و تفکیک ۴ گروه کادر مستقل | [یادداشت v2.1.0](./docs/releases/v2.1.0.md) |
| **`v2.0.0`** | `2.0.0` (کد `2`) | `2.0.0` (کد `2`) | API 24 (7.0+) | ماژول Android TV HDMI Overlay، نصب بی‌سیم ADB، سرور HTTP محلی و پلیر داخلی Xbox | [یادداشت v2.0.0](./docs/releases/v2.0.0.md) |
| **`v1.0.0`** | `1.0.0` (کد `1`) | — | API 24 (7.0+) | نسخه پایه: OCR زنده صفحه/دوربین، پنجره شناور فارسی، واژه‌نامه Room و ترجمه ترکیبی | [یادداشت v1.0.0](./docs/releases/v1.0.0.md) |

### 🚀 نحوه انتشار خودکار در بخش Releases گیت‌هاب و دانلود مستقیم APKها
- **انتشار کاملاً خودکار پس از Push:** به‌محض ارسال (Push) پروژه به شاخه `main` یا `master` گیت‌هاب، ورک‌فلوی **`Auto-Publish GitHub Releases & APKs (v1.0.0 → v3.4.0)`** به‌صورت خودکار اجرا می‌شود:
  1. ابتدا تمام ۱۱ نسخه (`v1.0.0` تا `v3.4.0`) با توضیحات و مشخصات کامل فارسی در بخش **Releases** گیت‌هاب ساخته یا به‌روزرسانی می‌شوند و **`v3.4.0`** به‌عنوان آخرین نسخه (Latest) علامت می‌خورد.
  2. سپس فایل‌های **`XboxSub-Phone-v3.4.0.apk`**، **`XboxSub-TV-v2.6.0.apk`**، **`SHA256SUMS.txt`** و (در صورت وجود) بسته‌های زیرنویس (`packs/dist/*.zip` + `packs/catalog.json`) بیلد شده و به‌عنوان فایل قابل دانلود مستقیم به ریلیز `v3.4.0` ضمیمه می‌شوند.
- **لینک‌های Google Play:**
  - موبایل (`com.aistudio.xboxsub.tgvq`): [دریافت از Google Play](https://play.google.com/store/apps/details?id=com.aistudio.xboxsub.tgvq)
  - اندروید تی‌وی (`com.aistudio.xboxsub.tv`): [دریافت از Google Play](https://play.google.com/store/apps/details?id=com.aistudio.xboxsub.tv)
- **نکته مهم در تنظیمات مخزن گیت‌هاب (فقط یک بار):** اگر قبلاً بخش Actions روی حالت محدود بوده، در گیت‌هاب به مسیر `Settings → Actions → General → Workflow permissions` بروید و گزینه **Read and write permissions** را فعال و Save کنید.
- **انتشار نسخه‌های آینده با تگ Git:**
  ```bash
  git tag -a v3.4.0 -m "Release v3.4.0"
  git push origin v3.4.0
  ```

---

## 🎮 کتابخانه ۸ بازی و فروشگاه زیرنویس

| سری بازی | عنوان | بخش‌های پوشه اختصاصی | وضعیت بسته داخلی |
| :--- | :--- | :--- | :---: |
| **Tomb Raider** | Tomb Raider (2013) | دیالوگ‌ها • راهنمای بقا • اسناد و آثار باستانی | ✅ آماده |
| **Tomb Raider** | Rise of the Tomb Raider | دیالوگ‌های سیبری • راهنمای کمپ • دیوارنگاره‌ها و جانبی | ✅ آماده |
| **Tomb Raider** | Shadow of the Tomb Raider | دیالوگ‌های پایتیتی • استتار و تله‌ها • سردابه‌ها و جانبی | ✅ آماده |
| **Red Dead** | Red Dead Redemption 2 | دیالوگ‌های اردوگاه و داستان • Dead Eye و اسب • نامه‌ها و دفترچه • منوها | ✅ آماده |
| **GTA** | GTA IV | دیالوگ‌های لیبرتی سیتی • راهنما • پیامک‌ها و گوشی | ✅ آماده |
| **GTA** | GTA V | دیالوگ‌ها • نقشه و مهارت‌ها • گوشی مایکل • منوها (OXT/SRT/JSON) | ✅ آماده |
| **Resident Evil** | RE7: Biohazard | دیالوگ‌های عمارت بیکر • مبارزه و ساخت‌وساز • پرونده‌ها و انتخاب سرم | ✅ آماده |
| **Resident Evil** | RE8: Village | دیالوگ‌های روستا و قلعه • فروشگاه دوک و ساخت‌وساز • یادداشت‌ها | ✅ آماده |

> **نکته برای بسته‌های کامل چندده‌هزار خطی:** بسته‌های داخل APK به‌عنوان **پروفایل و بسته شروع سریع** جهت تست فوری، بررسی ایزوله‌سازی پوشه‌ها و تطبیق پروفایل‌ها قرار گرفته‌اند. برای استفاده از زیرنویس کامل تمام خط‌های بازی، کافیست از تب **«فروشگاه ۸ بازی»** لینک مستقیم فایل `ZIP`/`RAR`/`OXT` یا فایل محلی خود را وارد کنید تا در پوشه اختصاصی همان بازی نصب شود.

---

## 🔧 پیش‌نیازها و پیکربندی

1. **Android Studio** (نسخه Ladybug یا جدیدتر) و **JDK 17**
2. **Android SDK** (`compileSdk` تنظیم‌شده در `gradle/libs.versions.toml`)
3. **(اختیاری) پیکربندی کلیدها و سرویس‌ها:**
   - فایل `.env.example` را بررسی کرده و کلیدهای اختیاری را در محیط امن یا تنظیمات داخل برنامه وارد کنید (هرگز کلید شخصی را در سورس کد قرار ندهید).
   - برای استفاده از ترجمه ابری بدون کلید یا قابلیت‌های Firebase، پیکربندی استاندارد `google-services.json` را در پوشه `app/` قرار دهید.

---

## 🚀 نحوه ساخت و نصب (Build)

اپ موبایل به‌صورت خودکار هنگام Build ماژول `:tv-app` را نیز کامپایل کرده و APK تلویزیون را در `assets/xboxsub-tv.apk` قرار می‌دهد (`:app:copyTvApkToAssets`).

```bash
# کلون کردن مخزن
git clone <YOUR_REPO_URL>
cd XboxSub

# ساخت همزمان نسخه Debug موبایل و تلویزیون
./gradlew :tv-app:assembleDebug :app:assembleDebug

# ساخت نسخه Release
./gradlew :app:assembleRelease
```

---

## 🧪 تست‌های خودکار

پروژه دارای مجموعه تست‌های جامع واحد (JUnit + Robolectric) برای هر دو ماژول موبایل و تلویزیون است که موارد زیر را پوشش می‌دهد:
- ایزوله‌سازی کامل پوشه‌های ۸ بازی و عدم نشت خطوط هنگام سوییچ پروفایل‌ها
- پردازش OCR نسل ۳ روی پس‌زمینه شلوغ، متن سفید بدون حاشیه و حفظ خطوط انتخاب دیالوگ
- موتور SyncEngine v2 (جستجوی باینری تایم‌لاین، تطبیق مقاوم در برابر خطای OCR، قفل چندنقطه‌ای و حافظه Auto-Learn)
- پارس فرمت‌های `SRT`, `ASS`, `VTT`, `JSON`, `CSV`, `TXT`, `OXT` و استخراج آرشیوهای `ZIP`/`RAR`
- سرور HTTP تلویزیون، Watchdog سرویس اورلی و ذخیره‌سازی پروفایل‌ها

```bash
# اجرای تمام تست‌های واحد موبایل و تلویزیون
./gradlew :tv-app:testDebugUnitTest :app:testDebugUnitTest
```

---

## 📋 ساختار کاتالوگ آنلاین (JSON Store Format)

اگر قصد دارید آرشیو شخصی یا تیمی زیرنویس بازی‌های خود را روی GitHub Raw یا سرور شخصی قرار دهید تا کاربران از تب **فروشگاه ۸ بازی** دانلود کنند، از ساختار JSON زیر استفاده کنید:

```json
{
  "games": [
    {
      "packId": "rdr2_full_fa",
      "title": "Red Dead Redemption 2 (Full)",
      "titleFa": "رد دد ردمپشن ۲ (کامل)",
      "downloadUrl": "https://example.com/packs/rdr2_farsi_full.zip",
      "cueCount": 48500,
      "sizeMb": 14.5,
      "descriptionFa": "ترجمه کامل داستان اصلی، مأموریت‌های غریبه، نامه‌ها و دفترچه آرتور"
    }
  ]
}
```

---

## 👤 توسعه‌دهنده

- **طراحی و توسعه:** مهدی کمالی (**Mahdi Kamali**)

<div align="center">
ساخته‌شده با ❤️ برای گیمرهای فارسی‌زبان
</div>
