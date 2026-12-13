# مخزن بسته‌های زیرنویس XboxSub (GitHub Subtitle Pack Hub)

این پوشه به عنوان **مرکز رسمی دانلود و همگام‌سازی بسته‌های زیرنویس بازی‌ها** برای اپلیکیشن **XboxSub** طراحی شده است.

## نحوه اتصال از داخل برنامه XboxSub
1. در برنامه، وارد بخش **«فروشگاه بسته‌های زیرنویس»** (یا منوی ویرایشگر فایل زیرنویس) شوید.
2. در فیلد **«نام مخزن گیت‌هاب یا لینک catalog.json»** فقط نام مخزن خود را به شکل زیر وارد کنید:
   ```text
   YOUR_USERNAME/YOUR_REPO
   ```
3. دکمه **«اتصال به مخزن گیت‌هاب / بارگذاری لیست بازی‌ها»** را بزنید تا لیست هر ۸ بازی همراه با تعداد خطوط و دکمه دانلود مستقیم ظاهر شود.

---

## چگونه فایل‌های کامل فارسی‌ساز (چندده‌هزار خطی) را اضافه کنید؟
به دلیل قوانین کپی‌رایت، فایل‌های تجاری فارسی‌ساز بازی‌های AAA به‌صورت پیش‌فرض در گیت‌هاب قرار ندارند؛ اما زیرساخت خودکار برای افزودن فایل‌های شخصی یا جامعه‌محور شما کاملاً آماده است:

1. فایل‌های فارسی‌ساز خود (با فرمت `.zip`, `.oxt`, `.srt`, `.vtt`, `.json`, `.txt`, `.csv`) را داخل پوشه اختصاصی بازی مربوطه زیر `packs/custom/` قرار دهید:
   - `packs/custom/gtav_farsi_default/` — **GTA V**
   - `packs/custom/gta_iv_farsi/` — **GTA IV**
   - `packs/custom/rdr2_farsi/` — **Red Dead Redemption 2**
   - `packs/custom/tomb_raider_2013/` — **Tomb Raider (2013)**
   - `packs/custom/rise_tomb_raider/` — **Rise of the Tomb Raider**
   - `packs/custom/shadow_tomb_raider/` — **Shadow of the Tomb Raider**
   - `packs/custom/re7_biohazard/` — **Resident Evil 7: Biohazard**
   - `packs/custom/re8_village/` — **Resident Evil Village**
2. تغییرات را روی گیت‌هاب Push کنید.
3. ورک‌فلو خودکار **Build Subtitle Packs** در GitHub Actions اجرا می‌شود، فایل‌های جدید را با بسته‌های پایه ادغام می‌کند، `packs/dist/<packId>.zip` و `packs/catalog.json` را آپدیت می‌کند و در ریلیز `packs-latest` نیز منتشر می‌کند.
4. از داخل اپ XboxSub با یک لمس بسته جدید را دانلود و نصب کنید!

---

## English Quick Guide
- Enter `YOUR_USERNAME/YOUR_REPO` inside **XboxSub -> Online Pack Store** to fetch `packs/catalog.json` and download any of the 8 game packs in 1 tap.
- Drop any `.zip`, `.oxt`, `.srt`, `.json`, or `.txt` subtitle files into `packs/custom/<packId>/` and push to GitHub. GitHub Actions (`build-subtitle-packs.yml`) automatically rebuilds `packs/dist/<packId>.zip`, updates cue counts in `packs/catalog.json`, and publishes them to the `packs-latest` release.
